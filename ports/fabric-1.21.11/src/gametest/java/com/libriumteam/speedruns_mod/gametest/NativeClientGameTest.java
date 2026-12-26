package com.libriumteam.speedruns_mod.gametest;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.libriumteam.speedruns_mod.MixinProbe;
import com.libriumteam.speedruns_mod.RealtimeState;
import com.libriumteam.speedruns_mod.client.LibriumRealtime;
import com.libriumteam.speedruns_mod.client.LibriumService;
import com.libriumteam.speedruns_mod.client.LibriumScreen;
import com.libriumteam.speedruns_mod.client.LinkAccountScreen;
import com.libriumteam.speedruns_mod.client.RunScreen;
import com.libriumteam.speedruns_mod.client.TargetItem;
import com.libriumteam.speedruns_mod.client.compat.ClientCompat;
import com.libriumteam.speedruns_mod.integration.ClientRuntime;
import com.libriumteam.speedruns_mod.integration.LocalLibriumBackend;
import com.libriumteam.speedruns_mod.integration.LocalRealtimeServer;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Native Minecraft 1.21.11 + Fabric real-client checks against the shared loopback contract fixtures. */
public final class NativeClientGameTest implements FabricClientGameTest {
    private static final String DIORITE_SLAB = "minecraft:diorite_slab";
    private static final String DIORITE_NAME = "Диоритовая плита";
    private static final String SERVER_ADDRESS = "127.0.0.1:25575";
    private static final int ICON_PIXEL_THRESHOLD = 40;

    @Override
    public void runTest(ClientGameTestContext context) {
        String suite = System.getProperty("speedruns.test.suite", "smoke");
        boolean full = "full".equals(suite);
        NativeGameEvidence evidence = new NativeGameEvidence(suite);
        try {
            ClientRuntime.writeArtifact(suite, Path.of(System.getProperty("speedruns.test.artifactDir", "build/ci/client-metadata")));
            smoke(context, evidence);
            runStandardFlow(context, evidence, full);
            try {
                evidence.complete();
            } catch (java.io.IOException persistenceFailure) {
                throw new java.io.UncheckedIOException(persistenceFailure);
            }
        } finally {
            evidence.writeJUnit();
        }
    }

    private static void smoke(ClientGameTestContext context, NativeGameEvidence evidence) {
        evidence.check("GAME-01", "Minecraft 1.21.11 window reaches the main menu", () -> {
            context.waitForScreen(TitleScreen.class);
            require(context.computeOnClient(client -> client.getWindow().handle() != 0L
                    && client.getWindow().getGuiScaledWidth() > 0), "window handle is missing");
            context.waitFor(client -> !ClientCompat.screenWidgets(client.screen).isEmpty());
            context.waitFor(client -> !ClientCompat.hasOverlay(client));
            context.waitTicks(20);
        });
        evidence.check("GAME-02", "Fabric loaded the native 1.21.11 production mod built on Java 21", () -> {
            require(FabricLoader.getInstance().isModLoaded("speedruns-mod"), "speedruns-mod is not loaded");
            String version = FabricLoader.getInstance().getModContainer("speedruns-mod").orElseThrow().getMetadata().getVersion().getFriendlyString();
            require(ClientRuntime.expectedModVersion().equals(version),
                    "loaded mod version " + version + " != expected " + ClientRuntime.expectedModVersion());
            ClientRuntime.requireExpectedRuntime(false);
        });
        evidence.check("GAME-03", "Mod initializers completed without aborting startup", () -> {
            require(FabricLoader.getInstance().isModLoaded("fabric-client-gametest-api-v1"), "Fabric GameTest did not initialize");
            require(context.computeOnClient(client -> client.screen instanceof TitleScreen), "client left the title screen during initialization");
        });
        evidence.check("GAME-04", "Client-side Mixin injection point was applied and executed", () ->
                require(MixinProbe.clientRunObserved(), "client mixin marker was not written"));
        context.takeScreenshot("native-00-main-menu");

        ButtonInfo entry = context.computeOnClient(client -> findButton(client.screen, "Librium Speedruns", client));
        evidence.check("GAME-06", "Librium Speedruns title button is visible and inside the viewport", () -> {
            require(entry != null, "title screen does not contain the Librium Speedruns button");
            require(entry.visible && entry.active && entry.width >= 100 && entry.height >= 16, "title entry is not interactive");
            int guiWidth = context.computeOnClient(client -> client.getWindow().getGuiScaledWidth());
            int guiHeight = context.computeOnClient(client -> client.getWindow().getGuiScaledHeight());
            require(entry.x >= 0 && entry.y >= 0 && entry.x + entry.width <= guiWidth && entry.y + entry.height <= guiHeight,
                    "title entry is outside the viewport");
        });
        evidence.check("GAME-07", "Title button opens the Librium Speedruns screen with account, assignment and website actions", () -> {
            click(context, entry);
            context.waitForScreen(LibriumScreen.class);
            context.waitTicks(2);
            context.takeScreenshot("native-01-speedruns-menu");
            List<String> labels = context.computeOnClient(client -> labels(client.screen));
            require(labels.contains("Привязать аккаунт"), "pairing action missing: " + labels);
            require(labels.contains("Ваше задание"), "assignment action missing: " + labels);
            require(labels.contains("Открыть сайт Librium"), "website action missing: " + labels);
        });
        evidence.check("GAME-08", "Escape returns to the main menu and the title entry remains usable", () -> {
            context.getInput().pressKey(InputConstants.KEY_ESCAPE);
            context.waitForScreen(TitleScreen.class);
            context.waitTicks(1);
            require(context.computeOnClient(client -> findButton(client.screen, "Librium Speedruns", client)) != null,
                    "title entry did not return after closing the screen");
        });
        evidence.check("E2E-19", "Real 1.21.11 client without Mod Menu exposes Librium from the title screen", () -> {
            require(FabricLoader.getInstance().isModLoaded("speedruns-mod"), "production mod is not loaded");
            require(!FabricLoader.getInstance().isModLoaded("modmenu"), "Mod Menu must not be loaded in the standard profile");
            context.waitForScreen(TitleScreen.class);
            ButtonInfo titleEntry = context.computeOnClient(client -> findButton(client.screen, "Librium Speedruns", client));
            require(titleEntry != null && titleEntry.visible && titleEntry.active, "Librium Speedruns title entry is missing");
            require(titleEntry.width >= 100 && titleEntry.height >= 16, "Librium Speedruns title entry is not interactive");
        });
    }

    private static void runStandardFlow(ClientGameTestContext context, NativeGameEvidence evidence, boolean full) {
        final int port = Integer.parseInt(System.getProperty("speedruns.test.apiPort", "48732"));
        LocalLibriumBackend backend = null;
        java.util.concurrent.atomic.AtomicReference<TestDedicatedServerContext> serverRef = new AtomicReference<>();
        try {
            backend = new LocalLibriumBackend(20, port, ClientRuntime.minecraftVersion());
            final LocalLibriumBackend api = backend;
            LibriumService service = LibriumService.INSTANCE;
            var browserField = LibriumService.class.getDeclaredField("verificationBrowser");
            browserField.setAccessible(true);
            browserField.set(service, (LibriumService.UriBrowser) uri -> { });

            evidence.check("NATIVE-UI-PAIR", "Real UI binds the test account through the local device-code contract", () -> {
                ButtonInfo entry = context.computeOnClient(client -> findButton(client.screen, "Librium Speedruns", client));
                require(entry != null && entry.active, "title entry unavailable");
                click(context, entry);
                context.waitForScreen(LibriumScreen.class);
                int devicesBefore = api.requests("/mod/auth/device").size();
                clickLabel(context, "Привязать аккаунт");
                context.waitForScreen(LinkAccountScreen.class);
                context.waitFor(client -> api.requests("/mod/auth/device").size() == devicesBefore + 1 && !service.code().isEmpty(), 400);
                require(!service.hasStoredSession(), "unapproved device must not establish a session");
                context.takeScreenshot("native-02-pairing-code");
                api.approve(api.latestUserCode(), true);
                clickLabel(context, "Проверить подтверждение");
                context.waitFor(client -> service.nickname.equals("TestRunner") && !service.busy, 400);
                context.waitFor(client -> findButton(client.screen, "Готово", client) != null, 100);
                clickLabel(context, "Готово");
                context.waitForScreen(LibriumScreen.class);
                context.waitFor(client -> findButton(client.screen, "TestRunner", client) != null, 100);
                require(service.hasStoredSession(), "UI pairing did not persist a session");
                require(!api.requests("/mod/auth/me").isEmpty()
                        && api.requests("/mod/auth/me").get(0).headers().getOrDefault("authorization", "").startsWith("Bearer lsa_"),
                        "account request was not bearer-authenticated");
                context.takeScreenshot("native-03-account-linked");
            });

            evidence.check("WS-01", "HTTP-only fixture rejects WebSocket upgrade and keeps manual REST fallback", () -> {
                LibriumRealtime realtime = LibriumRealtime.INSTANCE;
                context.waitFor(client -> realtime.state() == RealtimeState.MANUAL_SYNC, 200);
                List<LocalLibriumBackend.RecordedRequest> attempts = api.requests().stream()
                        .filter(request -> request.path().equals("/speedruns/realtime")).toList();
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
                context.waitTicks(30);
                long after = api.requests().stream().filter(request -> request.path().equals("/speedruns/realtime")).count();
                require(after == count, "manual HTTP fallback must not auto-reconnect after 404");
                require(realtime.state() == RealtimeState.MANUAL_SYNC, "realtime state changed out of manual fallback");
            });

            final LocalLibriumBackend.Scenario scenario = new LocalLibriumBackend.Scenario(
                    SERVER_ADDRESS, DIORITE_SLAB, DIORITE_NAME, "Test Survival", ClientRuntime.minecraftVersion());
            final LocalLibriumBackend.Run issued = api.issueModRun(scenario);

            evidence.check("NATIVE-ASSIGNMENT-DIORITE", "Assignment card resolves and renders the correct minecraft:diorite_slab target", () -> {
                clickLabel(context, "Ваше задание");
                context.waitForScreen(RunScreen.class);
                context.waitFor(client -> issued.id.equals(service.runId()) && !service.busy, 400);
                require(service.address().equals(issued.address), "server address differs from assignment");
                require(DIORITE_SLAB.equals(service.targetId()), "targetId differs from assignment: " + service.targetId());
                require(service.runSnapshot().version().equals(ClientRuntime.minecraftVersion()), "catalog version mismatch");
                context.waitTicks(5);
                context.takeScreenshot("native-04-assignment-diorite-slab");
                require(context.computeOnClient(client -> TargetItem.resolve(DIORITE_SLAB, ClientRuntime.minecraftVersion()) == Items.DIORITE_SLAB),
                        "TargetItem did not resolve minecraft:diorite_slab");
                String expectedName = context.computeOnClient(client -> new ItemStack(Items.DIORITE_SLAB).getHoverName().getString());
                String renderedName = context.computeOnClient(client -> TargetItem.name(DIORITE_SLAB, DIORITE_NAME, ClientRuntime.minecraftVersion()).getString());
                require(!renderedName.isBlank() && renderedName.equals(expectedName),
                        "diorite slab display name mismatch: " + renderedName + " != " + expectedName);
                IconPixels pixels = captureIconPixels(context, "native-05-diorite-slab-icon");
                require(pixels.lightNeutral() >= ICON_PIXEL_THRESHOLD,
                        "minecraft:diorite_slab rendered no light near-neutral slab pixels: " + pixels);
            });

            evidence.check("NATIVE-START-AFTER-JOIN", "Temporary matching 1.21.11 dedicated server starts and start is sent only after real join", () -> {
                require(api.requests("/mod/runs/" + issued.id + "/events").isEmpty(), "event before clicking connect");
                Screen productScreen = context.computeOnClient(client -> client.screen);
                Properties properties = new Properties();
                properties.setProperty("server-ip", "127.0.0.1");
                properties.setProperty("server-port", "25575");
                properties.setProperty("online-mode", "false");
                properties.setProperty("level-name", "world");
                properties.setProperty("motd", "Librium native 1.21.11 temporary server");
                serverRef.set(context.worldBuilder().createServer(properties));
                require(serverRef.get() != null, "dedicated server context missing");
                require(MixinProbe.serverLoadObserved(), "server mixin marker was not written");
                context.runOnClient(client -> client.setScreen(productScreen));
                context.waitForScreen(RunScreen.class);
                context.waitTicks(2);
                require(api.requests("/mod/runs/" + issued.id + "/events").isEmpty(), "start was sent before real connect click");
                require(!service.running() && service.runStatus().equals("issued"), "run active before join");
                clickLabel(context, "Начать и подключиться");
                context.waitFor(client -> client.player != null && client.level != null, 1_200);
                context.waitFor(client -> service.running() && service.runStatus().equals("running"), 600);
                context.waitTicks(10);
                require("running".equals(api.currentRun().status), "backend did not enter running state");
                assertEqualsCount(1, acceptedEvents(api, issued.id, "start").size(), "accepted start event count");
                List<String> eventTypes = acceptedEventTypes(api, issued.id);
                require(!eventTypes.isEmpty() && eventTypes.get(0).equals("start"), "first accepted event must be start: " + eventTypes);
                context.takeScreenshot("native-06-joined-started");
            });

            evidence.check("NATIVE-HUD-TIMER", "HUD timer advances after confirmed start", () -> {
                long first = service.elapsedNowMilliseconds();
                context.waitFor(client -> service.elapsedNowMilliseconds() >= first + 100, 100);
                require(service.elapsedNowMilliseconds() > first, "timer did not advance");
                require(service.running(), "run stopped while waiting");
            });

            evidence.check("NATIVE-UNRELATED", "Unrelated minecraft:dirt item keeps the run active and sends no finish", () -> {
                TestDedicatedServerContext runningServer = serverRef.get();
                require(runningServer != null, "dedicated server is not running");
                runningServer.runCommand("give @a minecraft:dirt 1");
                context.waitFor(client -> itemCount(client, "minecraft:dirt") > 0, 200);
                context.waitTicks(10);
                require(service.running() && "running".equals(api.currentRun().status), "unrelated item finished or paused the run");
                assertEqualsCount(0, acceptedEvents(api, issued.id, "finish").size(), "accepted finish events after unrelated item");
                assertEqualsCount(0, api.requests("/mod/runs/" + issued.id + "/events").stream()
                        .filter(request -> request.status() == 200 && request.body().contains("\"type\":\"finish\"")).count(), "finish requests after dirt");
                context.takeScreenshot("native-07-unrelated-dirt");
            });

            evidence.check("NATIVE-PAUSE-RESUME", "Standard disconnect pauses the timer and reconnect resumes the same runId", () -> {
                TestDedicatedServerContext runningServer = serverRef.get();
                require(runningServer != null, "dedicated server is not running");
                require(!api.requests("/mod/runs/" + issued.id + "/events").stream()
                        .anyMatch(request -> request.status() == 200 && request.body().contains("\"type\":\"disconnect\"")), "pause already sent");
                context.runOnClient(client -> client.disconnectFromWorld(Component.literal("Native 1.21.11 pause check")));
                context.waitFor(client -> client.player == null && client.level == null
                        && client.screen instanceof JoinMultiplayerScreen, 400);
                context.waitFor(client -> !service.busy && api.currentRun() != null && api.currentRun().pausedAtMillis >= 0
                        && !service.running() && service.runSnapshot().serverPaused(), 400);
                require(issued.id.equals(service.runId()) && issued.id.equals(api.currentRun().id), "disconnect pause changed runId");
                assertEqualsCount(1, acceptedEvents(api, issued.id, "disconnect").size(), "accepted disconnect events");
                long frozen = service.elapsedNowMilliseconds();
                long backendFrozen = backendElapsed(api.currentRun());
                require(frozen >= 0 && frozen == backendFrozen, "paused timer differs from backend: " + frozen + " vs " + backendFrozen);
                context.waitTicks(40);
                require(service.elapsedNowMilliseconds() == frozen, "client timer moved while paused");
                require(backendElapsed(api.currentRun()) == backendFrozen, "backend timer moved while paused");
                context.takeScreenshot("native-08-paused-disconnected");

                clickLabel(context, "Librium Speedruns");
                context.waitForScreen(RunScreen.class);
                context.waitFor(client -> !service.busy && issued.id.equals(service.runId())
                        && service.runSnapshot().serverPaused(), 400);
                require(service.elapsedNowMilliseconds() == frozen, "reloaded paused timer changed");
                context.takeScreenshot("native-09-resume-card");
                clickLabel(context, "Продолжить и подключиться");
                context.waitFor(client -> client.player != null && client.level != null && service.running()
                        && issued.id.equals(service.runId()) && service.runStatus().equals("running")
                        && !service.runSnapshot().serverPaused() && !service.busy, 1_200);
                LocalLibriumBackend.Run resumed = api.currentRun();
                require(resumed != null && issued.id.equals(resumed.id) && "running".equals(resumed.status)
                        && resumed.pausedAtMillis < 0, "backend did not resume the same runId");
                long started = service.elapsedNowMilliseconds();
                context.waitFor(client -> service.elapsedNowMilliseconds() >= started + 100, 100);
                require(service.elapsedNowMilliseconds() > started, "timer did not advance after resume");
                List<String> types = acceptedEventTypes(api, issued.id);
                require(types.stream().filter("start"::equals).count() >= 2, "resume did not send a second start: " + types);
                context.takeScreenshot("native-10-resumed");
            });

            final String finishedRunId = issued.id;
            AtomicReference<Long> revisionBeforeFinish = new AtomicReference<>(-1L);
            evidence.check("NATIVE-FINISH", "One minecraft:diorite_slab through game state emits exactly one accepted finish with the right targetId", () -> {
                TestDedicatedServerContext runningServer = serverRef.get();
                require(runningServer != null, "dedicated server is not running");
                require("running".equals(api.currentRun().status) && api.currentRun().pausedAtMillis < 0, "run must be running before finish");
                revisionBeforeFinish.set(api.currentRun().revision);
                assertEqualsCount(0, acceptedEvents(api, issued.id, "finish").size(), "finish requests before target");
                runningServer.runCommand("give @a minecraft:diorite_slab 1");
                context.waitFor(client -> itemCount(client, DIORITE_SLAB) > 0, 200);
                context.waitFor(client -> "finished".equals(api.currentRun().status) && !service.running(), 600);
                context.waitTicks(2);
                context.takeScreenshot("native-11-finished");
                List<LocalLibriumBackend.RecordedRequest> acceptedFinish = acceptedEvents(api, issued.id, "finish");
                assertEqualsCount(1, acceptedFinish.size(), "accepted finish event count");
                JsonObject finishBody = JsonParser.parseString(acceptedFinish.get(0).body()).getAsJsonObject();
                require(DIORITE_SLAB.equals(finishBody.get("targetId").getAsString()),
                        "finish targetId mismatch: " + finishBody);
                require(api.currentRun().revision == revisionBeforeFinish.get() + 1,
                        "finish revision did not increase exactly once: " + revisionBeforeFinish.get() + " -> " + api.currentRun().revision);
                require(!service.running(), "client still considers completed run active");
                require(service.runId().isEmpty(), "completed assignment should be cleared after terminal finish");
                String title = context.computeOnClient(NativeClientGameTest::hudTitle);
                require(title.contains("Предмет получен!") || title.contains("Получено!"), "completion title missing: " + title);
            });

            evidence.check("NATIVE-FINISH-SAFE-DUPLICATES", "Finish notification is stable with no duplicate accepted finish", () -> {
                long revision = api.currentRun().revision;
                context.waitTicks(30);
                Thread.sleep(150);
                context.waitTicks(10);
                assertEqualsCount(1, acceptedEvents(api, finishedRunId, "finish").size(), "finish events after waiting");
                assertEqualsCount(revision, api.currentRun().revision, "run revision after notification");
                require(!service.running(), "completed run still marked running");
                context.takeScreenshot("native-12-finished-stable");
            });

            TestDedicatedServerContext activeServer = serverRef.getAndSet(null);
            if (activeServer != null) {
                activeServer.close();
                context.waitFor(client -> client.player == null && client.level == null, 400);
                context.waitTicks(3);
                context.setScreen(TitleScreen::new);
                context.waitForScreen(TitleScreen.class);
                context.waitFor(client -> !ClientCompat.hasOverlay(client), 100);
            }

            writeObservations(service, api, issued.id);

            if (full) {
                runFullRealtimeChecks(context, evidence, api, service, port);
            }
        } catch (AssertionError | RuntimeException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new RuntimeException(failure);
        } finally {
            if (serverRef.get() != null) { try { serverRef.get().close(); } catch (RuntimeException ignored) { } }
            if (backend != null) backend.close();
        }
    }

    private static void runFullRealtimeChecks(ClientGameTestContext context, NativeGameEvidence evidence,
                                              LocalLibriumBackend api, LibriumService service, int port) throws Exception {
        api.relocateToRandomPort();
        LocalRealtimeServer realtime = null;
        try {
            realtime = new LocalRealtimeServer(port, api);
            final LocalRealtimeServer server = realtime;
            final LibriumRealtime clientRealtime = LibriumRealtime.INSTANCE;

            evidence.check("WS-02", "Authenticated WebSocket handshake carries bearer header, no token in URL and sends client.hello", () -> {
                ButtonInfo entry = context.computeOnClient(client -> findButton(client.screen, "Librium Speedruns", client));
                require(entry != null && entry.active, "title entry unavailable");
                click(context, entry);
                context.waitForScreen(LibriumScreen.class);
                require(clientRealtime.state() == RealtimeState.MANUAL_SYNC, "expected manual HTTP fallback before WebSocket enablement");
                clickLabel(context, RealtimeState.MANUAL_SYNC.action());
                context.waitFor(client -> server.upgradeAttempts() == 1 && server.connectionCount() == 1 && server.helloCount() == 1, 300);
                LocalRealtimeServer.UpgradeAttempt attempt = server.lastUpgradeAttempt();
                require(attempt != null && attempt.path().equals(LocalRealtimeServer.WEBSOCKET_PATH), "unexpected upgrade audit");
                require(!attempt.queryPresent() && !attempt.tokenInUrl(), "realtime URL must not carry query/token");
                require(attempt.authorizationHeaderPresent() && attempt.authorized(), "upgrade bearer token missing/invalid");
                require(server.allUpgradeAttemptsAuthorized(), "unauthorized upgrade attempt observed");
                JsonObject envelope = server.helloList().get(0).envelope();
                require(envelope.keySet().equals(Set.of("v", "type", "data")) && envelope.get("v").getAsInt() == 1
                        && "client.hello".equals(envelope.get("type").getAsString()), "unexpected client.hello envelope");
                JsonObject data = server.helloList().get(0).data();
                require(data.keySet().equals(Set.of("minecraftVersion", "modVersion", "deviceName")), "client.hello keys: " + data.keySet());
                require(ClientRuntime.minecraftVersion().equals(data.get("minecraftVersion").getAsString()), "client.hello minecraftVersion mismatch");
                require(ClientRuntime.expectedModVersion().equals(data.get("modVersion").getAsString()), "client.hello modVersion mismatch");
                require(!api.containsCredential(envelope.toString()), "credential leaked into client.hello");
                context.waitTicks(2);
                context.takeScreenshot("ws-02-handshake-hello");
            });

            evidence.check("WS-03", "connection.ready triggers REST sync and loads the current assignment", () -> {
                LocalLibriumBackend.Run run = api.issueModRun(new LocalLibriumBackend.Scenario(
                        SERVER_ADDRESS, "minecraft:emerald", "Изумруд", "Test Survival", ClientRuntime.minecraftVersion()));
                int getBefore = api.requests("/mod/runs/current").size();
                server.sendEvent("connection.ready", new JsonObject());
                context.waitFor(client -> clientRealtime.state() == RealtimeState.CONNECTED
                        && run.id.equals(service.runId()) && "minecraft:emerald".equals(service.targetId()), 300);
                assertEqualsCount(getBefore + 1, api.requests("/mod/runs/current").size(), "REST fetch count after connection.ready");
                assertEqualsCount(1, server.sentEventCount("connection.ready"), "connection.ready send count");
                context.takeScreenshot("ws-03-connected-ready");
            });

            evidence.check("WS-04", "run.changed refreshes the assignment through REST", () -> {
                LocalLibriumBackend.Run run = api.issueModRun(new LocalLibriumBackend.Scenario(
                        SERVER_ADDRESS, DIORITE_SLAB, DIORITE_NAME, "Test Survival", ClientRuntime.minecraftVersion()));
                int getBefore = api.requests("/mod/runs/current").size();
                JsonObject data = new JsonObject();
                data.addProperty("runId", run.id);
                data.addProperty("revision", run.revision);
                data.addProperty("status", run.status);
                server.sendEvent("run.changed", data);
                context.waitFor(client -> run.id.equals(service.runId()) && DIORITE_SLAB.equals(service.targetId()), 300);
                assertEqualsCount(getBefore + 1, api.requests("/mod/runs/current").size(), "REST fetch count after run.changed");
                require(clientRealtime.state() == RealtimeState.CONNECTED, "run.changed must keep realtime connected");
                context.takeScreenshot("ws-04-run-changed");
            });

            evidence.check("WS-06", "client.open_run refreshes REST, opens RunScreen and ACKs opened", () -> {
                LocalLibriumBackend.Run run = api.issueModRun(new LocalLibriumBackend.Scenario(
                        SERVER_ADDRESS, DIORITE_SLAB, DIORITE_NAME, "Test Survival", ClientRuntime.minecraftVersion()));
                String commandId = UUID.randomUUID().toString();
                JsonObject data = new JsonObject();
                data.addProperty("commandId", commandId);
                data.addProperty("runId", run.id);
                int getBefore = api.requests("/mod/runs/current").size();
                server.sendEvent("client.open_run", data);
                context.waitFor(client -> server.ackCount() >= 1 && client.screen instanceof RunScreen
                        && run.id.equals(service.runId()), 300);
                assertEqualsCount(getBefore + 1, api.requests("/mod/runs/current").size(), "REST fetch count after client.open_run");
                List<LocalRealtimeServer.ClientAck> acks = server.ackList();
                assertEqualsCount(1, acks.size(), "client.command_ack count");
                JsonObject envelope = acks.get(0).envelope();
                require(envelope.keySet().equals(Set.of("v", "type", "data")) && envelope.get("v").getAsInt() == 1
                        && "client.command_ack".equals(envelope.get("type").getAsString()), "unexpected client.command_ack");
                JsonObject ack = acks.get(0).data();
                require(ack.keySet().equals(Set.of("commandId", "status")) && commandId.equals(ack.get("commandId").getAsString())
                        && "opened".equals(ack.get("status").getAsString()), "unexpected ACK data: " + ack);
                context.takeScreenshot("ws-06-open-run-ack");
            });

            evidence.check("WS-05", "run.cancelled clears the cancelled assignment through REST", () -> {
                api.cancelCurrentRun();
                int getBefore = api.requests("/mod/runs/current").size();
                server.sendEvent("run.cancelled", new JsonObject());
                context.waitFor(client -> service.runId().isEmpty(), 300);
                assertEqualsCount(getBefore + 1, api.requests("/mod/runs/current").size(), "REST fetch count after run.cancelled");
                require(clientRealtime.state() == RealtimeState.CONNECTED, "run.cancelled must keep realtime connected");
                context.takeScreenshot("ws-05-run-cancelled");
            });

            evidence.check("WS-08", "Abrupt disconnect reconnects, sends client.hello again and syncs the current run via REST", () -> {
                final LocalLibriumBackend.Run run = api.issueModRun(new LocalLibriumBackend.Scenario(
                        SERVER_ADDRESS, DIORITE_SLAB, DIORITE_NAME, "Test Survival", ClientRuntime.minecraftVersion()));
                int connectionsBefore = server.connectionCount();
                int attemptsBefore = server.upgradeAttempts();
                int hellosBefore = server.helloCount();
                server.abortCurrent();
                context.waitFor(client -> server.connectionCount() == connectionsBefore + 1 && server.helloCount() == hellosBefore + 1, 400);
                assertEqualsCount(attemptsBefore + 1, server.upgradeAttempts(), "upgrade attempts after abrupt disconnect");
                require(server.currentConnectionActive(), "new connection is not active after reconnect");
                int getBefore = api.requests("/mod/runs/current").size();
                server.sendEvent("connection.ready", new JsonObject());
                context.waitFor(client -> clientRealtime.state() == RealtimeState.CONNECTED
                        && run.id.equals(service.runId()) && DIORITE_SLAB.equals(service.targetId()), 300);
                assertEqualsCount(getBefore + 1, api.requests("/mod/runs/current").size(), "REST fetch count after reconnect ready");
                require(!api.containsCredential(server.helloList().get(server.helloList().size() - 1).envelope().toString()),
                        "credential leaked into reconnect client.hello");
                context.takeScreenshot("ws-08-reconnected-run");
            });

            context.setScreen(TitleScreen::new);
            context.waitForScreen(TitleScreen.class);
            context.waitFor(client -> !ClientCompat.hasOverlay(client), 100);
        } finally {
            if (realtime != null) realtime.close();
        }
    }

    private static void writeObservations(LibriumService service, LocalLibriumBackend api, String runId) throws IOException {
        Path artifactDir = Path.of(System.getProperty("speedruns.test.artifactDir", "build/ci/client-metadata"));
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
        root.addProperty("serverAddress", SERVER_ADDRESS);
        root.addProperty("loopbackOnly", true);
        root.addProperty("productionApiAllowed", false);
        Files.writeString(artifactDir.resolve("native-observations.json"),
                new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(root), StandardCharsets.UTF_8);
    }

    private static long backendElapsed(LocalLibriumBackend.Run run) {
        if (run.startedAtMillis == 0) return 0;
        long end = run.pausedAtMillis >= 0 ? run.pausedAtMillis : System.currentTimeMillis();
        return Math.max(0, end - run.startedAtMillis - run.accumulatedPausedMillis);
    }

    private static List<LocalLibriumBackend.RecordedRequest> acceptedEvents(LocalLibriumBackend api, String runId, String type) {
        return api.requests("/mod/runs/" + runId + "/events").stream()
                .filter(request -> request.status() == 200)
                .filter(request -> JsonParser.parseString(request.body()).getAsJsonObject().get("type").getAsString().equals(type))
                .toList();
    }

    private static List<String> acceptedEventTypes(LocalLibriumBackend api, String runId) {
        return api.requests("/mod/runs/" + runId + "/events").stream()
                .filter(request -> request.status() == 200)
                .map(request -> JsonParser.parseString(request.body()).getAsJsonObject().get("type").getAsString())
                .toList();
    }

    private static IconPixels captureIconPixels(ClientGameTestContext context, String screenshotName) {
        Path screenshot = context.takeScreenshot(screenshotName);
        context.waitTicks(1);
        return context.computeOnClient(client -> classifyIcon(client, screenshot));
    }

    private static IconPixels classifyIcon(Minecraft client, Path screenshot) {
        try {
            NativeImage image = NativeImage.read(Files.readAllBytes(screenshot));
            try {
                int scale = Math.max(1, client.getWindow().getGuiScale());
                int guiWidth = client.getWindow().getGuiScaledWidth();
                int guiHeight = client.getWindow().getGuiScaledHeight();
                int top = Math.max(8, Math.min(guiHeight / 2 - 116, guiHeight - 236));
                int cx = Math.round(guiWidth / 2.0f * scale);
                int cy = Math.round((top + 100.0f) * scale);
                int half = Math.max(4, Math.round(9.0f * scale));
                int x0 = Math.max(0, cx - half), y0 = Math.max(0, cy - half);
                int x1 = Math.min(image.getWidth() - 1, cx + half), y1 = Math.min(image.getHeight() - 1, cy + half);
                int lightNeutral = 0, teal = 0, red = 0;
                for (int py = y0; py <= y1; py++) {
                    for (int px = x0; px <= x1; px++) {
                        int pixel = image.getPixel(px, py);
                        int r = (pixel >>> 16) & 0xFF, g = (pixel >>> 8) & 0xFF, b = pixel & 0xFF;
                        int max = Math.max(r, Math.max(g, b));
                        int min = Math.min(r, Math.min(g, b));
                        if (g > 110 && b > 110 && r < g * 0.7 && r < b * 0.7) teal++;
                        else if (r > 120 && r > g * 1.4 && r > b * 1.4) red++;
                        else if (max - min < 24 && r >= 120 && r <= 235) lightNeutral++;
                    }
                }
                return new IconPixels(lightNeutral, teal, red);
            } finally {
                image.close();
            }
        } catch (IOException failure) {
            throw new RuntimeException(failure);
        }
    }

    private record IconPixels(int lightNeutral, int teal, int red) {
        @Override public String toString() { return "lightNeutral=" + lightNeutral + " teal=" + teal + " red=" + red; }
    }

    private static int itemCount(Minecraft client, String id) {
        int count = 0;
        for (var stack : client.player.getInventory().getNonEquipmentItems()) {
            if (!stack.isEmpty() && BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(id)) count += stack.getCount();
        }
        return count;
    }

    private static String hudTitle(Minecraft client) {
        try {
            var field = net.minecraft.client.gui.Gui.class.getDeclaredField("title");
            field.setAccessible(true);
            Object value = field.get(client.gui);
            return value instanceof Component component ? component.getString() : "";
        } catch (ReflectiveOperationException error) { throw new RuntimeException(error); }
    }

    private static ButtonInfo availableButton(ClientGameTestContext context, String label) {
        context.waitFor(client -> {
            ButtonInfo button = findButton(client.screen, label, client);
            return button != null && button.active;
        }, 400);
        return context.computeOnClient(client -> findButton(client.screen, label, client));
    }

    private static void clickLabel(ClientGameTestContext context, String label) { click(context, availableButton(context, label)); }

    private static void click(ClientGameTestContext context, ButtonInfo button) {
        double targetX = (button.x + button.width / 2.0) * button.scaleX;
        double targetY = (button.y + button.height / 2.0) * button.scaleY;
        context.getInput().setCursorPos(targetX, targetY);
        context.waitTick();
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
    }

    private static ButtonInfo findButton(Screen screen, String label, Minecraft client) {
        if (screen == null) return null;
        for (AbstractWidget widget : ClientCompat.screenWidgets(screen)) {
            if (widget instanceof Button button && button.getMessage().getString().equals(label)) {
                double scaleX = (double) client.getWindow().getScreenWidth() / client.getWindow().getGuiScaledWidth();
                double scaleY = (double) client.getWindow().getScreenHeight() / client.getWindow().getGuiScaledHeight();
                return new ButtonInfo(button.getX(), button.getY(), button.getWidth(), button.getHeight(),
                        button.visible, button.active, scaleX, scaleY);
            }
        }
        return null;
    }

    private static List<String> labels(Screen screen) {
        List<String> result = new ArrayList<>();
        if (screen != null) for (AbstractWidget widget : ClientCompat.screenWidgets(screen)) result.add(widget.getMessage().getString());
        return result;
    }

    private static void assertEqualsCount(long expected, long actual, String label) {
        require(expected == actual, label + ": expected " + expected + " but was " + actual);
    }

    private static void require(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
    private record ButtonInfo(int x, int y, int width, int height, boolean visible, boolean active, double scaleX, double scaleY) {}
}
