package com.libriumteam.speedruns_mod.gametest;

import com.libriumteam.speedruns_mod.MixinProbe;
import com.libriumteam.speedruns_mod.client.LibriumService;
import com.libriumteam.speedruns_mod.client.LibriumScreen;
import com.libriumteam.speedruns_mod.client.LinkAccountScreen;
import com.libriumteam.speedruns_mod.client.RunScreen;
import com.libriumteam.speedruns_mod.integration.LocalLibriumBackend;
import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;

/** Real-client checks. The test mod is loaded only by Loom's clientGameTest run. */
public final class SpeedrunsClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        String suite = System.getProperty("speedruns.test.suite", "smoke");
        GameEvidence evidence = new GameEvidence(suite);
        try {
            smoke(context, evidence);
            runStandardFlow(context, evidence);
            if ("full".equals(suite)) runFullSuite(context, evidence);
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
            require(version.equals("1.0.2"), "unexpected mod version " + version);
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
    }

    private static void runStandardFlow(ClientGameTestContext context, GameEvidence evidence) {
        final int port = Integer.parseInt(System.getProperty("speedruns.test.apiPort", "48731"));
        LocalLibriumBackend backend = null;
        java.util.concurrent.atomic.AtomicReference<TestDedicatedServerContext> serverRef = new java.util.concurrent.atomic.AtomicReference<>();
        try {
            backend = new LocalLibriumBackend(20, port);
            final LocalLibriumBackend api = backend;
            LibriumService service = LibriumService.INSTANCE;
            var browserField = LibriumService.class.getDeclaredField("verificationBrowser");
            browserField.setAccessible(true);
            // Keep OS browser launch out of automation; device authorization and UI still run normally.
            browserField.set(service, (LibriumService.UriBrowser) uri -> { });

            evidence.check("FLOW-01", "Open Librium section while unauthenticated", () -> {
                ButtonInfo entry = context.computeOnClient(client -> findButton(client.gui.screen(), "Librium Speedruns", client));
                require(entry != null && entry.active, "title entry unavailable");
                click(context, entry);
                context.waitForScreen(LibriumScreen.class);
                context.waitFor(client -> findButton(client.gui.screen(), "Привязать аккаунт", client) != null);
            });
            evidence.check("FLOW-02", "Start pairing and receive one-time code from local API", () -> {
                clickLabel(context, "Привязать аккаунт");
                context.waitForScreen(LinkAccountScreen.class);
                context.waitFor(client -> api.requests("/mod/auth/device").size() == 1 && !service.code.isEmpty(), 400);
                require(!service.code.isEmpty(), "one-time user code was not received");
                require(!service.hasStoredSession(), "unapproved device must not have a session");
                context.takeScreenshot("03-account-linking");
            });
            evidence.check("FLOW-03", "Backend approval produces authorized user in real UI", () -> {
                api.approve(api.latestUserCode(), true);
                clickLabel(context, "Проверить подтверждение");
                context.waitFor(client -> service.nickname.equals("TestRunner") && !service.busy, 400);
                context.waitFor(client -> findButton(client.gui.screen(), "Готово", client) != null, 100);
                context.takeScreenshot("04-account-linked");
                assertEqualsCount(1, api.requests("/mod/auth/token").size(), "token exchange count");
                assertEqualsCount(1, api.requests("/mod/auth/me").size(), "account read count");
                require(api.requests("/mod/auth/me").get(0).headers().getOrDefault("authorization", "").startsWith("Bearer lsa_"), "account request was not bearer-authenticated");
            });
            evidence.check("FLOW-04", "Return from linked account shows nickname in Librium menu", () -> {
                clickLabel(context, "Готово");
                context.waitForScreen(LibriumScreen.class);
                context.waitFor(client -> findButton(client.gui.screen(), "TestRunner", client) != null, 100);
            });

            final var issued = backend.issueModRun();
            evidence.check("FLOW-05", "Load assignment card with backend server and target", () -> {
                clickLabel(context, "Ваше задание");
                context.waitForScreen(RunScreen.class);
                context.waitFor(client -> issued.id.equals(service.runId) && !service.busy, 400);
                require(service.address.equals(issued.address), "server address differs from assignment");
                require(service.targetId.equals(issued.targetId) && service.targetName.equals(issued.targetName), "target differs from assignment");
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
                context.waitFor(client -> service.running && service.runStatus.equals("running"), 600);
                context.waitTicks(10);
                require("running".equals(api.currentRun().status), "backend did not enter running state");
                assertEqualsCount(1, eventCalls(api, issued.id, "start").size(), "start event count");
                List<String> eventTypes = api.requests("/mod/runs/" + issued.id + "/events").stream().filter(r -> r.status() == 200)
                        .map(r -> com.google.gson.JsonParser.parseString(r.body()).getAsJsonObject().get("type").getAsString()).toList();
                require(!eventTypes.isEmpty() && eventTypes.get(0).equals("start"), "first accepted event must be start: " + eventTypes);
                require(eventTypes.stream().allMatch(type -> type.equals("start") || type.equals("heartbeat")), "unexpected transition before gameplay: " + eventTypes);
                require(eventTypes.size() <= 2, "expected start and at most one immediate heartbeat: " + eventTypes);
                context.takeScreenshot("06-challenge-hud");
            });
            evidence.check("FLOW-08", "HUD timer advances only after confirmation", () -> {
                long first = service.elapsedNowMilliseconds();
                context.waitFor(client -> service.elapsedNowMilliseconds() >= first + 100, 100);
                long second = service.elapsedNowMilliseconds();
                require(second > first, "timer did not advance: " + first + " -> " + second);
                require(service.running, "run stopped while merely waiting");
            });
            evidence.check("FLOW-09", "Receiving unrelated item keeps run active", () -> {
                runningServer.runCommand("give @a minecraft:dirt 1");
                context.waitFor(client -> itemCount(client, "minecraft:dirt") > 0, 200);
                context.waitTicks(10);
                require(service.running && "running".equals(api.currentRun().status), "unrelated item finished or paused the run");
                assertEqualsCount(0, eventCalls(api, issued.id, "finish").size(), "finish requests after unrelated item");
            });
            evidence.check("FLOW-10", "Receiving target through game state emits one finish and completes", () -> {
                runningServer.runCommand("give @a minecraft:diamond 1");
                context.waitFor(client -> itemCount(client, "minecraft:diamond") > 0, 200);
                context.waitFor(client -> "finished".equals(api.currentRun().status) && !service.running, 600);
                context.waitTicks(2);
                context.takeScreenshot("07-challenge-completed");
                assertEqualsCount(1, eventCalls(api, issued.id, "finish").size(), "finish event count");
                require(!service.running, "client still considers completed run active");
                require(service.runId.isEmpty(), "completed assignment should be cleared after terminal finish");
            });
            evidence.check("FLOW-11", "Completion notification is shown without duplicate finish", () -> {
                String title = context.computeOnClient(SpeedrunsClientGameTest::hudTitle);
                require(title.contains("Предмет получен") || title.contains("Получено"), "completion title missing: " + title);
                long revision = api.currentRun().revision;
                context.waitTicks(30);
                Thread.sleep(150);
                context.waitTicks(10);
                assertEqualsCount(1, eventCalls(api, issued.id, "finish").size(), "finish events after waiting");
                assertEqualsCount(revision, api.currentRun().revision, "run revision after notification");
                require(!service.running, "completed run still marked running");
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
        } catch (AssertionError | RuntimeException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new RuntimeException(failure);
        } finally {
            if (serverRef.get() != null) { try { serverRef.get().close(); } catch (RuntimeException ignored) { } }
            if (backend != null) backend.close();
        }
    }

    private static List<LocalLibriumBackend.RecordedRequest> eventCalls(LocalLibriumBackend api, String runId, String type) {
        return api.requests("/mod/runs/" + runId + "/events").stream().filter(r -> r.status() == 200).filter(r -> com.google.gson.JsonParser.parseString(r.body()).getAsJsonObject().get("type").getAsString().equals(type)).toList();
    }
    private static void assertEqualsCount(long expected, long actual, String label) { require(expected == actual, label + ": expected " + expected + " but was " + actual); }
    private static int itemCount(Minecraft client, String id) {
        int count = 0;
        for (var stack : client.player.getInventory().getNonEquipmentItems()) {
            if (!stack.isEmpty() && net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(id)) count += stack.getCount();
        }
        return count;
    }
    private static String hudTitle(Minecraft client) {
        try {
            var field = net.minecraft.client.gui.Hud.class.getDeclaredField("title");
            field.setAccessible(true);
            Object value = field.get(client.gui.hud);
            return value instanceof net.minecraft.network.chat.Component component ? component.getString() : "";
        } catch (ReflectiveOperationException error) { throw new RuntimeException(error); }
    }
    private static ButtonInfo availableButton(ClientGameTestContext context, String label) {
        context.waitFor(client -> { ButtonInfo button = findButton(client.gui.screen(), label, client); return button != null && button.active; }, 400);
        return context.computeOnClient(client -> findButton(client.gui.screen(), label, client));
    }
    private static void clickLabel(ClientGameTestContext context, String label) { click(context, availableButton(context, label)); }

    private static void runFullSuite(ClientGameTestContext context, GameEvidence evidence) {
        evidence.check("VISUAL-BASELINE", "Full visual baseline captures the main menu at 854x480", () -> {
            context.getInput().resizeWindow(854, 480);
            context.waitTicks(3);
            context.takeScreenshot("full-854x480-main-menu");
            require(context.computeOnClient(client -> client.getWindow().getWidth() > 0), "window disappeared after resize");
        });
    }

    private static void click(ClientGameTestContext context, ButtonInfo button) {
        double targetX = (button.x + button.width / 2.0) * button.scaleX;
        double targetY = (button.y + button.height / 2.0) * button.scaleY;
        double[] cursor = context.computeOnClient(client -> new double[] {client.mouseHandler.xpos(), client.mouseHandler.ypos()});
        context.getInput().moveCursor(targetX - cursor[0], targetY - cursor[1]);
        context.waitTick();
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
    }

    private static ButtonInfo findButton(Screen screen, String label, Minecraft client) {
        if (screen == null) return null;
        for (AbstractWidget widget : Screens.getWidgets(screen)) {
            if (widget instanceof Button button && button.getMessage().getString().equals(label)) {
                double scaleX = (double) client.getWindow().getScreenWidth() / client.getWindow().getGuiScaledWidth();
                double scaleY = (double) client.getWindow().getScreenHeight() / client.getWindow().getGuiScaledHeight();
                return new ButtonInfo(button.getX(), button.getY(), button.getWidth(), button.getHeight(), button.visible, button.active, scaleX, scaleY);
            }
        }
        return null;
    }

    private static List<String> labels(Screen screen) {
        List<String> result = new ArrayList<>();
        if (screen != null) for (AbstractWidget widget : Screens.getWidgets(screen)) result.add(widget.getMessage().getString());
        return result;
    }

    private static void require(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
    private record ButtonInfo(int x, int y, int width, int height, boolean visible, boolean active, double scaleX, double scaleY) {}
}
