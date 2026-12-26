package com.libriumteam.speedruns_mod.gametest;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.libriumteam.speedruns_mod.MixinProbe;
import com.libriumteam.speedruns_mod.RealtimeState;
import com.libriumteam.speedruns_mod.client.AccountScreen;
import com.libriumteam.speedruns_mod.client.LibriumRealtime;
import com.libriumteam.speedruns_mod.client.LibriumService;
import com.libriumteam.speedruns_mod.client.LibriumScreen;
import com.libriumteam.speedruns_mod.client.LinkAccountScreen;
import com.libriumteam.speedruns_mod.client.RunScreen;
import com.libriumteam.speedruns_mod.client.compat.WidgetCompat;
import com.libriumteam.speedruns_mod.integration.ClientRuntime;
import com.libriumteam.speedruns_mod.integration.LocalLibriumBackend;
import com.libriumteam.speedruns_mod.integration.LocalRealtimeServer;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Real-client checks. The test mod is loaded only by Loom's clientGameTest run. */
public final class SpeedrunsClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("speedruns-mod-gametest");

    @Override
    public void runTest(ClientGameTestContext context) {
        String suite = System.getProperty("speedruns.test.suite", "smoke");
        boolean full = "full".equals(suite);
        GameEvidence evidence = new GameEvidence(suite);
        try {
            ClientRuntime.writeArtifact(suite, Path.of(System.getProperty("speedruns.test.artifactDir", "build/ci/client-metadata")));
            smoke(context, evidence);
            runStandardFlow(context, evidence, full);
            if (full) {
                captureNoModMenuTitleEvidence(context);
            }
            try {
                evidence.complete();
            } catch (java.io.IOException persistenceFailure) {
                throw new java.io.UncheckedIOException(persistenceFailure);
            }
        } finally {
            evidence.writeJUnit();
        }
    }

    private static void smoke(ClientGameTestContext context, GameEvidence evidence) {
        evidence.check("GAME-01", "Minecraft window reaches the main menu", () -> {
            context.waitForScreen(TitleScreen.class);
            require(context.computeOnClient(client -> client.getWindow().handle() != 0L && client.getWindow().getGuiScaledWidth() > 0), "window handle is missing");
            context.waitFor(client -> !Screens.getWidgets(client.gui.screen()).isEmpty());
            context.waitFor(client -> client.gui.overlay() == null);
            context.waitTicks(20);
        });
        evidence.check("GAME-02", "Fabric loaded the production mod", () -> {
            require(FabricLoader.getInstance().isModLoaded("speedruns-mod"), "speedruns-mod is not loaded");
            String version = FabricLoader.getInstance().getModContainer("speedruns-mod").orElseThrow().getMetadata().getVersion().getFriendlyString();
            require(ClientRuntime.expectedModVersion().equals(version),
                    "loaded mod version " + version + " != expected " + ClientRuntime.expectedModVersion());
            ClientRuntime.requireExpectedRuntime(false);
        });
        evidence.check("GAME-03", "Mod initializers completed without aborting client startup", () -> {
            require(FabricLoader.getInstance().isModLoaded("fabric-client-gametest-api-v1"), "Fabric GameTest did not initialize");
            require(context.computeOnClient(client -> client.gui.screen() instanceof TitleScreen), "client left the title screen during initialization");
        });
        evidence.check("GAME-04", "Mixin injection point was applied and executed", () -> require(MixinProbe.clientRunObserved(), "client mixin marker was not written"));
        context.takeScreenshot("01-main-menu");

        ButtonInfo entry = context.computeOnClient(client -> findButton(client.gui.screen(), "Librium Speedruns", client));
        evidence.check("GAME-06", "Librium Speedruns button is visible and inside viewport", () -> {
            require(entry != null, "title screen does not contain the Librium Speedruns button");
            require(entry.visible && entry.active && entry.width >= 100 && entry.height >= 16, "title entry is not interactive");
            int guiWidth = context.computeOnClient(client -> client.getWindow().getGuiScaledWidth());
            int guiHeight = context.computeOnClient(client -> client.getWindow().getGuiScaledHeight());
            require(entry.x >= 0 && entry.y >= 0 && entry.x + entry.width <= guiWidth && entry.y + entry.height <= guiHeight, "title entry is outside the viewport");
        });

        evidence.check("GAME-07", "Button opens the Librium Speedruns section", () -> {
            click(context, entry);
            context.waitForScreen(LibriumScreen.class);
            context.waitTicks(2);
            context.takeScreenshot("02-speedruns-menu");
            List<String> labels = context.computeOnClient(client -> labels(client.gui.screen()));
            require(labels.contains("Привязать аккаунт"), "pairing action is missing: " + labels);
            require(labels.contains("Ваше задание"), "assignment action is missing: " + labels);
            require(labels.contains("Открыть сайт Librium"), "website action is missing: " + labels);
        });
        evidence.check("GAME-08", "Escape returns to the main menu and entry remains usable", () -> {
            context.getInput().pressKey(InputConstants.KEY_ESCAPE);
            context.waitForScreen(TitleScreen.class);
            context.waitTicks(1);
            require(context.computeOnClient(client -> findButton(client.gui.screen(), "Librium Speedruns", client)) != null, "title entry did not return after closing the screen");
        });
        evidence.check("E2E-19", "Real client without Mod Menu exposes Librium through the title screen", () -> {
            require(FabricLoader.getInstance().isModLoaded("speedruns-mod"), "production mod is not loaded");
            require(!FabricLoader.getInstance().isModLoaded("modmenu"), "Mod Menu must not be loaded in the no-Mod-Menu profile");
            context.waitForScreen(TitleScreen.class);
            ButtonInfo titleEntry = context.computeOnClient(client -> findButton(client.gui.screen(), "Librium Speedruns", client));
            require(titleEntry != null && titleEntry.visible && titleEntry.active, "Librium Speedruns title entry is missing without Mod Menu");
            require(titleEntry.width >= 100 && titleEntry.height >= 16, "Librium Speedruns title entry is not interactive without Mod Menu");
        });
    }

    private static void runStandardFlow(ClientGameTestContext context, GameEvidence evidence, boolean full) {
        final int port = Integer.parseInt(System.getProperty("speedruns.test.apiPort", "48731"));
        LocalLibriumBackend backend = null;
        java.util.concurrent.atomic.AtomicReference<TestDedicatedServerContext> serverRef = new java.util.concurrent.atomic.AtomicReference<>();
        try {
            backend = new LocalLibriumBackend(20, port, ClientRuntime.minecraftVersion());
            final LocalLibriumBackend api = backend;
            LibriumService service = LibriumService.INSTANCE;
            var browserField = LibriumService.class.getDeclaredField("verificationBrowser");
            browserField.setAccessible(true);
            // Keep OS browser launch out of automation; device authorization and UI still run normally.
            browserField.set(service, (LibriumService.UriBrowser) uri -> { });

            evidence.check("E2E-01", "Expired device code answered with HTTP 410 requires a new code and binds no account", () -> {
                ButtonInfo entry = context.computeOnClient(client -> findButton(client.gui.screen(), "Librium Speedruns", client));
                require(entry != null && entry.active, "title entry unavailable");
                click(context, entry);
                context.waitForScreen(LibriumScreen.class);
                int devicesBefore = api.requests("/mod/auth/device").size();
                clickLabel(context, "Привязать аккаунт");
                context.waitForScreen(LinkAccountScreen.class);
                context.waitFor(client -> api.requests("/mod/auth/device").size() == devicesBefore + 1 && !service.code().isEmpty(), 400);
                String expiredCode = service.code();
                api.failNext("/mod/auth/token", 410, "EXPIRED");
                clickLabel(context, "Проверить подтверждение");
                context.waitFor(client -> !service.busy && service.code().isEmpty() && service.message.contains("истёк"), 400);
                context.waitFor(client -> {
                    ButtonInfo button = findButton(client.gui.screen(), "Получить новый код", client);
                    return button != null && button.visible && button.active;
                }, 100);
                require(!service.hasStoredSession(), "HTTP 410 expired code must not establish a session");
                require(service.nickname.isEmpty(), "HTTP 410 expired code must not set nickname");
                require(!storedTokenPresent(), "HTTP 410 expired code must not persist credentials");
                List<LocalLibriumBackend.RecordedRequest> polls = api.requests("/mod/auth/token");
                require(!polls.isEmpty() && polls.get(polls.size() - 1).status() == 410, "expected a local API 410 token response");
                assertEqualsCount(0, api.requests("/mod/auth/me").size(), "account query after expired code");
                ButtonInfo confirm = context.computeOnClient(client -> findButton(client.gui.screen(), "Проверить подтверждение", client));
                require(confirm != null && !confirm.active, "expired code must not remain confirmable");
                ButtonInfo newCode = context.computeOnClient(client -> findButton(client.gui.screen(), "Получить новый код", client));
                require(newCode != null && newCode.visible && newCode.active, "new code request must be available");
                context.takeScreenshot("e2e-01-code-expired");
                VisualMatrix.recordBaseline(context, "e2e-01-code-expired");
                clickLabel(context, "Получить новый код");
                context.waitFor(client -> api.requests("/mod/auth/device").size() == devicesBefore + 2 && !service.code().isEmpty() && !service.busy, 400);
                require(!expiredCode.equals(service.code()), "new pairing code was not issued after expiry");
                require(!service.hasStoredSession() && service.nickname.isEmpty(), "requesting a new code must not bind an account");
                context.takeScreenshot("e2e-01-new-code");
                context.getInput().pressKey(InputConstants.KEY_ESCAPE);
                context.waitForScreen(LibriumScreen.class);
                context.getInput().pressKey(InputConstants.KEY_ESCAPE);
                context.waitForScreen(TitleScreen.class);
                context.waitTicks(2);
            });

            evidence.check("E2E-02", "FLOW-LATE-POLL alias: cancelled poll response does not establish a session or nickname", () -> {
                ButtonInfo entry = context.computeOnClient(client -> findButton(client.gui.screen(), "Librium Speedruns", client));
                require(entry != null && entry.active, "title entry unavailable");
                int devicesBefore = api.requests("/mod/auth/device").size();
                int tokensBefore = api.requests("/mod/auth/token").size();
                click(context, entry);
                context.waitForScreen(LibriumScreen.class);
                clickLabel(context, "Привязать аккаунт");
                context.waitForScreen(LinkAccountScreen.class);
                context.waitFor(client -> api.requests("/mod/auth/device").size() == devicesBefore + 1 && !service.code().isEmpty(), 400);
                String userCode = service.code();
                api.approve(userCode, true);
                api.latchNextTokenResponse();
                clickLabel(context, "Проверить подтверждение");
                boolean reached;
                try { reached = api.awaitLatchedTokenRequest(2_000L); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); reached = false; }
                require(reached, "poll request did not reach the local API");
                context.getInput().pressKey(InputConstants.KEY_ESCAPE);
                context.waitForScreen(LibriumScreen.class);
                api.releaseLatchedTokenResponse();
                context.waitFor(client -> !service.busy, 200);
                context.waitTicks(5);
                require(!service.hasStoredSession(), "cancelled poll must not establish a session");
                require(service.nickname.isEmpty(), "cancelled poll must not set nickname");
                assertEqualsCount(0, api.requests("/mod/auth/me").size(), "account query after cancelled poll");
                require(api.requests("/mod/auth/token").size() == tokensBefore + 1, "expected one held token poll");
                context.getInput().pressKey(InputConstants.KEY_ESCAPE);
                context.waitForScreen(TitleScreen.class);
                context.waitTicks(2);
            });

            evidence.check("FLOW-01", "Open Librium section while unauthenticated", () -> {
                ButtonInfo entry = context.computeOnClient(client -> findButton(client.gui.screen(), "Librium Speedruns", client));
                require(entry != null && entry.active, "title entry unavailable");
                click(context, entry);
                context.waitForScreen(LibriumScreen.class);
                context.waitFor(client -> findButton(client.gui.screen(), "Привязать аккаунт", client) != null);
            });
            evidence.check("FLOW-02", "Start pairing and receive one-time code from local API", () -> {
                int expectedDevices = api.requests("/mod/auth/device").size() + 1;
                clickLabel(context, "Привязать аккаунт");
                context.waitForScreen(LinkAccountScreen.class);
                context.waitFor(client -> api.requests("/mod/auth/device").size() == expectedDevices && !service.code().isEmpty(), 400);
                require(!service.code().isEmpty(), "one-time user code was not received");
                require(!service.hasStoredSession(), "unapproved device must not have a session");
                context.takeScreenshot("03-account-linking");
            });
            evidence.check("FLOW-03", "Backend approval produces authorized user in real UI", () -> {
                api.approve(api.latestUserCode(), true);
                int expectedTokens = api.requests("/mod/auth/token").size() + 1;
                clickLabel(context, "Проверить подтверждение");
                context.waitFor(client -> service.nickname.equals("TestRunner") && !service.busy, 400);
                context.waitFor(client -> findButton(client.gui.screen(), "Готово", client) != null, 100);
                context.takeScreenshot("04-account-linked");
                assertEqualsCount(expectedTokens, api.requests("/mod/auth/token").size(), "token exchange count");
                assertEqualsCount(1, api.requests("/mod/auth/me").size(), "account read count");
                require(api.requests("/mod/auth/me").get(0).headers().getOrDefault("authorization", "").startsWith("Bearer lsa_"), "account request was not bearer-authenticated");
            });
            evidence.check("FLOW-04", "Return from linked account shows nickname in Librium menu", () -> {
                clickLabel(context, "Готово");
                context.waitForScreen(LibriumScreen.class);
                context.waitFor(client -> findButton(client.gui.screen(), "TestRunner", client) != null, 100);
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
                    require(!api.containsCredential(attempt.path()) && !api.containsCredential(String.valueOf(attempt.query())), "credential leaked into realtime URL");
                    String authorization = attempt.headers().getOrDefault("authorization", "");
                    require(authorization.startsWith("Bearer ") && api.isCurrentAccessToken(authorization.substring(7)), "realtime handshake must carry the current bearer header");
                }
                long attemptCount = api.requests().stream().filter(request -> request.path().equals("/speedruns/realtime")).count();
                context.waitTicks(30);
                long attemptsAfterWait = api.requests().stream().filter(request -> request.path().equals("/speedruns/realtime")).count();
                require(attemptsAfterWait == attemptCount, "manual HTTP fallback must not auto-reconnect after 404");
                require(realtime.state() == RealtimeState.MANUAL_SYNC, "realtime state changed out of manual fallback");
            });

            // Regression: the assignment card must render the target's item model before any world
            // is entered. Each check asserts a positive colour signature of the actual rendered icon
            // (light near-neutral pixels for the slab, saturated teal for the diamond, red for the
            // barrier fallback), so an empty region or a wrong non-red icon cannot pass.
            evidence.check("TARGET-ICON-DIORITE-SLAB", "Assignment card renders minecraft:diorite_slab model before world entry", () -> {
                api.issueModRun(new LocalLibriumBackend.Scenario("127.0.0.1:25575", "minecraft:diorite_slab", "Плита из диорита", "Test Survival", ClientRuntime.minecraftVersion()));
                clickLabel(context, "Ваше задание");
                context.waitForScreen(RunScreen.class);
                context.waitFor(client -> "minecraft:diorite_slab".equals(service.targetId()) && !service.busy, 400);
                context.waitTicks(5);
                IconPixels pixels = captureIconPixels(context, "challenge-card-diorite-slab");
                require(pixels.lightNeutral() >= ICON_PIXEL_THRESHOLD, "minecraft:diorite_slab rendered no light near-neutral pixels (barrier/empty/wrong icon): " + pixels);
            });
            evidence.check("TARGET-ICON-UNKNOWN", "Assignment card keeps the barrier fallback for an unknown item id", () -> {
                api.issueModRun(new LocalLibriumBackend.Scenario("127.0.0.1:25575", "minecraft:definitely_not_a_real_item", "", "Test Survival", ClientRuntime.minecraftVersion()));
                clickLabel(context, "Обновить задание");
                context.waitFor(client -> "minecraft:definitely_not_a_real_item".equals(service.targetId()) && !service.busy, 400);
                context.waitTicks(5);
                IconPixels pixels = captureIconPixels(context, "challenge-card-unknown");
                require(pixels.red() >= ICON_PIXEL_THRESHOLD, "unknown id rendered no red barrier pixels: " + pixels);
            });
            evidence.check("TARGET-ICON-DIAMOND", "Assignment card renders minecraft:diamond model (control)", () -> {
                api.issueModRun(LocalLibriumBackend.Scenario.diamond(ClientRuntime.minecraftVersion()));
                clickLabel(context, "Обновить задание");
                context.waitFor(client -> "minecraft:diamond".equals(service.targetId()) && !service.busy, 400);
                context.waitTicks(5);
                IconPixels pixels = captureIconPixels(context, "challenge-card-diamond");
                require(pixels.teal() >= ICON_PIXEL_THRESHOLD, "minecraft:diamond rendered no saturated teal pixels: " + pixels);
            });
            evidence.check("TARGET-ICON-RETURN", "Return to the Librium menu so the Standard flow can reopen the card", () -> {
                context.getInput().pressKey(InputConstants.KEY_ESCAPE);
                context.waitForScreen(LibriumScreen.class);
                context.waitTicks(1);
            });

            final var issued = backend.issueModRun();
            evidence.check("FLOW-05", "Load assignment card with backend server and target", () -> {
                clickLabel(context, "Ваше задание");
                context.waitForScreen(RunScreen.class);
                context.waitFor(client -> issued.id.equals(service.runId()) && !service.busy, 400);
                require(service.address().equals(issued.address), "server address differs from assignment");
                require(service.targetId().equals(issued.targetId) && service.targetName().equals(issued.targetName), "target differs from assignment");
                List<String> buttonLabels = context.computeOnClient(client -> labels(client.gui.screen()));
                require(buttonLabels.contains("Начать и подключиться"), "start/connect action missing: " + buttonLabels);
                require(buttonLabels.contains("Получить задание"), "get assignment action missing: " + buttonLabels);
                context.waitTicks(5);
                context.takeScreenshot("05-challenge-card");
            });

            evidence.check("FLOW-06", "Temporary dedicated Minecraft server starts locally", () -> {
                Screen productScreen = context.computeOnClient(client -> client.gui.screen());
                Properties properties = new Properties();
                properties.setProperty("server-ip", "127.0.0.1");
                properties.setProperty("server-port", "25575");
                properties.setProperty("online-mode", "false");
                properties.setProperty("level-name", "world");
                properties.setProperty("motd", "Librium GameTest temporary server");
                serverRef.set(context.worldBuilder().createServer(properties));
                require(serverRef.get() != null, "dedicated server context missing");
                require(MixinProbe.serverLoadObserved(), "server mixin marker was not written");
                // The Fabric builder briefly navigates to CreateWorldScreen; put the already-open
                // product assignment screen back before exercising its real connect button.
                context.runOnClient(client -> client.gui.setScreen(productScreen));
                context.waitForScreen(RunScreen.class);
                context.waitTicks(2);
            });

            final TestDedicatedServerContext runningServer = serverRef.get();
            evidence.check("FLOW-07", "Client joins assigned server and emits one start event", () -> {
                clickLabel(context, "Начать и подключиться");
                context.waitFor(client -> client.player != null && client.level != null, 1_200);
                context.waitFor(client -> service.running() && service.runStatus().equals("running"), 600);
                context.waitTicks(10);
                require("running".equals(api.currentRun().status), "backend did not enter running state");
                assertEqualsCount(1, eventCalls(api, issued.id, "start").size(), "start event count");
                List<String> eventTypes = api.requests("/mod/runs/" + issued.id + "/events").stream().filter(r -> r.status() == 200)
                        .map(r -> com.google.gson.JsonParser.parseString(r.body()).getAsJsonObject().get("type").getAsString()).toList();
                require(!eventTypes.isEmpty() && eventTypes.get(0).equals("start"), "first accepted event must be start: " + eventTypes);
                require(eventTypes.stream().allMatch(type -> type.equals("start") || type.equals("heartbeat")), "unexpected transition before gameplay: " + eventTypes);
                require(eventTypes.size() <= 2, "expected start and at most one immediate heartbeat: " + eventTypes);
                context.takeScreenshot("06-challenge-hud");
                VisualMatrix.recordBaseline(context, "06-challenge-hud");
            });
            evidence.check("FLOW-08", "HUD timer advances only after confirmation", () -> {
                long first = service.elapsedNowMilliseconds();
                context.waitFor(client -> service.elapsedNowMilliseconds() >= first + 100, 100);
                long second = service.elapsedNowMilliseconds();
                require(second > first, "timer did not advance: " + first + " -> " + second);
                require(service.running(), "run stopped while merely waiting");
            });
            evidence.check("FLOW-09", "Receiving unrelated item keeps run active", () -> {
                runningServer.runCommand("give @a minecraft:dirt 1");
                context.waitFor(client -> itemCount(client, "minecraft:dirt") > 0, 200);
                context.waitTicks(10);
                require(service.running() && "running".equals(api.currentRun().status), "unrelated item finished or paused the run");
                assertEqualsCount(0, eventCalls(api, issued.id, "finish").size(), "finish requests after unrelated item");
            });
            evidence.check("FLOW-PAUSE-RESUME", "Confirmed pause freezes timer and resume continues it in the real client", () -> {
                context.runOnClient(client -> service.event("disconnect"));
                context.waitFor(client -> api.currentRun().pausedAtMillis >= 0 && !service.running() && service.runSnapshot().serverPaused(), 400);
                long frozen = service.elapsedNowMilliseconds();
                context.waitTicks(10);
                require(!service.running(), "paused run still locally active");
                require(service.elapsedNowMilliseconds() == frozen, "timer moved while paused: " + frozen + " -> " + service.elapsedNowMilliseconds());
                context.runOnClient(client -> service.event("start"));
                context.waitFor(client -> service.running() && api.currentRun().pausedAtMillis < 0, 400);
                long resumedAt = service.elapsedNowMilliseconds();
                context.waitFor(client -> service.elapsedNowMilliseconds() > resumedAt, 100);
                require("running".equals(api.currentRun().status), "backend did not resume run");
            });
            // Real-world E2E group 3V (E2E-07..15) before the final flow finish on the same dedicated server and loopback API.
            RealWorldE2E.runBeforeFinalFlow(context, evidence, api, runningServer, service);
            final java.util.concurrent.atomic.AtomicReference<String> finalFlowRunId = new java.util.concurrent.atomic.AtomicReference<>(issued.id);
            evidence.check("FLOW-10", "Receiving target through game state emits one finish and completes", () -> {
                LocalLibriumBackend.Run finalRun = RealWorldE2E.prepareFinalFlowRun(context, api, runningServer, service);
                finalFlowRunId.set(finalRun.id);
                runningServer.runCommand("give @a minecraft:diamond 1");
                context.waitFor(client -> itemCount(client, "minecraft:diamond") > 0, 200);
                context.waitFor(client -> "finished".equals(api.currentRun().status) && !service.running(), 600);
                context.waitTicks(2);
                context.takeScreenshot("07-challenge-completed");
                assertEqualsCount(1, eventCalls(api, finalFlowRunId.get(), "finish").size(), "finish event count");
                require(!service.running(), "client still considers completed run active");
                require(service.runId().isEmpty(), "completed assignment should be cleared after terminal finish");
            });
            evidence.check("FLOW-11", "Completion notification is shown without duplicate finish", () -> {
                String title = context.computeOnClient(SpeedrunsClientGameTest::hudTitle);
                require(title.contains("Предмет получен") || title.contains("Получено"), "completion title missing: " + title);
                long revision = api.currentRun().revision;
                context.waitTicks(30);
                Thread.sleep(150);
                context.waitTicks(10);
                assertEqualsCount(1, eventCalls(api, finalFlowRunId.get(), "finish").size(), "finish events after waiting");
                assertEqualsCount(revision, api.currentRun().revision, "run revision after notification");
                require(!service.running(), "completed run still marked running");
                context.takeScreenshot("08-challenge-completed-stable");
            });
            TestDedicatedServerContext activeServer = serverRef.getAndSet(null);
            if (activeServer != null) {
                activeServer.close();
                context.waitFor(client -> client.player == null && client.level == null, 400);
                context.waitTicks(3);
                context.setScreen(TitleScreen::new);
                context.waitForScreen(TitleScreen.class);
                context.waitFor(client -> client.gui.overlay() == null, 100);
            }

            // UI E2E group 3B (E2E-01..06, 17) on the same real client session and loopback fixture.
            evidence.check("E2E-03", "Linked account with empty REST assignment shows empty card and menu state", () -> {
                require(service.hasStoredSession() && service.nickname.equals("TestRunner"), "E2E-03 requires a linked test account");
                require(service.runId().isEmpty(), "E2E-03 expects no local assignment before the check");
                int currentBefore = api.requests("/mod/runs/current").size();
                ButtonInfo entry = context.computeOnClient(client -> findButton(client.gui.screen(), "Librium Speedruns", client));
                require(entry != null && entry.active, "title entry unavailable");
                click(context, entry);
                context.waitForScreen(LibriumScreen.class);
                clickLabel(context, "Ваше задание");
                context.waitForScreen(RunScreen.class);
                context.waitFor(client -> !service.busy && service.message.contains("Нет задания"), 400);
                context.waitTicks(2);
                require(service.runId().isEmpty() && !service.running(), "empty assignment must leave no local run");
                List<LocalLibriumBackend.RecordedRequest> currentRequests = api.requests("/mod/runs/current");
                require(currentRequests.size() == currentBefore + 1, "expected one REST assignment query");
                require(currentRequests.get(currentRequests.size() - 1).status() == 404, "empty assignment must come from REST 404 NO_ACTIVE_RUN");
                ButtonInfo connect = context.computeOnClient(client -> findButton(client.gui.screen(), "Начать и подключиться", client));
                ButtonInfo reset = context.computeOnClient(client -> findButton(client.gui.screen(), "Сбросить", client));
                ButtonInfo refresh = context.computeOnClient(client -> findButton(client.gui.screen(), "Обновить задание", client));
                require(connect != null && !connect.active, "start/connect must be disabled without an assignment");
                require(reset != null && !reset.active, "reset must be disabled without an assignment");
                require(refresh != null && refresh.active, "refresh must remain available");
                List<String> cardLabels = context.computeOnClient(client -> labels(client.gui.screen()));
                require(cardLabels.contains("Получить задание"), "get assignment action is missing: " + cardLabels);
                context.takeScreenshot("e2e-03-empty-assignment-card");
                context.getInput().pressKey(InputConstants.KEY_ESCAPE);
                context.waitForScreen(LibriumScreen.class);
                context.waitFor(client -> findButton(client.gui.screen(), "TestRunner", client) != null, 100);
                context.waitTicks(2);
                require(service.message.contains("Нет задания"), "menu should preserve the empty assignment notice");
                context.takeScreenshot("e2e-03-empty-assignment-menu");
            });

            evidence.check("E2E-04", "Connection to closed loopback port reports failure and allows retry without start", () -> {
                String address = "127.0.0.1:" + closedLoopbackPort();
                LocalLibriumBackend.Run closedRun = api.issueModRun(new LocalLibriumBackend.Scenario(address, "minecraft:diamond", "Алмаз", "Closed port server", ClientRuntime.minecraftVersion()));
                clickLabel(context, "Ваше задание");
                context.waitForScreen(RunScreen.class);
                context.waitFor(client -> closedRun.id.equals(service.runId()) && !service.busy, 400);
                clickLabel(context, "Начать и подключиться");
                context.waitFor(client -> client.gui.screen() instanceof DisconnectedScreen, 400);
                context.waitFor(client -> !service.connecting && service.message.contains("повторить"), 100);
                require(service.message.contains("Подключение не завершилось"), "failed connection message missing: " + service.message);
                require(context.computeOnClient(client -> client.player == null && client.level == null), "closed port must not join a world");
                require(!service.running() && service.runStatus().equals("issued"), "failed connection must not start the run");
                require(api.requests("/mod/runs/" + closedRun.id + "/events").isEmpty(), "closed port must not send start or any event");
                context.takeScreenshot("e2e-04-server-unavailable");
                clickLocalizedButton(context, "gui.toMenu");
                context.waitForScreen(RunScreen.class);
                context.waitTicks(2);
                require(service.message.contains("повторить"), "retry notice missing after returning to the card: " + service.message);
                ButtonInfo retry = context.computeOnClient(client -> findButton(client.gui.screen(), "Начать и подключиться", client));
                require(retry != null && retry.visible && retry.active, "connect/retry action must be available after failure");
                context.takeScreenshot("e2e-04-retry-ready");
                clickLabel(context, "Начать и подключиться");
                context.waitFor(client -> client.gui.screen() instanceof DisconnectedScreen, 400);
                context.waitFor(client -> !service.connecting && service.message.contains("повторить"), 100);
                require(api.requests("/mod/runs/" + closedRun.id + "/events").isEmpty(), "retry to closed port must not send start");
                clickLocalizedButton(context, "gui.toMenu");
                context.waitForScreen(RunScreen.class);
                api.cancelCurrentRun();
                clickLabel(context, "Обновить задание");
                context.waitFor(client -> !service.busy && service.runId().isEmpty() && service.message.contains("Нет задания"), 400);
                context.getInput().pressKey(InputConstants.KEY_ESCAPE);
                context.waitForScreen(LibriumScreen.class);
            });

            evidence.check("E2E-05", "Cancel click in ConnectScreen before joining sends no start", () -> {
                try (HangingLoopbackListener listener = new HangingLoopbackListener()) {
                    LocalLibriumBackend.Run pendingRun = api.issueModRun(new LocalLibriumBackend.Scenario("127.0.0.1:" + listener.port(), "minecraft:diamond", "Алмаз", "Hanging loopback", ClientRuntime.minecraftVersion()));
                    clickLabel(context, "Ваше задание");
                    context.waitForScreen(RunScreen.class);
                    context.waitFor(client -> pendingRun.id.equals(service.runId()) && !service.busy, 400);
                    clickLabel(context, "Начать и подключиться");
                    context.waitForScreen(ConnectScreen.class);
                    context.waitFor(client -> listener.accepted(), 300);
                    require(context.computeOnClient(client -> client.player == null && client.level == null), "listener must keep the client out of the world");
                    context.takeScreenshot("e2e-05-connecting");
                    clickLocalizedButton(context, "gui.cancel");
                    context.waitForScreen(RunScreen.class);
                    context.waitFor(client -> !service.connecting && service.message.contains("повторить"), 200);
                    require(!service.running() && service.runStatus().equals("issued"), "cancelled connection must not start the run");
                    require(api.requests("/mod/runs/" + pendingRun.id + "/events").isEmpty(), "Cancel before joining must not send start");
                    context.takeScreenshot("e2e-05-connect-cancelled");
                    api.cancelCurrentRun();
                    clickLabel(context, "Обновить задание");
                    context.waitFor(client -> !service.busy && service.runId().isEmpty() && service.message.contains("Нет задания"), 400);
                    context.getInput().pressKey(InputConstants.KEY_ESCAPE);
                    context.waitForScreen(LibriumScreen.class);
                }
            });

            evidence.check("E2E-06", "Rejected start keeps timer frozen and reports HUD error, then standard retry starts", () -> {
                final int e2eServerPort = 25576;
                LocalLibriumBackend.Run retryRun = api.issueModRun(new LocalLibriumBackend.Scenario("127.0.0.1:" + e2eServerPort, "minecraft:emerald", "Изумруд", "Test Survival E2E-06", ClientRuntime.minecraftVersion()));
                clickLabel(context, "Ваше задание");
                context.waitForScreen(RunScreen.class);
                context.waitFor(client -> retryRun.id.equals(service.runId()) && !service.busy, 400);
                availableButton(context, "Начать и подключиться");
                Screen productScreen = context.computeOnClient(client -> client.gui.screen());
                Properties properties = new Properties();
                properties.setProperty("server-ip", "127.0.0.1");
                properties.setProperty("server-port", Integer.toString(e2eServerPort));
                properties.setProperty("online-mode", "false");
                properties.setProperty("level-name", "world-e2e06");
                properties.setProperty("motd", "Librium GameTest E2E-06 temporary server");
                serverRef.set(context.worldBuilder().createServer(properties));
                require(serverRef.get() != null, "dedicated server context missing");
                context.runOnClient(client -> client.gui.setScreen(productScreen));
                context.waitForScreen(RunScreen.class);
                context.waitTicks(2);
                api.failNext("/events", 409, "INVALID_RUN_TRANSITION");
                int eventRequestsBefore = api.requests("/mod/runs/" + retryRun.id + "/events").size();
                clickLabel(context, "Начать и подключиться");
                context.waitFor(client -> client.player != null && client.level != null, 1_200);
                context.waitFor(client -> service.startFailed && !service.busy && !service.startPending(), 600);
                context.waitTicks(5);
                require(!service.running() && service.runStatus().equals("issued"), "rejected start must leave the run issued and inactive");
                require("issued".equals(api.currentRun().status), "backend run changed after rejected start: " + api.currentRun().status);
                long frozenElapsed = service.elapsedNowMilliseconds();
                context.waitTicks(10);
                require(service.elapsedNowMilliseconds() == frozenElapsed && frozenElapsed == 0, "timer moved after rejected start: " + frozenElapsed + " -> " + service.elapsedNowMilliseconds());
                require(service.startFailed, "HUD start-failure state is not set");
                require(service.message.contains("409") && service.message.contains("Ошибка"), "HUD error message missing server rejection: " + service.message);
                String hudErrorDetail = service.message.replace("Сервер ответил: ", "");
                require(context.computeOnClient(client -> client.font.width(hudErrorDetail) <= 155),
                        "HUD error detail is clipped inside the existing 155px HUD slot: " + hudErrorDetail);
                List<LocalLibriumBackend.RecordedRequest> eventRequests = api.requests("/mod/runs/" + retryRun.id + "/events");
                require(eventRequests.size() == eventRequestsBefore + 1, "expected one rejected event request");
                LocalLibriumBackend.RecordedRequest rejected = eventRequests.get(eventRequests.size() - 1);
                require(rejected.status() == 409 && rejected.method().equals("POST"), "expected rejected POST start status 409 but was " + rejected.status());
                require(JsonParser.parseString(rejected.body()).getAsJsonObject().get("type").getAsString().equals("start"), "rejected request was not start");
                context.takeScreenshot("e2e-06-start-rejected");
                VisualMatrix.recordBaseline(context, "e2e-06-start-rejected");

                context.runOnClient(client -> client.disconnectFromWorld(Component.literal("Librium GameTest E2E-06 retry")));
                context.waitFor(client -> client.player == null && client.level == null && client.gui.screen() instanceof JoinMultiplayerScreen, 400);
                context.waitFor(client -> !service.busy, 200);
                clickLabel(context, "Librium Speedruns");
                context.waitForScreen(RunScreen.class);
                context.waitFor(client -> !service.busy, 400);
                require(!service.startFailed, "start failure flag should clear after leaving the failed world");
                availableButton(context, "Начать и подключиться");
                context.takeScreenshot("e2e-06-retry-ready");
                clickLabel(context, "Начать и подключиться");
                context.waitFor(client -> client.player != null && client.level != null, 1_200);
                context.waitFor(client -> service.running() && service.runStatus().equals("running") && !service.startFailed && !service.busy, 600);
                require("running".equals(api.currentRun().status), "backend did not accept retry start");
                assertEqualsCount(1, eventCalls(api, retryRun.id, "start").size(), "accepted start events after retry");
                long retryFirst = service.elapsedNowMilliseconds();
                context.waitFor(client -> service.elapsedNowMilliseconds() >= retryFirst + 100, 100);
                require(service.elapsedNowMilliseconds() > retryFirst, "timer did not advance after accepted retry start");
                context.takeScreenshot("e2e-06-retry-started");

                TestDedicatedServerContext retryServer = serverRef.getAndSet(null);
                if (retryServer != null) {
                    retryServer.close();
                    context.waitFor(client -> client.player == null && client.level == null, 400);
                    context.waitTicks(3);
                    context.setScreen(TitleScreen::new);
                    context.waitForScreen(TitleScreen.class);
                    context.waitFor(client -> client.gui.overlay() == null, 100);
                }
                context.waitFor(client -> !service.busy && api.currentRun() != null && api.currentRun().pausedAtMillis >= 0 && !service.running(), 600);
                api.cancelCurrentRun();
                context.runOnClient(client -> service.fetch());
                context.waitFor(client -> !service.busy && service.runId().isEmpty(), 400);
            });

            evidence.check("E2E-17", "Unlink account button calls logout and clears local configuration and UI", () -> {
                require(service.hasStoredSession() && service.nickname.equals("TestRunner"), "E2E-17 requires a linked test account");
                require(storedTokenPresent(), "linked test session must be persisted before logout");
                int logoutBefore = api.requests("/mod/auth/logout").size();
                ButtonInfo entry = context.computeOnClient(client -> findButton(client.gui.screen(), "Librium Speedruns", client));
                require(entry != null && entry.active, "title entry unavailable");
                click(context, entry);
                context.waitForScreen(LibriumScreen.class);
                context.waitFor(client -> findButton(client.gui.screen(), "TestRunner", client) != null, 100);
                clickLabel(context, "TestRunner");
                context.waitForScreen(AccountScreen.class);
                List<String> accountLabels = context.computeOnClient(client -> labels(client.gui.screen()));
                require(accountLabels.contains("Отвязать аккаунт"), "unlink action is missing: " + accountLabels);
                context.takeScreenshot("e2e-17-account-before-logout");
                clickLabel(context, "Отвязать аккаунт");
                context.waitForScreen(LibriumScreen.class);
                context.waitFor(client -> !service.busy && !service.hasStoredSession() && service.nickname.isEmpty(), 400);
                context.waitFor(client -> findButton(client.gui.screen(), "Привязать аккаунт", client) != null, 100);
                context.waitTicks(2);
                List<LocalLibriumBackend.RecordedRequest> logouts = api.requests("/mod/auth/logout");
                require(logouts.size() == logoutBefore + 1, "expected one logout API call");
                LocalLibriumBackend.RecordedRequest logoutCall = logouts.get(logouts.size() - 1);
                require(logoutCall.method().equals("POST") && logoutCall.status() == 200, "logout call failed: " + logoutCall.status());
                require(logoutCall.headers().getOrDefault("authorization", "").startsWith("Bearer lsa_"), "logout call must be bearer-authenticated");
                require(!storedTokenPresent(), "logout must clear refresh token and tokenApi from the local config");
                require(service.runId().isEmpty() && !service.running(), "logout must clear local run state");
                require(service.message.contains("вышли"), "logout notice missing: " + service.message);
                List<String> menuLabels = context.computeOnClient(client -> labels(client.gui.screen()));
                require(menuLabels.contains("Привязать аккаунт") && !menuLabels.contains("TestRunner"), "link action did not replace nickname after logout: " + menuLabels);
                ButtonInfo link = context.computeOnClient(client -> findButton(client.gui.screen(), "Привязать аккаунт", client));
                require(link != null && link.active, "link account action must be active after logout");
                context.takeScreenshot("e2e-17-account-unlinked");
                context.getInput().pressKey(InputConstants.KEY_ESCAPE);
                context.waitForScreen(TitleScreen.class);
                context.waitTicks(2);
                if (!full) captureNoModMenuTitleEvidence(context);
            });

            if (full) {
                // Full's WebSocket suite below needs an authenticated client; restore it through the real UI.
                pairViaUi(context, api, service);
                context.waitFor(client -> LibriumRealtime.INSTANCE.state() == RealtimeState.MANUAL_SYNC, 400);
                context.getInput().pressKey(InputConstants.KEY_ESCAPE);
                context.waitForScreen(TitleScreen.class);
                context.waitTicks(2);
                runRealtimeSuite(context, evidence, api, port);
                api.relocateToPort(port);
                prepareRestartSession(context, evidence, api, service, port);
                VisualMatrix.run(context, evidence, api, service);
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

    /** Minimum signature-pixel count for a positive icon match; kept low for stability. */
    private static final int ICON_PIXEL_THRESHOLD = 40;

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
                // Mirrors RunScreen.init/extractRenderState: the target is drawn as a 16x16 item at
                // (width/2 - 8, top + 92), i.e. centred at (width/2, top + 100) in GUI units.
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

    static List<LocalLibriumBackend.RecordedRequest> eventCalls(LocalLibriumBackend api, String runId, String type) {
        return api.requests("/mod/runs/" + runId + "/events").stream().filter(r -> r.status() == 200).filter(r -> com.google.gson.JsonParser.parseString(r.body()).getAsJsonObject().get("type").getAsString().equals(type)).toList();
    }
    static void assertEqualsCount(long expected, long actual, String label) { require(expected == actual, label + ": expected " + expected + " but was " + actual); }
    static int itemCount(Minecraft client, String id) {
        int count = 0;
        for (var stack : client.player.getInventory().getNonEquipmentItems()) {
            if (!stack.isEmpty() && net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(id)) count += stack.getCount();
        }
        return count;
    }
    static String hudTitle(Minecraft client) {
        try {
            var field = net.minecraft.client.gui.Hud.class.getDeclaredField("title");
            field.setAccessible(true);
            Object value = field.get(client.gui.hud);
            return value instanceof net.minecraft.network.chat.Component component ? component.getString() : "";
        } catch (ReflectiveOperationException error) { throw new RuntimeException(error); }
    }
    static ButtonInfo availableButton(ClientGameTestContext context, String label) {
        context.waitFor(client -> { ButtonInfo button = findButton(client.gui.screen(), label, client); return button != null && button.active; }, 400);
        return context.computeOnClient(client -> findButton(client.gui.screen(), label, client));
    }
    static void clickLabel(ClientGameTestContext context, String label) { click(context, availableButton(context, label)); }

    static void clickLocalizedButton(ClientGameTestContext context, String translationKey) {
        context.waitFor(client -> {
            if (client.gui.screen() == null) return false;
            ButtonInfo button = findButton(client.gui.screen(), Component.translatable(translationKey).getString(), client);
            return button != null && button.visible && button.active;
        }, 200);
        ButtonInfo button = context.computeOnClient(client -> findButton(client.gui.screen(), Component.translatable(translationKey).getString(), client));
        require(button != null, "localized button not found: " + translationKey);
        click(context, button);
    }

    private static int closedLoopbackPort() {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            return socket.getLocalPort();
        } catch (IOException failure) {
            throw new RuntimeException(failure);
        }
    }

    static void pairViaUi(ClientGameTestContext context, LocalLibriumBackend api, LibriumService service) {
        ButtonInfo entry = context.computeOnClient(client -> findButton(client.gui.screen(), "Librium Speedruns", client));
        require(entry != null && entry.active, "title entry unavailable for realtime session setup");
        click(context, entry);
        context.waitForScreen(LibriumScreen.class);
        int devicesBefore = api.requests("/mod/auth/device").size();
        clickLabel(context, "Привязать аккаунт");
        context.waitForScreen(LinkAccountScreen.class);
        context.waitFor(client -> api.requests("/mod/auth/device").size() == devicesBefore + 1 && !service.code().isEmpty(), 400);
        api.approve(api.latestUserCode(), true);
        clickLabel(context, "Проверить подтверждение");
        context.waitFor(client -> service.nickname.equals("TestRunner") && !service.busy, 400);
        context.waitFor(client -> findButton(client.gui.screen(), "Готово", client) != null, 100);
        clickLabel(context, "Готово");
        context.waitForScreen(LibriumScreen.class);
        context.waitFor(client -> findButton(client.gui.screen(), "TestRunner", client) != null, 100);
    }

    private static void prepareRestartSession(ClientGameTestContext context, GameEvidence evidence,
                                              LocalLibriumBackend api, LibriumService service, int port) {
        evidence.check("E2E-16-PREP", "Real UI pairing saves a refresh-only loopback config for the second client process", () -> {
            int devicesBefore = api.requests("/mod/auth/device").size();
            int tokensBefore = api.requests("/mod/auth/token").size();
            int meBefore = api.requests("/mod/auth/me").size();
            pairViaUi(context, api, service);
            require(service.hasStoredSession() && service.nickname.equals("TestRunner"),
                    "E2E-16-PREP requires the real UI pairing to establish TestRunner");
            Path config = FabricLoader.getInstance().getConfigDir().resolve("librium-speedruns.json");
            require(Files.exists(config), "linked account did not persist the isolated test config");
            JsonObject root = JsonParser.parseString(Files.readString(config, StandardCharsets.UTF_8)).getAsJsonObject();
            Set<String> keys = root.keySet();
            boolean hasRefresh = root.has("refreshToken") && root.get("refreshToken").isJsonPrimitive()
                    && !root.get("refreshToken").getAsString().isEmpty();
            String expectedSite = "http://127.0.0.1:" + port;
            String expectedApi = expectedSite + "/speedruns";
            boolean loopback = root.has("site") && root.get("site").isJsonPrimitive()
                    && expectedSite.equals(root.get("site").getAsString())
                    && root.has("api") && root.get("api").isJsonPrimitive()
                    && expectedApi.equals(root.get("api").getAsString());
            boolean tokenApiBound = root.has("tokenApi") && root.get("tokenApi").isJsonPrimitive()
                    && expectedApi.equals(root.get("tokenApi").getAsString());
            require(keys.equals(Set.of("site", "api", "refreshToken", "tokenApi")),
                    "saved config must contain only refresh-only fields, keys=" + keys);
            require(hasRefresh, "saved config has no fixture refresh token for the restart");
            require(loopback, "saved config is not bound to the isolated loopback API");
            require(tokenApiBound, "saved refresh token is not bound to the loopback API");
            int deviceDelta = api.requests("/mod/auth/device").size() - devicesBefore;
            int tokenDelta = api.requests("/mod/auth/token").size() - tokensBefore;
            int meDelta = api.requests("/mod/auth/me").size() - meBefore;
            require(deviceDelta == 1 && tokenDelta == 1 && meDelta == 1,
                    "unexpected pairing request counts: device=" + deviceDelta + " token=" + tokenDelta + " me=" + meDelta);

            context.getInput().pressKey(InputConstants.KEY_ESCAPE);
            context.waitForScreen(TitleScreen.class);
            context.waitTicks(2);

            JsonObject observation = new JsonObject();
            observation.addProperty("suite", "full");
            observation.addProperty("gameDir", FabricLoader.getInstance().getGameDir().getFileName().toString());
            observation.addProperty("pid", ProcessHandle.current().pid());
            observation.addProperty("generatedAt", Instant.now().toString());
            observation.addProperty("uiPairingCompleted", true);
            observation.addProperty("refreshOnlySaved", true);
            observation.addProperty("accessTokenPersisted", false);
            observation.addProperty("loopbackApi", loopback);
            observation.addProperty("tokenApiBound", tokenApiBound);
            observation.addProperty("storedRefreshTokenPresent", hasRefresh);
            observation.addProperty("configKeyCount", keys.size());
            observation.addProperty("configKeyNames", String.join(",", keys.stream().sorted().toList()));
            observation.addProperty("deviceCodeRequests", deviceDelta);
            observation.addProperty("tokenRequests", tokenDelta);
            observation.addProperty("meRequests", meDelta);
            try {
                Path artifact = Path.of(System.getProperty("speedruns.test.artifactDir", "build/ci/client-metadata"))
                        .resolve("restart-prep-observations.json");
                Files.createDirectories(artifact.getParent());
                Files.writeString(artifact, new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(observation), StandardCharsets.UTF_8);
            } catch (IOException failure) {
                throw new RuntimeException("Failed to write restart prep observations", failure);
            }
        });
    }

    private static void captureNoModMenuTitleEvidence(ClientGameTestContext context) {
        require(!FabricLoader.getInstance().isModLoaded("modmenu"), "no-Mod-Menu profile unexpectedly loaded Mod Menu");
        context.waitForScreen(TitleScreen.class);
        context.waitFor(client -> client.gui.overlay() == null, 100);
        context.waitTicks(2);
        ButtonInfo entry = context.computeOnClient(client -> findButton(client.gui.screen(), "Librium Speedruns", client));
        require(entry != null && entry.visible && entry.active, "Librium Speedruns title entry unavailable for no-Mod-Menu PNG");
        context.takeScreenshot("e2e-19-title-without-modmenu");
    }

    /** Accepts one real loopback TCP connection and keeps it unanswered until the client cancels. */
    private static final class HangingLoopbackListener implements AutoCloseable {
        private final ServerSocket server;
        private final CountDownLatch accepted = new CountDownLatch(1);
        private final java.util.concurrent.atomic.AtomicReference<Socket> client = new java.util.concurrent.atomic.AtomicReference<>();
        private final Thread thread;

        HangingLoopbackListener() throws IOException {
            server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
            thread = new Thread(() -> {
                try (Socket socket = server.accept()) {
                    client.set(socket);
                    accepted.countDown();
                    while (socket.getInputStream().read() != -1) { /* deliberately no protocol response */ }
                } catch (IOException ignored) { }
            }, "speedruns-e2e-05-hanging-listener");
            thread.setDaemon(true);
            thread.start();
        }

        int port() { return server.getLocalPort(); }
        boolean accepted() { return accepted.getCount() == 0; }

        @Override public void close() {
            try { server.close(); } catch (IOException ignored) { }
            Socket socket = client.get();
            if (socket != null) { try { socket.close(); } catch (IOException ignored) { } }
            try { thread.join(1_000L); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        }
    }

    private static void runRealtimeSuite(ClientGameTestContext context, GameEvidence evidence, LocalLibriumBackend api, int port) {
        LocalRealtimeServer realtime = null;
        try {
            // Keep the stateful HTTP fixture and its test session, but move it behind a loopback
            // frontend on the configured API port so the real client can use /speedruns/realtime.
            api.relocateToRandomPort();
            realtime = new LocalRealtimeServer(port, api);
            final LocalRealtimeServer server = realtime;
            final LibriumService service = LibriumService.INSTANCE;
            final LibriumRealtime clientRealtime = LibriumRealtime.INSTANCE;
            final java.util.concurrent.atomic.AtomicReference<String> openRunRaw = new java.util.concurrent.atomic.AtomicReference<>();

            evidence.check("WS-02", "Authenticated WebSocket handshake has bearer header, no token in URL and sends client.hello", () -> {
                ButtonInfo entry = context.computeOnClient(client -> findButton(client.gui.screen(), "Librium Speedruns", client));
                require(entry != null && entry.active, "title entry unavailable");
                click(context, entry);
                context.waitForScreen(LibriumScreen.class);
                require(clientRealtime.state() == RealtimeState.MANUAL_SYNC, "expected manual HTTP fallback before WebSocket enablement");
                clickLabel(context, "Повторить");
                context.waitFor(client -> server.upgradeAttempts() == 1 && server.connectionCount() == 1 && server.helloCount() == 1, 300);
                LocalRealtimeServer.UpgradeAttempt attempt = server.lastUpgradeAttempt();
                require(attempt != null, "missing upgrade audit");
                require(attempt.path().equals(LocalRealtimeServer.WEBSOCKET_PATH), "unexpected realtime path: " + attempt.path());
                require(!attempt.queryPresent(), "realtime URL must not have a query string");
                require(attempt.authorizationHeaderPresent(), "Authorization header missing on WebSocket upgrade");
                require(attempt.authorized(), "WebSocket upgrade bearer token did not match current test session");
                require(!attempt.tokenInUrl(), "access token leaked into WebSocket URL");
                require(server.allUpgradeAttemptsAuthorized(), "unauthorized upgrade attempts observed");
                LocalRealtimeServer.Hello hello = server.helloList().get(0);
                JsonObject envelope = hello.envelope();
                require(envelope.keySet().equals(Set.of("v", "type", "data")), "client.hello envelope keys: " + envelope.keySet());
                require(envelope.get("v").getAsInt() == 1, "client.hello version must be 1");
                require("client.hello".equals(envelope.get("type").getAsString()), "expected client.hello");
                JsonObject data = hello.data();
                require(data.keySet().equals(Set.of("minecraftVersion", "modVersion", "deviceName")), "client.hello data keys: " + data.keySet());
                require(ClientRuntime.minecraftVersion().equals(data.get("minecraftVersion").getAsString()), "client.hello minecraftVersion: " + data.get("minecraftVersion"));
                require(ClientRuntime.expectedModVersion().equals(data.get("modVersion").getAsString()),
                        "client.hello modVersion: " + data.get("modVersion") + " != expected " + ClientRuntime.expectedModVersion());
                String deviceName = data.get("deviceName").getAsString();
                require(!deviceName.isBlank() && deviceName.length() <= 64, "client.hello deviceName invalid");
                require(!api.containsCredential(envelope.toString()), "credential leaked into client.hello");
                context.waitTicks(2);
                context.takeScreenshot("ws-02-handshake-hello");
            });

            evidence.check("WS-03", "connection.ready triggers REST sync and loads the current assignment", () -> {
                final LocalLibriumBackend.Run readyRun = api.issueModRun(new LocalLibriumBackend.Scenario("127.0.0.1:25575", "minecraft:emerald", "Изумруд", "Test Survival", ClientRuntime.minecraftVersion()));
                int getBefore = api.requests("/mod/runs/current").size();
                server.sendEvent("connection.ready", new JsonObject());
                context.waitFor(client -> clientRealtime.state() == RealtimeState.CONNECTED && readyRun.id.equals(service.runId()) && "minecraft:emerald".equals(service.targetId()), 300);
                assertEqualsCount(getBefore + 1, api.requests("/mod/runs/current").size(), "REST fetch count after connection.ready");
                assertEqualsCount(1, server.sentEventCount("connection.ready"), "connection.ready send count");
                require(service.hasStoredSession(), "realtime sync must not clear the stored session");
                context.waitTicks(3);
                context.takeScreenshot("ws-03-connected-ready");
            });

            evidence.check("WS-04", "run.changed refreshes assignment through REST", () -> {
                final LocalLibriumBackend.Run changedRun = api.issueModRun(new LocalLibriumBackend.Scenario("127.0.0.1:25575", "minecraft:diamond", "Алмаз", "Test Survival", ClientRuntime.minecraftVersion()));
                int getBefore = api.requests("/mod/runs/current").size();
                JsonObject data = new JsonObject();
                data.addProperty("runId", changedRun.id);
                data.addProperty("revision", changedRun.revision);
                data.addProperty("status", changedRun.status);
                server.sendEvent("run.changed", data);
                context.waitFor(client -> changedRun.id.equals(service.runId()) && "minecraft:diamond".equals(service.targetId()), 300);
                assertEqualsCount(getBefore + 1, api.requests("/mod/runs/current").size(), "REST fetch count after run.changed");
                require(clientRealtime.state() == RealtimeState.CONNECTED, "run.changed must keep realtime connected");
                context.waitTicks(2);
                context.takeScreenshot("ws-04-run-changed");
            });

            evidence.check("WS-05", "run.cancelled refreshes through REST and clears the cancelled assignment", () -> {
                api.cancelCurrentRun();
                int getBefore = api.requests("/mod/runs/current").size();
                server.sendEvent("run.cancelled", new JsonObject());
                context.waitFor(client -> service.runId().isEmpty(), 300);
                assertEqualsCount(getBefore + 1, api.requests("/mod/runs/current").size(), "REST fetch count after run.cancelled");
                require(clientRealtime.state() == RealtimeState.CONNECTED, "run.cancelled must keep realtime connected");
                context.waitTicks(2);
                context.takeScreenshot("ws-05-run-cancelled");
            });

            evidence.check("WS-06", "client.open_run refreshes REST, opens RunScreen and ACKs opened", () -> {
                final LocalLibriumBackend.Run openRun = api.issueModRun(new LocalLibriumBackend.Scenario("127.0.0.1:25575", "minecraft:emerald", "Изумруд", "Test Survival", ClientRuntime.minecraftVersion()));
                final String commandId = UUID.randomUUID().toString();
                JsonObject data = new JsonObject();
                data.addProperty("commandId", commandId);
                data.addProperty("runId", openRun.id);
                int getBefore = api.requests("/mod/runs/current").size();
                LocalRealtimeServer.SentEvent sent = server.sendEvent("client.open_run", data);
                openRunRaw.set(sent.raw());
                context.waitFor(client -> server.ackCount() >= 1 && client.gui.screen() instanceof RunScreen && openRun.id.equals(service.runId()), 300);
                assertEqualsCount(getBefore + 1, api.requests("/mod/runs/current").size(), "REST fetch count after client.open_run");
                List<LocalRealtimeServer.ClientAck> acks = server.ackList();
                assertEqualsCount(1, acks.size(), "client.command_ack count");
                LocalRealtimeServer.ClientAck ack = acks.get(0);
                JsonObject envelope = ack.envelope();
                require(envelope.keySet().equals(Set.of("v", "type", "data")), "client.command_ack envelope keys: " + envelope.keySet());
                require(envelope.get("v").getAsInt() == 1 && "client.command_ack".equals(envelope.get("type").getAsString()), "expected client.command_ack v1");
                JsonObject ackData = ack.data();
                require(ackData.keySet().equals(Set.of("commandId", "status")), "client.command_ack data keys: " + ackData.keySet());
                require(commandId.equals(ackData.get("commandId").getAsString()), "ACK commandId mismatch");
                require("opened".equals(ackData.get("status").getAsString()), "unexpected ACK status: " + ackData.get("status"));
                require(ack.connectionId() == server.currentConnectionId(), "ACK arrived on an unexpected connection");
                context.waitTicks(3);
                context.takeScreenshot("ws-06-open-run-ack");
            });

            evidence.check("WS-07", "Duplicate client.open_run eventId has no second effect or ACK after closing screen", () -> {
                context.getInput().pressKey(InputConstants.KEY_ESCAPE);
                context.waitForScreen(LibriumScreen.class);
                context.waitTicks(2);
                int ackBefore = server.ackList().size();
                int getBefore = api.requests("/mod/runs/current").size();
                String runIdBefore = service.runId();
                server.sendDuplicateRaw(openRunRaw.get());
                context.waitTicks(30);
                require(context.computeOnClient(client -> client.gui.screen() instanceof LibriumScreen), "duplicate client.open_run reopened/changed the screen");
                assertEqualsCount(ackBefore, server.ackList().size(), "ACK count after duplicate eventId");
                assertEqualsCount(getBefore, api.requests("/mod/runs/current").size(), "REST fetch count after duplicate eventId");
                require(runIdBefore.equals(service.runId()), "duplicate client.open_run changed assignment state");
                require(server.sentEventList().stream().filter(LocalRealtimeServer.SentEvent::duplicate).count() == 1, "duplicate raw event was not sent once");
                context.takeScreenshot("ws-07-duplicate-open-run-ignored");
            });

            evidence.check("WS-08", "Abrupt disconnect reconnects, sends client.hello again and syncs the current run via REST", () -> {
                final LocalLibriumBackend.Run reconnectedRun = api.issueModRun(new LocalLibriumBackend.Scenario("127.0.0.1:25575", "minecraft:diamond", "Алмаз", "Test Survival", ClientRuntime.minecraftVersion()));
                int getBefore = api.requests("/mod/runs/current").size();
                int connectionsBefore = server.connectionCount();
                int attemptsBefore = server.upgradeAttempts();
                int hellosBefore = server.helloCount();
                server.abortCurrent();
                context.waitFor(client -> server.connectionCount() == connectionsBefore + 1 && server.helloCount() == hellosBefore + 1, 400);
                assertEqualsCount(attemptsBefore + 1, server.upgradeAttempts(), "upgrade attempts after abrupt disconnect");
                require(server.currentConnectionActive(), "new connection is not active after reconnect");
                int getBeforeReady = api.requests("/mod/runs/current").size();
                require(getBefore == getBeforeReady, "unexpected REST fetch before reconnect connection.ready");
                server.sendEvent("connection.ready", new JsonObject());
                context.waitFor(client -> clientRealtime.state() == RealtimeState.CONNECTED && reconnectedRun.id.equals(service.runId()) && "minecraft:diamond".equals(service.targetId()), 300);
                assertEqualsCount(getBeforeReady + 1, api.requests("/mod/runs/current").size(), "REST fetch count after reconnect connection.ready");
                LocalRealtimeServer.UpgradeAttempt attempt = server.lastUpgradeAttempt();
                require(attempt != null && attempt.authorizationHeaderPresent() && attempt.authorized() && !attempt.tokenInUrl() && !attempt.queryPresent(), "reconnect handshake audit failed");
                List<LocalRealtimeServer.Hello> hellos = server.helloList();
                LocalRealtimeServer.Hello reconnectHello = hellos.get(hellos.size() - 1);
                require(reconnectHello.connectionId() == server.currentConnectionId(), "reconnect client.hello came from wrong connection");
                require("client.hello".equals(reconnectHello.envelope().get("type").getAsString()), "reconnect did not send client.hello");
                context.waitTicks(3);
                context.takeScreenshot("ws-08-reconnected-run");
            });

            evidence.check("WS-09", "connection.superseded pauses auto reconnect and retains the local session", () -> {
                int connectionsBefore = server.connectionCount();
                int attemptsBefore = server.upgradeAttempts();
                JsonObject data = new JsonObject();
                data.addProperty("reason", "new_connection");
                server.sendEvent("connection.superseded", data);
                context.waitFor(client -> clientRealtime.state() == RealtimeState.SESSION_SUPERSEDED, 150);
                context.waitFor(client -> {
                    ButtonInfo button = findButton(client.gui.screen(), "Подключить этот клиент", client);
                    return button != null && button.visible && button.active;
                }, 150);
                context.waitTicks(45);
                assertEqualsCount(connectionsBefore, server.connectionCount(), "connections during superseded pause");
                assertEqualsCount(attemptsBefore, server.upgradeAttempts(), "upgrade attempts during superseded pause");
                require(service.hasStoredSession(), "connection.superseded must retain the session");
                require(clientRealtime.state() == RealtimeState.SESSION_SUPERSEDED, "superseded state changed during pause");
                context.takeScreenshot("ws-09-superseded");
            });

            evidence.check("WS-10", "Explicit resume after connection.superseded reconnects and syncs via REST", () -> {
                int connectionsBefore = server.connectionCount();
                int attemptsBefore = server.upgradeAttempts();
                int hellosBefore = server.helloCount();
                int getBefore = api.requests("/mod/runs/current").size();
                clickLabel(context, "Подключить этот клиент");
                context.waitFor(client -> server.connectionCount() == connectionsBefore + 1 && server.helloCount() == hellosBefore + 1, 300);
                assertEqualsCount(attemptsBefore + 1, server.upgradeAttempts(), "upgrade attempts after explicit resume");
                server.sendEvent("connection.ready", new JsonObject());
                context.waitFor(client -> clientRealtime.state() == RealtimeState.CONNECTED && "minecraft:diamond".equals(service.targetId()), 300);
                assertEqualsCount(getBefore + 1, api.requests("/mod/runs/current").size(), "REST fetch count after explicit resume");
                context.waitTicks(2);
                context.takeScreenshot("ws-10-resumed-connected");
            });

            evidence.check("WS-11", "WebSocket close 4000 pauses auto reconnect and retains the local session", () -> {
                int connectionsBefore = server.connectionCount();
                int attemptsBefore = server.upgradeAttempts();
                server.closeCurrent(4000, "superseded");
                context.waitFor(client -> clientRealtime.state() == RealtimeState.SESSION_SUPERSEDED, 150);
                context.waitFor(client -> {
                    ButtonInfo button = findButton(client.gui.screen(), "Подключить этот клиент", client);
                    return button != null && button.visible && button.active;
                }, 150);
                context.waitTicks(45);
                assertEqualsCount(connectionsBefore, server.connectionCount(), "connections during close-4000 pause");
                assertEqualsCount(attemptsBefore, server.upgradeAttempts(), "upgrade attempts during close-4000 pause");
                require(service.hasStoredSession(), "close 4000 must retain the session");
                require(clientRealtime.state() == RealtimeState.SESSION_SUPERSEDED, "close-4000 state changed during pause");
                require(server.closeList().stream().anyMatch(close -> close.code() == 4000 && "superseded".equals(close.reason())), "server did not send close 4000");
                context.takeScreenshot("ws-11-superseded-4000");
            });

            evidence.check("WS-12", "Explicit resume after close 4000 reconnects and syncs via REST", () -> {
                int connectionsBefore = server.connectionCount();
                int attemptsBefore = server.upgradeAttempts();
                int hellosBefore = server.helloCount();
                int getBefore = api.requests("/mod/runs/current").size();
                clickLabel(context, "Подключить этот клиент");
                context.waitFor(client -> server.connectionCount() == connectionsBefore + 1 && server.helloCount() == hellosBefore + 1, 300);
                assertEqualsCount(attemptsBefore + 1, server.upgradeAttempts(), "upgrade attempts after close-4000 resume");
                server.sendEvent("connection.ready", new JsonObject());
                context.waitFor(client -> clientRealtime.state() == RealtimeState.CONNECTED && "minecraft:diamond".equals(service.targetId()), 300);
                assertEqualsCount(getBefore + 1, api.requests("/mod/runs/current").size(), "REST fetch count after close-4000 resume");
                context.waitTicks(2);
                context.takeScreenshot("ws-12-resumed-4000");
            });

            evidence.check("WS-13", "WebSocket close 4002 clears the session and does not reconnect without new binding", () -> {
                api.revokeCurrentSession();
                int connectionsBefore = server.connectionCount();
                int attemptsBefore = server.upgradeAttempts();
                server.closeCurrent(4002, "revoked");
                context.waitFor(client -> clientRealtime.state() == RealtimeState.DEVICE_REVOKED && !service.hasStoredSession() && service.nickname.isEmpty() && service.runId().isEmpty(), 150);
                context.waitFor(client -> findButton(client.gui.screen(), "Привязать аккаунт", client) != null, 150);
                context.waitTicks(45);
                assertEqualsCount(connectionsBefore, server.connectionCount(), "connections after revoke 4002");
                assertEqualsCount(attemptsBefore, server.upgradeAttempts(), "upgrade attempts after revoke 4002");
                require(clientRealtime.state() == RealtimeState.DEVICE_REVOKED, "revoke 4002 state changed during pause");
                require(!service.hasStoredSession() && service.nickname.isEmpty(), "revoke 4002 did not clear in-memory session");
                require(!storedTokenPresent(), "revoke 4002 left stored refresh token in test config");
                context.takeScreenshot("ws-13-revoked-4002");
            });

            evidence.check("WS-14", "New pairing after revoke restores session and one realtime connection", () -> {
                int devicesBefore = api.requests("/mod/auth/device").size();
                int tokensBefore = api.requests("/mod/auth/token").size();
                int connectionsBefore = server.connectionCount();
                int attemptsBefore = server.upgradeAttempts();
                int hellosBefore = server.helloCount();
                clickLabel(context, "Привязать аккаунт");
                context.waitForScreen(LinkAccountScreen.class);
                context.waitFor(client -> api.requests("/mod/auth/device").size() == devicesBefore + 1 && !service.code().isEmpty(), 400);
                api.approve(api.latestUserCode(), true);
                clickLabel(context, "Проверить подтверждение");
                context.waitFor(client -> service.nickname.equals("TestRunner") && !service.busy, 400);
                assertEqualsCount(tokensBefore + 1, api.requests("/mod/auth/token").size(), "token exchange after new binding");
                context.waitFor(client -> findButton(client.gui.screen(), "Готово", client) != null, 100);
                clickLabel(context, "Готово");
                context.waitForScreen(LibriumScreen.class);
                context.waitFor(client -> server.connectionCount() == connectionsBefore + 1 && server.helloCount() == hellosBefore + 1, 300);
                assertEqualsCount(attemptsBefore + 1, server.upgradeAttempts(), "upgrade attempts after new binding");
                LocalRealtimeServer.UpgradeAttempt attempt = server.lastUpgradeAttempt();
                require(attempt != null && attempt.authorizationHeaderPresent() && attempt.authorized() && !attempt.tokenInUrl() && !attempt.queryPresent(), "new binding handshake audit failed");
                int getBeforeReady = api.requests("/mod/runs/current").size();
                server.sendEvent("connection.ready", new JsonObject());
                context.waitFor(client -> clientRealtime.state() == RealtimeState.CONNECTED && "minecraft:diamond".equals(service.targetId()), 300);
                assertEqualsCount(getBeforeReady + 1, api.requests("/mod/runs/current").size(), "REST fetch count after new binding ready");
                context.waitTicks(3);
                context.takeScreenshot("ws-14-rebound-connected");
            });

            evidence.check("WS-15", "connection.revoked event clears session and stops reconnect without new binding", () -> {
                api.revokeCurrentSession();
                int connectionsBefore = server.connectionCount();
                int attemptsBefore = server.upgradeAttempts();
                JsonObject data = new JsonObject();
                data.addProperty("reason", "revoked");
                server.sendEvent("connection.revoked", data);
                context.waitFor(client -> clientRealtime.state() == RealtimeState.DEVICE_REVOKED && !service.hasStoredSession() && service.nickname.isEmpty() && service.runId().isEmpty(), 150);
                context.waitFor(client -> findButton(client.gui.screen(), "Привязать аккаунт", client) != null, 150);
                context.waitTicks(45);
                assertEqualsCount(connectionsBefore, server.connectionCount(), "connections after connection.revoked event");
                assertEqualsCount(attemptsBefore, server.upgradeAttempts(), "upgrade attempts after connection.revoked event");
                require(clientRealtime.state() == RealtimeState.DEVICE_REVOKED, "connection.revoked state changed during pause");
                require(!service.hasStoredSession() && service.nickname.isEmpty(), "connection.revoked did not clear in-memory session");
                require(!storedTokenPresent(), "connection.revoked left stored refresh token in test config");
                assertEqualsCount(1, server.sentEventCount("connection.revoked"), "connection.revoked send count");
                context.takeScreenshot("ws-15-revoked-event");
            });
            context.getInput().pressKey(InputConstants.KEY_ESCAPE);
            context.waitForScreen(TitleScreen.class);
            context.waitTicks(2);
        } finally {
            if (realtime != null) {
                writeRealtimeObservations(realtime, api);
                realtime.close();
            }
        }
    }

    private static boolean storedTokenPresent() {
        try {
            Path config = FabricLoader.getInstance().getConfigDir().resolve("librium-speedruns.json");
            if (!Files.exists(config)) return false;
            JsonObject root = JsonParser.parseString(Files.readString(config, StandardCharsets.UTF_8)).getAsJsonObject();
            String refresh = root.has("refreshToken") && root.get("refreshToken").isJsonPrimitive() ? root.get("refreshToken").getAsString() : "";
            String tokenApi = root.has("tokenApi") && root.get("tokenApi").isJsonPrimitive() ? root.get("tokenApi").getAsString() : "";
            return !refresh.isEmpty() || !tokenApi.isEmpty();
        } catch (Exception failure) {
            throw new RuntimeException("Cannot inspect isolated test config", failure);
        }
    }

    private static void writeRealtimeObservations(LocalRealtimeServer server, LocalLibriumBackend api) {
        try {
            JsonObject root = server.observationSummary();
            root.addProperty("suite", "full");
            root.addProperty("generatedAt", Instant.now().toString());
            root.addProperty("frontendPort", server.frontendPort());
            root.addProperty("fixturePort", api.port());
            List<LocalLibriumBackend.RecordedRequest> requests = api.requests();
            JsonObject backend = new JsonObject();
            backend.addProperty("totalRequests", requests.size());
            backend.addProperty("currentRunGets", requests.stream().filter(request -> request.path().endsWith("/mod/runs/current")).count());
            backend.addProperty("realtimeFallbackUpgrades", requests.stream().filter(request -> request.path().equals("/speedruns/realtime")).count());
            backend.addProperty("authDevicePosts", requests.stream().filter(request -> request.path().endsWith("/mod/auth/device")).count());
            backend.addProperty("authTokenPosts", requests.stream().filter(request -> request.path().endsWith("/mod/auth/token")).count());
            backend.addProperty("authMeGets", requests.stream().filter(request -> request.path().endsWith("/mod/auth/me")).count());
            backend.addProperty("runEventPosts", requests.stream().filter(request -> request.path().endsWith("/events")).count());
            backend.addProperty("runResetPosts", requests.stream().filter(request -> request.path().endsWith("/reset")).count());
            root.add("backend", backend);
            Path artifact = Path.of(System.getProperty("speedruns.test.artifactDir", "build/ci/client-metadata")).resolve("realtime-log-full.json");
            Files.createDirectories(artifact.getParent());
            Files.writeString(artifact, new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(root), StandardCharsets.UTF_8);
            LOGGER.info("Realtime loopback observations: upgrades={} connections={} hellos={} acks={} duplicateRawSends={} events={}",
                    root.get("upgradeAttempts").getAsInt(), root.get("connections").getAsInt(), root.get("helloCount").getAsInt(),
                    root.get("ackCount").getAsInt(), root.get("duplicateRawSends").getAsInt(), root.getAsJsonObject("sentEventCounts"));
        } catch (Exception failure) {
            LOGGER.warn("Failed to write realtime observation log", failure);
        }
    }

    static void click(ClientGameTestContext context, ButtonInfo button) {
        double targetX = (button.x + button.width / 2.0) * button.scaleX;
        double targetY = (button.y + button.height / 2.0) * button.scaleY;
        context.getInput().setCursorPos(targetX, targetY);
        context.waitTick();
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
    }

    static ButtonInfo findButton(Screen screen, String label, Minecraft client) {
        if (screen == null) return null;
        for (AbstractWidget widget : Screens.getWidgets(screen)) {
            if (widget instanceof Button button && button.getMessage().getString().equals(label)) {
                double scaleX = (double) client.getWindow().getScreenWidth() / client.getWindow().getGuiScaledWidth();
                double scaleY = (double) client.getWindow().getScreenHeight() / client.getWindow().getGuiScaledHeight();
                return new ButtonInfo(button.getX(), button.getY(), button.getWidth(), button.getHeight(), WidgetCompat.isVisible(button), button.active, scaleX, scaleY);
            }
        }
        return null;
    }

    static List<String> labels(Screen screen) {
        List<String> result = new ArrayList<>();
        if (screen != null) for (AbstractWidget widget : Screens.getWidgets(screen)) result.add(widget.getMessage().getString());
        return result;
    }

    static void require(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
    record ButtonInfo(int x, int y, int width, int height, boolean visible, boolean active, double scaleX, double scaleY) {}
}
