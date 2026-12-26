package com.libriumteam.speedruns_mod.standalone;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.libriumteam.speedruns_mod.JsonCompat;
import com.libriumteam.speedruns_mod.MixinProbe;
import com.libriumteam.speedruns_mod.RealtimeState;
import com.libriumteam.speedruns_mod.client.LibriumRealtime;
import com.libriumteam.speedruns_mod.client.LibriumScreen;
import com.libriumteam.speedruns_mod.client.LibriumService;
import com.libriumteam.speedruns_mod.client.LinkAccountScreen;
import com.libriumteam.speedruns_mod.client.RunScreen;
import com.libriumteam.speedruns_mod.client.TargetItem;
import com.libriumteam.speedruns_mod.client.compat.ClientCompat;
import com.libriumteam.speedruns_mod.client.compat.CompatText;
import com.libriumteam.speedruns_mod.client.compat.ItemCompat;
import com.libriumteam.speedruns_mod.client.compat.WidgetCompat;
import com.libriumteam.speedruns_mod.integration.ClientRuntime;
import com.libriumteam.speedruns_mod.integration.LocalLibriumBackend;
import com.libriumteam.speedruns_mod.integration.LocalRealtimeServer;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Real Minecraft + Fabric standalone checks against shared loopback fixtures. */
final class NativeStandaloneSuite {
    private static final Logger LOGGER = LoggerFactory.getLogger("speedruns-mod-standalone");
    private static final String DIORITE_SLAB = "minecraft:diorite_slab";
    private static final String DIORITE_NAME = "Диоритовая плита";
    private static final int ICON_PIXEL_THRESHOLD = 40;
    private static final double BACKGROUND_LEAK_THRESHOLD = 0.06;

    private NativeStandaloneSuite() { }

    static void run(ClientHarness harness, NativeGameEvidence evidence, String suite) throws Exception {
        boolean full = "full".equals(suite);
        Path artifactDir = Paths.get(System.getProperty("speedruns.test.artifactDir", "build/ci/logs/metadata"));
        ClientRuntime.writeArtifact(suite, artifactDir);
        try {
            evidence.check("SAFETY-LOOPBACK", "Isolated run directory, loopback config/service URLs, empty session and local server address verified before any click", SafetyGuard::verifyNoSession);
            List<Path> backgroundFrames = new ArrayList<>();
            smoke(harness, evidence, backgroundFrames);
            runStandardFlow(harness, evidence, full, backgroundFrames);
            try { evidence.complete(); }
            catch (IOException persistenceFailure) { throw new java.io.UncheckedIOException(persistenceFailure); }
        } finally {
            evidence.writeJUnit();
        }
    }

    private static void smoke(ClientHarness h, NativeGameEvidence evidence, List<Path> backgroundFrames) {
        evidence.check("GAME-01", "Minecraft " + ClientRuntime.minecraftVersion() + " window reaches the main menu", () -> {
            h.waitForScreen(TitleScreen.class, 600);
            require(h.onClient(c -> c.getWindow().getWindow() != 0L && c.getWindow().getGuiScaledWidth() > 0), "window handle is missing");
            h.waitFor("title screen widgets", c -> !ClientCompat.screenWidgets(c.screen).isEmpty(), 200);
            h.waitFor("no startup overlay", c -> !ClientCompat.hasOverlay(c), 200);
            h.waitTicks(20);
        });
        evidence.check("GAME-02", "Fabric loaded the native " + ClientRuntime.minecraftVersion() + " production mod built on Java " + ClientRuntime.minimumJavaVersion(), () -> {
            require(FabricLoader.getInstance().isModLoaded("speedruns-mod"), "speedruns-mod is not loaded");
            String version = FabricLoader.getInstance().getModContainer("speedruns-mod").orElseThrow().getMetadata().getVersion().getFriendlyString();
            require(ClientRuntime.expectedModVersion().equals(version),
                    "loaded mod version " + version + " != expected " + ClientRuntime.expectedModVersion());
            ClientRuntime.requireExpectedRuntime(false);
        });
        evidence.check("GAME-03", "Mod initializers completed without aborting startup", () -> {
            require(FabricLoader.getInstance().isModLoaded("speedruns-mod-standalone"), "standalone test mod did not initialize");
            require(h.onClient(c -> c.screen instanceof TitleScreen), "client left the title screen during initialization");
        });
        evidence.check("GAME-04", "Client-side Mixin injection point was applied and executed", () ->
                require(MixinProbe.clientRunObserved(), "client mixin marker was not written"));
        h.takeScreenshot("native-00-main-menu");

        ClientHarness.ButtonInfo entry = h.computeButton("Librium Speedruns");
        evidence.check("GAME-06", "Librium Speedruns title button is visible and inside the viewport", () -> {
            require(entry != null, "title screen does not contain the Librium Speedruns button");
            require(entry.visible() && entry.active() && entry.width() >= 100 && entry.height() >= 16, "title entry is not interactive");
            int guiWidth = h.onClient(c -> c.getWindow().getGuiScaledWidth());
            int guiHeight = h.onClient(c -> c.getWindow().getGuiScaledHeight());
            require(entry.x() >= 0 && entry.y() >= 0 && entry.x() + entry.width() <= guiWidth && entry.y() + entry.height() <= guiHeight,
                    "title entry is outside the viewport");
        });
        evidence.check("GAME-07", "Title button opens the Librium Speedruns screen with account, assignment and website actions", () -> {
            h.click(entry);
            h.waitForScreen(LibriumScreen.class, 200);
            h.waitTicks(2);
            backgroundFrames.add(h.takeScreenshot("native-01-speedruns-menu"));
            List<String> labels = h.labels();
            require(labels.contains("Привязать аккаунт"), "pairing action missing: " + labels);
            require(labels.contains("Ваше задание"), "assignment action missing: " + labels);
            require(labels.contains("Открыть сайт Librium"), "website action missing: " + labels);
        });
        evidence.check("GAME-08", "Escape returns to the main menu and the title entry remains usable", () -> {
            h.pressKey(ClientCompat.escapeKey());
            h.waitForScreen(TitleScreen.class, 200);
            h.waitTicks(1);
            require(h.computeButton("Librium Speedruns") != null, "title entry did not return after closing the screen");
        });
        evidence.check("E2E-19", "Real " + ClientRuntime.minecraftVersion() + " client without Mod Menu exposes Librium from the title screen", () -> {
            require(FabricLoader.getInstance().isModLoaded("speedruns-mod"), "production mod is not loaded");
            require(!FabricLoader.getInstance().isModLoaded("modmenu"), "Mod Menu must not be loaded in the standard profile");
            h.waitForScreen(TitleScreen.class, 200);
            ClientHarness.ButtonInfo titleEntry = h.computeButton("Librium Speedruns");
            require(titleEntry != null && titleEntry.visible() && titleEntry.active(), "Librium Speedruns title entry is missing");
            require(titleEntry.width() >= 100 && titleEntry.height() >= 16, "Librium Speedruns title entry is not interactive");
        });
    }

    private static void runStandardFlow(ClientHarness h, NativeGameEvidence evidence, boolean full, List<Path> backgroundFrames) {
        final int port = SafetyGuard.apiPort();
        final String serverAddress = SafetyGuard.serverAddress();
        LocalLibriumBackend backend = null;
        DedicatedServerProcess[] serverRef = new DedicatedServerProcess[1];
        try {
            backend = new LocalLibriumBackend(20, port, ClientRuntime.minecraftVersion());
            final LocalLibriumBackend api = backend;
            LibriumService service = LibriumService.INSTANCE;
            var browserField = LibriumService.class.getDeclaredField("verificationBrowser");
            browserField.setAccessible(true);
            browserField.set(service, (LibriumService.UriBrowser) uri -> { });

            evidence.check("NATIVE-UI-PAIR", "Real UI binds the test account through the local device-code contract", () -> {
                ClientHarness.ButtonInfo entry = h.computeButton("Librium Speedruns");
                require(entry != null && entry.active(), "title entry unavailable");
                h.click(entry);
                h.waitForScreen(LibriumScreen.class, 200);
                int devicesBefore = api.requests("/mod/auth/device").size();
                h.clickLabel("Привязать аккаунт");
                h.waitForScreen(LinkAccountScreen.class, 200);
                h.waitFor("device code response", c -> api.requests("/mod/auth/device").size() == devicesBefore + 1 && !service.code().isEmpty(), 400);
                require(!service.hasStoredSession(), "unapproved device must not establish a session");
                backgroundFrames.add(h.takeScreenshot("native-02-pairing-code"));
                api.approve(api.latestUserCode(), true);
                h.clickLabel("Проверить подтверждение");
                h.waitFor("approved pairing", c -> service.nickname.equals("TestRunner") && !service.busy, 400);
                h.waitFor("done button", c -> h.findButton(c.screen, "Готово") != null, 100);
                h.clickLabel("Готово");
                h.waitForScreen(LibriumScreen.class, 200);
                h.waitFor("linked account button", c -> h.findButton(c.screen, "TestRunner") != null, 100);
                require(service.hasStoredSession(), "UI pairing did not persist a session");
                require(!api.requests("/mod/auth/me").isEmpty()
                        && api.requests("/mod/auth/me").get(0).headers().getOrDefault("authorization", "").startsWith("Bearer lsa_"),
                        "account request was not bearer-authenticated");
                h.takeScreenshot("native-03-account-linked");
            });

            evidence.check("WS-01", "HTTP-only fixture rejects WebSocket upgrade and keeps manual REST fallback", () -> {
                LibriumRealtime realtime = LibriumRealtime.INSTANCE;
                h.waitFor("manual sync state", c -> realtime.state() == RealtimeState.MANUAL_SYNC, 200);
                List<LocalLibriumBackend.RecordedRequest> attempts = api.requests().stream()
                        .filter(request -> request.path().equals("/speedruns/realtime")).collect(java.util.stream.Collectors.toList());
                require(!attempts.isEmpty(), "client did not attempt a realtime handshake against the HTTP fixture");
                for (LocalLibriumBackend.RecordedRequest attempt : attempts) {
                    require(attempt.method().equals("GET"), "realtime upgrade must use GET");
                    require(attempt.status() == 404, "pure HTTP fixture must reject upgrade, status=" + attempt.status());
                    require(attempt.query() == null || attempt.query().isEmpty(), "realtime URL must have no query string");
                    require(!api.containsCredential(attempt.path()) && !api.containsCredential(String.valueOf(attempt.query())),
                            "credential leaked into realtime URL");
                    String authorization = attempt.headers().getOrDefault("authorization", "");
                    require(authorization.startsWith("Bearer ") && api.isCurrentAccessToken(authorization.substring(7)),
                            "realtime handshake must carry the current bearer header");
                }
                long count = attempts.size();
                h.waitTicks(30);
                h.waitFor("no automatic realtime reconnect", c -> api.requests().stream()
                        .filter(request -> request.path().equals("/speedruns/realtime")).count() == count, 20);
                require(realtime.state() == RealtimeState.MANUAL_SYNC, "realtime state changed out of manual fallback");
            });

            final LocalLibriumBackend.Scenario scenario = new LocalLibriumBackend.Scenario(
                    serverAddress, DIORITE_SLAB, DIORITE_NAME, "Test Survival", ClientRuntime.minecraftVersion());
            final LocalLibriumBackend.Run issued = api.issueModRun(scenario);

            evidence.check("NATIVE-ASSIGNMENT-DIORITE", "Assignment card resolves and renders the correct minecraft:diorite_slab target", () -> {
                h.clickLabel("Ваше задание");
                h.waitForScreen(RunScreen.class, 200);
                h.waitFor("issued run loaded", c -> issued.id.equals(service.runId()) && !service.busy, 400);
                require(service.address().equals(issued.address), "server address differs from assignment");
                require(DIORITE_SLAB.equals(service.targetId()), "targetId differs from assignment: " + service.targetId());
                require(service.runSnapshot().version().equals(ClientRuntime.minecraftVersion()), "catalog version mismatch");
                h.waitTicks(5);
                backgroundFrames.add(h.takeScreenshot("native-04-assignment-diorite-slab"));
                require(h.onClient(c -> TargetItem.resolve(DIORITE_SLAB, ClientRuntime.minecraftVersion()) == Items.DIORITE_SLAB),
                        "TargetItem did not resolve minecraft:diorite_slab");
                String expectedName = h.onClient(c -> new ItemStack(Items.DIORITE_SLAB).getHoverName().getString());
                String renderedName = h.onClient(c -> TargetItem.name(DIORITE_SLAB, DIORITE_NAME, ClientRuntime.minecraftVersion()).getString());
                require(!renderedName.isBlank() && renderedName.equals(expectedName),
                        "diorite slab display name mismatch: " + renderedName + " != " + expectedName);
                Path screenshot = h.takeScreenshot("native-05-diorite-slab-icon");
                int[] layout = h.onClient(c -> new int[] {
                        Math.max(1, (int) Math.round(c.getWindow().getGuiScale())),
                        c.getWindow().getGuiScaledWidth(),
                        c.getWindow().getGuiScaledHeight()
                });
                int lightNeutral = ClientHarness.classifyIconPixels(screenshot, layout[0], layout[1], layout[2]);
                require(lightNeutral >= ICON_PIXEL_THRESHOLD,
                        "minecraft:diorite_slab rendered no light near-neutral slab pixels: lightNeutral=" + lightNeutral);
            });

            if ("1.20.1".equals(ClientRuntime.minecraftVersion()) || "1.18.2".equals(ClientRuntime.minecraftVersion())
                    || "1.16.5".equals(ClientRuntime.minecraftVersion())) {
                evidence.check("NATIVE-UI-BACKGROUND", ClientRuntime.minecraftVersion() + " menu, pairing and assignment screens render the stock background without parent UI bleed-through", () -> {
                    require(!backgroundFrames.isEmpty(), "no native UI background frames were captured");
                    int[] layout = h.onClient(c -> new int[] {
                            Math.max(1, (int) Math.round(c.getWindow().getGuiScale())),
                            c.getWindow().getGuiScaledWidth(),
                            c.getWindow().getGuiScaledHeight()
                    });
                    double worstLeak = 0.0;
                    String worstFrame = "";
                    for (Path frame : backgroundFrames) {
                        require(Files.isRegularFile(frame), "UI background frame is missing: " + frame);
                        double leak = ClientHarness.backgroundLeakFraction(frame, layout[0], layout[1], layout[2]);
                        if (leak > worstLeak) {
                            worstLeak = leak;
                            worstFrame = frame.getFileName().toString();
                        }
                    }
                    require(worstLeak <= BACKGROUND_LEAK_THRESHOLD,
                            "parent UI/background bleed detected outside the centred layout: frame=" + worstFrame
                                    + " leakFraction=" + String.format(Locale.ROOT, "%.3f", worstLeak)
                                    + " threshold=" + BACKGROUND_LEAK_THRESHOLD);
                });
            }

            evidence.check("NATIVE-START-AFTER-JOIN", "Temporary matching " + ClientRuntime.minecraftVersion() + " dedicated server starts and start is sent only after real join", () -> {
                require(api.requests("/mod/runs/" + issued.id + "/events").isEmpty(), "event before clicking connect");
                Screen productScreen = h.onClient(c -> c.screen);
                DedicatedServerProcess server = new DedicatedServerProcess(h.runDir(),
                        Paths.get(System.getProperty("speedruns.test.serverJar")).toAbsolutePath().normalize(), serverAddress);
                serverRef[0] = server;
                server.start();
                server.awaitReady(90_000L);
                require(server.listenAddress().contains("127.0.0.1:25575"), "server did not bind loopback");
                h.onClient(c -> { if (c.screen != productScreen) c.setScreen(productScreen); return null; });
                h.waitForScreen(RunScreen.class, 200);
                h.waitTicks(2);
                require(api.requests("/mod/runs/" + issued.id + "/events").isEmpty(), "start was sent before real connect click");
                require(!service.running() && service.runStatus().equals("issued"), "run active before join");
                h.clickLabel("Начать и подключиться");
                h.waitFor("real client join", c -> c.player != null && c.level != null, 1_200);
                h.waitFor("confirmed start after join", c -> service.running() && service.runStatus().equals("running"), 600);
                h.waitTicks(10);
                require("running".equals(api.currentRun().status), "backend did not enter running state");
                assertEqualsCount(1, acceptedEvents(api, issued.id, "start").size(), "accepted start event count");
                List<String> eventTypes = acceptedEventTypes(api, issued.id);
                require(!eventTypes.isEmpty() && eventTypes.get(0).equals("start"), "first accepted event must be start: " + eventTypes);
                h.takeScreenshot("native-06-joined-started");
            });

            evidence.check("NATIVE-HUD-TIMER", "HUD timer advances after confirmed start", () -> {
                long first = service.elapsedNowMilliseconds();
                h.waitFor("timer advancing", c -> service.elapsedNowMilliseconds() >= first + 100, 100);
                require(service.elapsedNowMilliseconds() > first, "timer did not advance");
                require(service.running(), "run stopped while waiting");
            });

            evidence.check("NATIVE-UNRELATED", "Unrelated minecraft:dirt item keeps the run active and sends no finish", () -> {
                DedicatedServerProcess runningServer = serverRef[0];
                require(runningServer != null, "dedicated server is not running");
                runningServer.command("give @a minecraft:dirt 1");
                h.waitFor("dirt in inventory", c -> itemCount(c, "minecraft:dirt") > 0, 200);
                h.waitTicks(10);
                require(service.running() && "running".equals(api.currentRun().status), "unrelated item finished or paused the run");
                assertEqualsCount(0, acceptedEvents(api, issued.id, "finish").size(), "accepted finish events after unrelated item");
                assertEqualsCount(0, api.requests("/mod/runs/" + issued.id + "/events").stream()
                        .filter(request -> request.status() == 200 && request.body().contains("\"type\":\"finish\"")).count(), "finish requests after dirt");
                h.takeScreenshot("native-07-unrelated-dirt");
            });

            evidence.check("NATIVE-PAUSE-RESUME", "Standard disconnect pauses the timer and reconnect resumes the same runId", () -> {
                DedicatedServerProcess runningServer = serverRef[0];
                require(runningServer != null, "dedicated server is not running");
                require(!api.requests("/mod/runs/" + issued.id + "/events").stream()
                        .anyMatch(request -> request.status() == 200 && request.body().contains("\"type\":\"disconnect\"")), "pause already sent");
                h.runOnClient(() -> {
                    Minecraft client = h.rawClient();
                    ClientCompat.disconnectWorld(client, CompatText.literal("Native " + ClientRuntime.minecraftVersion() + " pause check"));
                });
                h.waitFor("disconnected world", c -> c.player == null && c.level == null
                        && (c.screen instanceof JoinMultiplayerScreen || c.screen instanceof DisconnectedScreen), 400);
                h.waitFor("paused run after disconnect", c -> !service.busy && api.currentRun() != null && api.currentRun().pausedAtMillis >= 0
                        && !service.running() && service.runSnapshot().serverPaused(), 400);
                require(issued.id.equals(service.runId()) && issued.id.equals(api.currentRun().id), "disconnect pause changed runId");
                assertEqualsCount(1, acceptedEvents(api, issued.id, "disconnect").size(), "accepted disconnect events");
                long frozen = service.elapsedNowMilliseconds();
                long backendFrozen = backendElapsed(api.currentRun());
                require(frozen >= 0 && frozen == backendFrozen, "paused timer differs from backend: " + frozen + " vs " + backendFrozen);
                h.waitTicks(40);
                require(service.elapsedNowMilliseconds() == frozen, "client timer moved while paused");
                require(backendElapsed(api.currentRun()) == backendFrozen, "backend timer moved while paused");
                h.takeScreenshot("native-08-paused-disconnected");

                openPausedRunScreen(h);
                h.waitForScreen(RunScreen.class, 400);
                h.waitFor("paused card loaded", c -> !service.busy && issued.id.equals(service.runId())
                        && service.runSnapshot().serverPaused(), 400);
                require(service.elapsedNowMilliseconds() == frozen, "reloaded paused timer changed");
                h.takeScreenshot("native-09-resume-card");
                h.clickLabel("Продолжить и подключиться");
                h.waitFor("resumed real join", c -> c.player != null && c.level != null && service.running()
                        && issued.id.equals(service.runId()) && service.runStatus().equals("running")
                        && !service.runSnapshot().serverPaused() && !service.busy, 1_200);
                LocalLibriumBackend.Run resumed = api.currentRun();
                require(resumed != null && issued.id.equals(resumed.id) && "running".equals(resumed.status)
                        && resumed.pausedAtMillis < 0, "backend did not resume the same runId");
                long started = service.elapsedNowMilliseconds();
                h.waitFor("timer advancing after resume", c -> service.elapsedNowMilliseconds() >= started + 100, 100);
                require(service.elapsedNowMilliseconds() > started, "timer did not advance after resume");
                List<String> types = acceptedEventTypes(api, issued.id);
                require(types.stream().filter("start"::equals).count() >= 2, "resume did not send a second start: " + types);
                h.takeScreenshot("native-10-resumed");
            });

            final String finishedRunId = issued.id;
            AtomicReference<Long> revisionBeforeFinish = new AtomicReference<>(-1L);
            evidence.check("NATIVE-FINISH", "One minecraft:diorite_slab through game state emits exactly one accepted finish with the right targetId", () -> {
                DedicatedServerProcess runningServer = serverRef[0];
                require(runningServer != null, "dedicated server is not running");
                require("running".equals(api.currentRun().status) && api.currentRun().pausedAtMillis < 0, "run must be running before finish");
                revisionBeforeFinish.set(api.currentRun().revision);
                assertEqualsCount(0, acceptedEvents(api, issued.id, "finish").size(), "finish requests before target");
                runningServer.command("give @a minecraft:diorite_slab 1");
                h.waitFor("diorite slab in inventory", c -> itemCount(c, DIORITE_SLAB) > 0, 200);
                h.waitFor("finished run", c -> "finished".equals(api.currentRun().status) && !service.running(), 600);
                h.waitTicks(2);
                h.takeScreenshot("native-11-finished");
                List<LocalLibriumBackend.RecordedRequest> acceptedFinish = acceptedEvents(api, issued.id, "finish");
                assertEqualsCount(1, acceptedFinish.size(), "accepted finish event count");
                JsonObject finishBody = JsonCompat.parse(acceptedFinish.get(0).body()).getAsJsonObject();
                require(DIORITE_SLAB.equals(finishBody.get("targetId").getAsString()),
                        "finish targetId mismatch: " + finishBody);
                require(api.currentRun().revision == revisionBeforeFinish.get() + 1,
                        "finish revision did not increase exactly once: " + revisionBeforeFinish.get() + " -> " + api.currentRun().revision);
                require(!service.running(), "client still considers completed run active");
                require(service.runId().isEmpty(), "completed assignment should be cleared after terminal finish");
                String title = h.onClient(NativeStandaloneSuite::hudTitle);
                require(title.contains("Предмет получен!") || title.contains("Получено!"), "completion title missing: " + title);
            });

            evidence.check("NATIVE-FINISH-SAFE-DUPLICATES", "Finish notification is stable with no duplicate accepted finish", () -> {
                long revision = api.currentRun().revision;
                h.waitTicks(30);
                Thread.sleep(150);
                h.waitTicks(10);
                assertEqualsCount(1, acceptedEvents(api, finishedRunId, "finish").size(), "finish events after waiting");
                assertEqualsCount(revision, api.currentRun().revision, "run revision after notification");
                require(!service.running(), "completed run still marked running");
                h.takeScreenshot("native-12-finished-stable");
            });

            DedicatedServerProcess activeServer = serverRef[0];
            serverRef[0] = null;
            String serverVersion = "";
            if (activeServer != null) {
                String versionLine = activeServer.serverVersion();
                int marker = versionLine.indexOf("Starting minecraft server version ");
                serverVersion = marker >= 0 ? versionLine.substring(marker + "Starting minecraft server version ".length()).trim() : versionLine.trim();
                activeServer.close();
                h.waitFor("world closed with dedicated server", c -> c.player == null && c.level == null, 400);
                h.waitTicks(3);
                h.runOnClient(() -> h.rawClient().setScreen(new TitleScreen()));
                h.waitForScreen(TitleScreen.class, 200);
                h.waitFor("no overlay after server shutdown", c -> !ClientCompat.hasOverlay(c), 100);
                h.waitTicks(3);
            }

            writeObservations(service, api, issued.id, serverAddress, serverVersion);

            if (full) {
                runFullRealtimeChecks(h, evidence, api, service, port);
            }
        } catch (AssertionError | RuntimeException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new RuntimeException(failure);
        } finally {
            if (serverRef[0] != null) {
                try { serverRef[0].close(); } catch (RuntimeException ignored) { }
            }
            if (backend != null) backend.close();
        }
    }

    private static void openPausedRunScreen(ClientHarness h) {
        for (int step = 0; step < 4; step++) {
            Screen screen = h.onClient(() -> h.rawClient().screen);
            LOGGER.info("Navigating paused run screen; current={}", screen == null ? "null" : screen.getClass().getName());
            if (screen instanceof RunScreen) {
                h.waitFor("paused card", c -> c.screen instanceof RunScreen && !LibriumService.INSTANCE.busy
                        && LibriumService.INSTANCE.runSnapshot().serverPaused(), 400);
                return;
            }
            if (screen instanceof DisconnectedScreen) {
                ClientHarness.ButtonInfo back = h.onClient(() -> {
                    double scaleX = (double) h.rawClient().getWindow().getScreenWidth() / h.rawClient().getWindow().getGuiScaledWidth();
                    double scaleY = (double) h.rawClient().getWindow().getScreenHeight() / h.rawClient().getWindow().getGuiScaledHeight();
                    for (AbstractWidget widget : ClientCompat.screenWidgets(h.rawClient().screen)) {
                        if (widget instanceof Button button && WidgetCompat.isActive(button) && WidgetCompat.isVisible(button)) {
                            return new ClientHarness.ButtonInfo(WidgetCompat.x(button), WidgetCompat.y(button), WidgetCompat.width(button), WidgetCompat.height(button),
                                    true, true, scaleX, scaleY, WidgetCompat.message(button).getString());
                        }
                    }
                    return null;
                });
                require(back != null, "DisconnectedScreen has no active back button");
                h.click(back);
                h.waitFor("leave disconnected screen", c -> !(c.screen instanceof DisconnectedScreen), 200);
                h.waitTicks(2);
                continue;
            }
            if (screen instanceof JoinMultiplayerScreen) {
                h.clickLabel("Librium Speedruns");
                h.waitForScreen(RunScreen.class, 400);
                continue;
            }
            if (screen instanceof TitleScreen) {
                ClientHarness.ButtonInfo entry = h.availableButton("Librium Speedruns", 200);
                h.click(entry);
                h.waitForScreen(LibriumScreen.class, 200);
                h.clickLabel("Ваше задание");
                h.waitForScreen(RunScreen.class, 400);
                continue;
            }
            throw new AssertionError("Unexpected screen while returning to paused run: " + (screen == null ? "null" : screen.getClass().getName()));
        }
        require(h.onClient(c -> c.screen instanceof RunScreen), "could not return to the paused RunScreen");
    }

    private static void runFullRealtimeChecks(ClientHarness h, NativeGameEvidence evidence,
                                              LocalLibriumBackend api, LibriumService service, int port) throws Exception {
        api.relocateToRandomPort();
        LocalRealtimeServer realtime = null;
        try {
            realtime = new LocalRealtimeServer(port, api);
            final LocalRealtimeServer server = realtime;
            final LibriumRealtime clientRealtime = LibriumRealtime.INSTANCE;

            evidence.check("WS-02", "Authenticated WebSocket handshake carries bearer header, no token in URL and sends client.hello", () -> {
                ClientHarness.ButtonInfo entry = h.computeButton("Librium Speedruns");
                require(entry != null && entry.active(), "title entry unavailable");
                h.click(entry);
                h.waitForScreen(LibriumScreen.class, 200);
                require(clientRealtime.state() == RealtimeState.MANUAL_SYNC, "expected manual HTTP fallback before WebSocket enablement");
                h.clickLabel(RealtimeState.MANUAL_SYNC.action());
                h.waitFor("websocket handshake hello", c -> server.upgradeAttempts() == 1 && server.connectionCount() == 1 && server.helloCount() == 1, 300);
                LocalRealtimeServer.UpgradeAttempt attempt = server.lastUpgradeAttempt();
                require(attempt != null && attempt.path().equals(LocalRealtimeServer.WEBSOCKET_PATH), "unexpected upgrade audit");
                require(!attempt.queryPresent() && !attempt.tokenInUrl(), "realtime URL must not carry query/token");
                require(attempt.authorizationHeaderPresent() && attempt.authorized(), "upgrade bearer token missing/invalid");
                require(server.allUpgradeAttemptsAuthorized(), "unauthorized upgrade attempt observed");
                JsonObject envelope = server.helloList().get(0).envelope();
                require(JsonCompat.keys(envelope).equals(Set.of("v", "type", "data")) && envelope.get("v").getAsInt() == 1
                        && "client.hello".equals(envelope.get("type").getAsString()), "unexpected client.hello envelope");
                JsonObject data = server.helloList().get(0).data();
                require(JsonCompat.keys(data).equals(Set.of("minecraftVersion", "modVersion", "deviceName")), "client.hello keys: " + JsonCompat.keys(data));
                require(ClientRuntime.minecraftVersion().equals(data.get("minecraftVersion").getAsString()), "client.hello minecraftVersion mismatch");
                require(ClientRuntime.expectedModVersion().equals(data.get("modVersion").getAsString()), "client.hello modVersion mismatch");
                require(!api.containsCredential(envelope.toString()), "credential leaked into client.hello");
                h.waitTicks(2);
                h.takeScreenshot("ws-02-handshake-hello");
            });

            evidence.check("WS-03", "connection.ready triggers REST sync and loads the current assignment", () -> {
                LocalLibriumBackend.Run run = api.issueModRun(new LocalLibriumBackend.Scenario(
                        serverAddress(), "minecraft:emerald", "Изумруд", "Test Survival", ClientRuntime.minecraftVersion()));
                int getBefore = api.requests("/mod/runs/current").size();
                server.sendEvent("connection.ready", new JsonObject());
                h.waitFor("connected ready run", c -> clientRealtime.state() == RealtimeState.CONNECTED
                        && run.id.equals(service.runId()) && "minecraft:emerald".equals(service.targetId()), 300);
                assertEqualsCount(getBefore + 1, api.requests("/mod/runs/current").size(), "REST fetch count after connection.ready");
                assertEqualsCount(1, server.sentEventCount("connection.ready"), "connection.ready send count");
                h.takeScreenshot("ws-03-connected-ready");
            });

            evidence.check("WS-04", "run.changed refreshes the assignment through REST", () -> {
                LocalLibriumBackend.Run run = api.issueModRun(new LocalLibriumBackend.Scenario(
                        serverAddress(), DIORITE_SLAB, DIORITE_NAME, "Test Survival", ClientRuntime.minecraftVersion()));
                int getBefore = api.requests("/mod/runs/current").size();
                JsonObject data = new JsonObject();
                data.addProperty("runId", run.id);
                data.addProperty("revision", run.revision);
                data.addProperty("status", run.status);
                server.sendEvent("run.changed", data);
                h.waitFor("run.changed refresh", c -> run.id.equals(service.runId()) && DIORITE_SLAB.equals(service.targetId()), 300);
                assertEqualsCount(getBefore + 1, api.requests("/mod/runs/current").size(), "REST fetch count after run.changed");
                require(clientRealtime.state() == RealtimeState.CONNECTED, "run.changed must keep realtime connected");
                h.takeScreenshot("ws-04-run-changed");
            });

            evidence.check("WS-06", "client.open_run refreshes REST, opens RunScreen and ACKs opened", () -> {
                LocalLibriumBackend.Run run = api.issueModRun(new LocalLibriumBackend.Scenario(
                        serverAddress(), DIORITE_SLAB, DIORITE_NAME, "Test Survival", ClientRuntime.minecraftVersion()));
                String commandId = UUID.randomUUID().toString();
                JsonObject data = new JsonObject();
                data.addProperty("commandId", commandId);
                data.addProperty("runId", run.id);
                int getBefore = api.requests("/mod/runs/current").size();
                server.sendEvent("client.open_run", data);
                h.waitFor("open_run screen and ack", c -> server.ackCount() >= 1 && c.screen instanceof RunScreen
                        && run.id.equals(service.runId()), 300);
                assertEqualsCount(getBefore + 1, api.requests("/mod/runs/current").size(), "REST fetch count after client.open_run");
                List<LocalRealtimeServer.ClientAck> acks = server.ackList();
                assertEqualsCount(1, acks.size(), "client.command_ack count");
                JsonObject envelope = acks.get(0).envelope();
                require(JsonCompat.keys(envelope).equals(Set.of("v", "type", "data")) && envelope.get("v").getAsInt() == 1
                        && "client.command_ack".equals(envelope.get("type").getAsString()), "unexpected client.command_ack");
                JsonObject ack = acks.get(0).data();
                require(JsonCompat.keys(ack).equals(Set.of("commandId", "status")) && commandId.equals(ack.get("commandId").getAsString())
                        && "opened".equals(ack.get("status").getAsString()), "unexpected ACK data: " + ack);
                h.takeScreenshot("ws-06-open-run-ack");
            });

            evidence.check("WS-05", "run.cancelled clears the cancelled assignment through REST", () -> {
                api.cancelCurrentRun();
                int getBefore = api.requests("/mod/runs/current").size();
                server.sendEvent("run.cancelled", new JsonObject());
                h.waitFor("cancelled assignment cleared", c -> service.runId().isEmpty(), 300);
                assertEqualsCount(getBefore + 1, api.requests("/mod/runs/current").size(), "REST fetch count after run.cancelled");
                require(clientRealtime.state() == RealtimeState.CONNECTED, "run.cancelled must keep realtime connected");
                h.takeScreenshot("ws-05-run-cancelled");
            });

            evidence.check("WS-08", "Abrupt disconnect reconnects, sends client.hello again and syncs the current run via REST", () -> {
                final LocalLibriumBackend.Run run = api.issueModRun(new LocalLibriumBackend.Scenario(
                        serverAddress(), DIORITE_SLAB, DIORITE_NAME, "Test Survival", ClientRuntime.minecraftVersion()));
                int connectionsBefore = server.connectionCount();
                int attemptsBefore = server.upgradeAttempts();
                int hellosBefore = server.helloCount();
                server.abortCurrent();
                h.waitFor("reconnected hello", c -> server.connectionCount() == connectionsBefore + 1 && server.helloCount() == hellosBefore + 1, 400);
                assertEqualsCount(attemptsBefore + 1, server.upgradeAttempts(), "upgrade attempts after abrupt disconnect");
                require(server.currentConnectionActive(), "new connection is not active after reconnect");
                int getBefore = api.requests("/mod/runs/current").size();
                server.sendEvent("connection.ready", new JsonObject());
                h.waitFor("reconnect ready sync", c -> clientRealtime.state() == RealtimeState.CONNECTED
                        && run.id.equals(service.runId()) && DIORITE_SLAB.equals(service.targetId()), 300);
                assertEqualsCount(getBefore + 1, api.requests("/mod/runs/current").size(), "REST fetch count after reconnect ready");
                require(!api.containsCredential(server.helloList().get(server.helloList().size() - 1).envelope().toString()),
                        "credential leaked into reconnect client.hello");
                h.takeScreenshot("ws-08-reconnected-run");
            });

            h.runOnClient(() -> h.rawClient().setScreen(new TitleScreen()));
            h.waitForScreen(TitleScreen.class, 200);
            h.waitFor("no overlay after realtime checks", c -> !ClientCompat.hasOverlay(c), 100);
            h.waitTicks(2);
        } finally {
            if (realtime != null) realtime.close();
        }
    }

    private static String serverAddress() { return SafetyGuard.serverAddress(); }

    private static void writeObservations(LibriumService service, LocalLibriumBackend api, String runId,
                                          String serverAddress, String serverVersion) throws IOException {
        Path artifactDir = Paths.get(System.getProperty("speedruns.test.artifactDir", "build/ci/logs/metadata"));
        Files.createDirectories(artifactDir);
        JsonObject root = new JsonObject();
        root.addProperty("suite", System.getProperty("speedruns.test.suite", "smoke"));
        root.addProperty("generatedAt", Instant.now().toString());
        root.addProperty("minecraftVersion", ClientRuntime.minecraftVersion());
        root.addProperty("modVersion", ClientRuntime.speedrunsModVersion());
        root.addProperty("loaderVersion", ClientRuntime.loaderVersion());
        root.addProperty("fabricApiVersion", ClientRuntime.fabricApiVersion());
        root.addProperty("javaVersion", System.getProperty("java.version"));
        root.addProperty("runId", runId);
        root.addProperty("backendStatus", api.currentRun() == null ? "" : api.currentRun().status);
        root.addProperty("targetId", DIORITE_SLAB);
        root.addProperty("acceptedFinishEvents", acceptedEvents(api, runId, "finish").size());
        root.addProperty("serverAddress", serverAddress);
        root.addProperty("serverVersion", serverVersion);
        root.addProperty("officialServerSha1Verified", true);
        root.addProperty("loopbackOnly", true);
        root.addProperty("productionApiAllowed", false);
        Files.writeString(artifactDir.resolve("native-observations.json"),
                new GsonBuilder().setPrettyPrinting().create().toJson(root), StandardCharsets.UTF_8);
    }

    private static long backendElapsed(LocalLibriumBackend.Run run) {
        if (run.startedAtMillis == 0) return 0;
        long end = run.pausedAtMillis >= 0 ? run.pausedAtMillis : System.currentTimeMillis();
        return Math.max(0, end - run.startedAtMillis - run.accumulatedPausedMillis);
    }

    private static List<LocalLibriumBackend.RecordedRequest> acceptedEvents(LocalLibriumBackend api, String runId, String type) {
        return api.requests("/mod/runs/" + runId + "/events").stream()
                .filter(request -> request.status() == 200)
                .filter(request -> JsonCompat.parse(request.body()).getAsJsonObject().get("type").getAsString().equals(type))
                .collect(java.util.stream.Collectors.toList());
    }

    private static List<String> acceptedEventTypes(LocalLibriumBackend api, String runId) {
        return api.requests("/mod/runs/" + runId + "/events").stream()
                .filter(request -> request.status() == 200)
                .map(request -> JsonCompat.parse(request.body()).getAsJsonObject().get("type").getAsString())
                .collect(java.util.stream.Collectors.toList());
    }

    private static int itemCount(Minecraft client, String id) {
        if (client.player == null) return 0;
        com.libriumteam.speedruns_mod.client.compat.CompatId identifier =
                com.libriumteam.speedruns_mod.client.compat.CompatId.tryParse(id);
        if (identifier == null) return 0;
        net.minecraft.world.item.Item item = ItemCompat.resolveItem(identifier);
        return ClientCompat.countInventoryItem(client.player, item);
    }

    private static String hudTitle(Minecraft client) {
        try {
            var field = net.minecraft.client.gui.Gui.class.getDeclaredField("title");
            field.setAccessible(true);
            Object value = field.get(client.gui);
            return value instanceof Component component ? component.getString() : "";
        } catch (ReflectiveOperationException error) {
            throw new RuntimeException(error);
        }
    }

    private static void assertEqualsCount(long expected, long actual, String label) {
        require(expected == actual, label + ": expected " + expected + " but was " + actual);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
