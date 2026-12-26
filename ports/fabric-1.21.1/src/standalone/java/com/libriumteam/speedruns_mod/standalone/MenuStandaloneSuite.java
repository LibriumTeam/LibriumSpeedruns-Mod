package com.libriumteam.speedruns_mod.standalone;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.libriumteam.speedruns_mod.JdkHttpTransport;
import com.libriumteam.speedruns_mod.JsonCompat;
import com.libriumteam.speedruns_mod.LibriumApiClient;
import com.libriumteam.speedruns_mod.client.LibriumScreen;
import com.libriumteam.speedruns_mod.client.LibriumService;
import com.libriumteam.speedruns_mod.client.compat.ClientCompat;
import com.libriumteam.speedruns_mod.integration.ClientRuntime;
import java.io.IOException;
import java.lang.reflect.Method;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Second isolated real client process for E2E-16 and E2E-18; test-only, never in the release JAR. */
final class MenuStandaloneSuite {
    private static final Logger LOGGER = LoggerFactory.getLogger("speedruns-mod-standalone-menu");
    private static final String MODS_SCREEN = "com.terraformersmc.modmenu.gui.ModsScreen";

    private MenuStandaloneSuite() { }

    static void run(ClientHarness h, NativeGameEvidence evidence) throws Exception {
        final int apiPort = SafetyGuard.apiPort();
        JsonObject observations = new JsonObject();
        observations.addProperty("suite", "menu");
        observations.addProperty("generatedAt", Instant.now().toString());
        observations.addProperty("pid", ClientRuntime.processId());
        observations.addProperty("gameDir", FabricPaths.gameDir().getFileName().toString());
        observations.addProperty("minecraftVersion", ClientRuntime.minecraftVersion());
        observations.addProperty("modVersion", ClientRuntime.speedrunsModVersion());
        observations.addProperty("fabricLoaderVersion", ClientRuntime.loaderVersion());
        observations.addProperty("fabricApiVersion", ClientRuntime.fabricApiVersion());
        observations.addProperty("javaVersion", System.getProperty("java.version"));
        observations.addProperty("api", "http://127.0.0.1:" + apiPort + "/speedruns");
        observations.addProperty("modMenuLoaded", FabricLoader.getInstance().isModLoaded("modmenu"));
        observations.add("runtime", ClientRuntime.snapshot());
        boolean completed = false;
        try {
            ClientRuntime.writeArtifact("menu", Paths.get(System.getProperty("speedruns.test.artifactDir", "build/ci/logs/metadata")));
            evidence.check("SAFETY-LOOPBACK", "Preserved refresh-only loopback config and seeded session verified before any click", SafetyGuard::verifyMenuSession);
            h.waitForScreen(TitleScreen.class, 600);
            h.waitFor("no startup overlay", c -> !ClientCompat.hasOverlay(c), 200);
            h.waitTicks(20);
            runRestartCheck(h, evidence, observations, apiPort);
            runModMenuCheck(h, evidence, observations);
            completed = true;
            evidence.complete();
        } catch (IOException persistenceFailure) {
            throw new java.io.UncheckedIOException(persistenceFailure);
        } finally {
            observations.addProperty("completed", completed);
            writeObservations(observations);
            evidence.writeJUnit();
        }
    }

    private static void runRestartCheck(ClientHarness h, NativeGameEvidence evidence, JsonObject observations, int apiPort) {
        evidence.check("E2E-16", "New real " + ClientRuntime.minecraftVersion() + " client restores the preserved refresh-only session with one refresh+me and no new device-code", () -> {
            ClientRuntime.requireExpectedRuntime(true);
            LibriumService service = LibriumService.INSTANCE;
            h.waitFor("restored account", c -> service.nickname.equals("TestRunner") && !service.busy, 400);
            h.waitTicks(30);
            require(service.hasStoredSession(), "restored session is missing in the new client process");
            require("TestRunner".equals(service.nickname), "restored nickname mismatch: " + service.nickname);
            JsonObject audit = fetchAudit(apiPort);
            require(audit.get("seededFromPreviousConfig").getAsBoolean(), "fixture was not seeded from the preserved config");
            require(audit.get("previousConfigRefreshOnly").getAsBoolean(), "preserved config was not refresh-only");
            require(audit.get("previousConfigLoopback").getAsBoolean(), "preserved config was not loopback-only");
            require(audit.get("previousConfigTokenApiBound").getAsBoolean(), "preserved refresh token was not bound to loopback API");
            require(audit.get("seedRefreshUsed").getAsBoolean(), "fixture did not accept the preserved refresh value");
            require(audit.get("refreshRotated").getAsBoolean(), "refresh did not rotate the fixture refresh token");
            int refreshPosts = audit.get("refreshPosts").getAsInt();
            int meGets = audit.get("meGets").getAsInt();
            int devicePosts = audit.get("devicePosts").getAsInt();
            int tokenPosts = audit.get("tokenPosts").getAsInt();
            require(refreshPosts == 1 && audit.get("refreshOk").getAsBoolean(), "expected exactly one successful refresh, posts=" + refreshPosts);
            require(meGets == 1 && audit.get("meOk").getAsBoolean(), "expected exactly one successful me, gets=" + meGets);
            require(devicePosts == 0, "new device-code request occurred after restart: " + devicePosts);
            require(tokenPosts == 0, "device token endpoint was called after restart: " + tokenPosts);
            require("TestRunner".equals(audit.get("currentNickname").getAsString()), "fixture nickname mismatch");
            require(audit.get("storedConfigPresent").getAsBoolean() && audit.get("storedConfigHasRefresh").getAsBoolean(),
                    "rotated refresh token was not persisted to the isolated config");
            require(audit.get("storedConfigNoAccessToken").getAsBoolean(), "rotated config persisted an access token");
            require(audit.get("storedConfigTokenApiBound").getAsBoolean(), "rotated refresh token is not bound to loopback API");
            require(audit.get("storedConfigRefreshChanged").getAsBoolean(), "persisted refresh token did not rotate");

            ClientHarness.ButtonInfo entry = h.computeButton("Librium Speedruns");
            require(entry != null && entry.visible() && entry.active(), "Librium title entry unavailable after restart");
            h.click(entry);
            h.waitForScreen(LibriumScreen.class, 200);
            h.waitFor("restored nickname button", c -> h.findButton(c.screen, "TestRunner") != null, 200);
            h.waitTicks(2);
            h.takeScreenshot("e2e-16-restarted-linked-account");
            observations.add("restart", JsonCompat.copy(audit));
            h.pressKey(ClientCompat.escapeKey());
            h.waitForScreen(TitleScreen.class, 200);
            h.waitTicks(2);
        });
    }

    private static void runModMenuCheck(ClientHarness h, NativeGameEvidence evidence, JsonObject observations) {
        evidence.check("E2E-18", "Real Mod Menu opens Librium add-on settings through the standard modmenu entrypoint", () -> {
            require(FabricLoader.getInstance().isModLoaded("modmenu"), "Mod Menu is not loaded in the Mod Menu profile");
            require(FabricLoader.getInstance().isModLoaded("speedruns-mod"), "production mod is not loaded");
            ClientRuntime.requireExpectedRuntime(true);
            String version = FabricLoader.getInstance().getModContainer("modmenu").orElseThrow().getMetadata().getVersion().getFriendlyString();
            require(ClientRuntime.expectedModMenuVersion().equals(version), "unexpected Mod Menu version: " + version);
            h.waitForScreen(TitleScreen.class, 200);
            h.waitTicks(2);
            String modsLabel = modMenuButtonLabel();
            ClientHarness.ButtonInfo mods = h.computeButton(modsLabel);
            require(mods != null && mods.visible() && mods.active(), "Mod Menu title button missing: label=" + modsLabel);
            h.click(mods);
            h.waitForScreen("ModsScreen", screen -> screen.getClass().getName().equals(MODS_SCREEN), 200);
            h.waitTicks(3);
            h.takeScreenshot("e2e-18-modmenu-opened");
            double[] searchTarget = h.onClient(c -> {
                for (Object child : c.screen.children()) {
                    if (child instanceof net.minecraft.client.gui.components.AbstractWidget widget
                            && widget instanceof net.minecraft.client.gui.components.EditBox
                            && com.libriumteam.speedruns_mod.client.compat.WidgetCompat.isActive(widget)
                            && com.libriumteam.speedruns_mod.client.compat.WidgetCompat.isVisible(widget)) {
                        return new double[] {
                                com.libriumteam.speedruns_mod.client.compat.WidgetCompat.x(widget) + com.libriumteam.speedruns_mod.client.compat.WidgetCompat.width(widget) / 2.0,
                                com.libriumteam.speedruns_mod.client.compat.WidgetCompat.y(widget) + com.libriumteam.speedruns_mod.client.compat.WidgetCompat.height(widget) / 2.0};
                    }
                }
                return null;
            });
            require(searchTarget != null, "Mod Menu search field not found");
            h.clickGui(searchTarget[0], searchTarget[1]);
            h.waitTicks(1);
            h.typeChars("Librium");
            h.waitTicks(4);
            double[] entryTarget = h.onClient(c -> {
                if (!(c.screen != null && c.screen.getClass().getName().equals(MODS_SCREEN))) return null;
                try {
                    Object list = ClientHarness.readField(c.screen, "modList");
                    Object children = ClientHarness.invokeNoArg(list, "children");
                    if (!(children instanceof List<?> entries)) return null;
                    for (int index = 0; index < entries.size(); index++) {
                        Object entry = entries.get(index);
                        Object mod = ClientHarness.invokeNoArg(entry, "getMod");
                        Object id = ClientHarness.invokeNoArg(mod, "getId");
                        if (!"speedruns-mod".equals(id)) continue;
                        int rowLeft = (int) ClientHarness.invokeNoArg(list, "getRowLeft");
                        int rowWidth = (int) ClientHarness.invokeNoArg(list, "getRowWidth");
                        int rowTop = (int) ClientHarness.invokeWithArgs(list, "getRowTop", index);
                        int rowBottom;
                        try {
                            rowBottom = (int) ClientHarness.invokeWithArgs(list, "getRowBottom", index);
                        } catch (RuntimeException legacyList) {
                            rowBottom = rowTop + (int) ClientHarness.readField(list, "itemHeight");
                        }
                        double x = rowLeft + Math.min(80, Math.max(24, rowWidth / 4.0));
                        double y = rowTop + Math.max(8, (rowBottom - rowTop) / 2.0);
                        return new double[] {x, y};
                    }
                    return null;
                } catch (RuntimeException failure) {
                    throw failure;
                }
            });
            require(entryTarget != null, "Librium Speedruns entry not found in Mod Menu list");
            h.clickGui(entryTarget[0], entryTarget[1]);
            h.waitTicks(3);
            String selectedId = h.onClient(c -> {
                Object selected = ClientHarness.invokeNoArg(c.screen, "getSelectedEntry");
                Object selectedMod = selected == null ? null : ClientHarness.invokeNoArg(selected, "getMod");
                return selectedMod == null ? "" : String.valueOf(ClientHarness.invokeNoArg(selectedMod, "getId"));
            });
            require("speedruns-mod".equals(selectedId), "Mod Menu did not select the Librium Speedruns entry: " + selectedId);
            require(h.onClient(c -> modHasConfigScreen(c.screen, "speedruns-mod")),
                    "Mod Menu does not expose the Librium config screen");
            // Mod Menu 11.0.3 exposes its configure entry as an icon button field;
            // Mod Menu 7.2.2 (Minecraft 1.20.1) adds it as an anonymous ModsScreen$1 ImageButton.
            h.waitFor("Mod Menu configure button", c -> {
                AbstractWidget widget = findModMenuConfigureButton(c.screen);
                return widget != null && isWidgetVisible(widget)
                        && com.libriumteam.speedruns_mod.client.compat.WidgetCompat.isActive(widget);
            }, 100);
            h.waitTicks(2);
            h.takeScreenshot("e2e-18-modmenu-librium-selected");
            ClientHarness.ButtonInfo configure = h.onClient(c -> {
                AbstractWidget widget = findModMenuConfigureButton(c.screen);
                double scaleX = (double) c.getWindow().getScreenWidth() / c.getWindow().getGuiScaledWidth();
                double scaleY = (double) c.getWindow().getScreenHeight() / c.getWindow().getGuiScaledHeight();
                return new ClientHarness.ButtonInfo(
                        com.libriumteam.speedruns_mod.client.compat.WidgetCompat.x(widget),
                        com.libriumteam.speedruns_mod.client.compat.WidgetCompat.y(widget),
                        com.libriumteam.speedruns_mod.client.compat.WidgetCompat.width(widget),
                        com.libriumteam.speedruns_mod.client.compat.WidgetCompat.height(widget),
                        isWidgetVisible(widget),
                        com.libriumteam.speedruns_mod.client.compat.WidgetCompat.isActive(widget),
                        scaleX, scaleY,
                        widget instanceof net.minecraft.client.gui.components.Button button
                                ? com.libriumteam.speedruns_mod.client.compat.WidgetCompat.message(button).getString() : "");
            });
            require(configure != null && configure.visible() && configure.active(), "Mod Menu configure button is not active for Librium");
            h.click(configure);
            h.waitForScreen(LibriumScreen.class, 200);
            h.waitTicks(2);
            boolean parentIsModsScreen = h.onClient(c -> {
                Object parent = ClientHarness.readField(c.screen, "parent");
                return parent != null && parent.getClass().getName().equals(MODS_SCREEN);
            });
            require(parentIsModsScreen, "Librium settings screen was not opened with ModsScreen as its parent");
            List<String> screenLabels = h.labels();
            require(screenLabels.contains("Ваше задание") && screenLabels.contains("Открыть сайт Librium"),
                    "Mod Menu opened an unexpected screen: " + screenLabels);
            h.takeScreenshot("e2e-18-modmenu-librium-settings");

            JsonObject modMenu = new JsonObject();
            modMenu.addProperty("loaded", true);
            modMenu.addProperty("version", version);
            modMenu.addProperty("titleButtonLabel", modsLabel);
            modMenu.addProperty("modsScreenOpened", true);
            modMenu.addProperty("libriumEntrySelected", true);
            modMenu.addProperty("configureActive", true);
            modMenu.addProperty("configureOpenedLibriumScreen", true);
            modMenu.addProperty("parentIsModsScreen", parentIsModsScreen);
            modMenu.addProperty("entrypoint", "com.libriumteam.speedruns_mod.client.LibriumModMenu");
            observations.add("modMenu", modMenu);

            h.pressKey(ClientCompat.escapeKey());
            h.waitForScreen("ModsScreen after escape", screen -> screen.getClass().getName().equals(MODS_SCREEN), 200);
            h.pressKey(ClientCompat.escapeKey());
            h.waitForScreen(TitleScreen.class, 200);
            h.waitTicks(2);
        });
    }

    private static boolean modHasConfigScreen(Screen screen, String modId) {
        try {
            Method method = screen.getClass().getMethod("getModHasConfigScreen", String.class);
            Object result = method.invoke(screen, modId);
            if (result instanceof Boolean value) return value;
        } catch (ReflectiveOperationException ignored) { }
        try {
            Object map = ClientHarness.readField(screen, "modHasConfigScreen");
            if (map instanceof Map<?, ?> entries) return Boolean.TRUE.equals(entries.get(modId));
        } catch (RuntimeException ignored) { }
        return false;
    }

    private static AbstractWidget findModMenuConfigureButton(Screen screen) {
        if (screen == null) return null;
        try {
            Object field = ClientHarness.readField(screen, "configureButton");
            if (field instanceof AbstractWidget widget) return widget;
        } catch (RuntimeException ignored) { }
        for (AbstractWidget widget : com.libriumteam.speedruns_mod.client.compat.ClientCompat.screenWidgets(screen)) {
            String type = widget.getClass().getName();
            if (type.equals("com.terraformersmc.modmenu.gui.ModsScreen$1")) return widget;
            if (widget instanceof net.minecraft.client.gui.components.Button button
                    && "Configure...".equals(com.libriumteam.speedruns_mod.client.compat.WidgetCompat.message(button).getString())) return widget;
        }
        return null;
    }

    private static boolean isWidgetVisible(AbstractWidget widget) {
        return com.libriumteam.speedruns_mod.client.compat.WidgetCompat.isVisible(widget);
    }

    private static String modMenuButtonLabel() throws Exception {
        Class<?> api = Class.forName("com.terraformersmc.modmenu.api.ModMenuApi");
        Method create = api.getMethod("createModsButtonText");
        Object value = create.invoke(null);
        require(value instanceof Component, "Mod Menu button label is not a Minecraft component");
        return ((Component) value).getString();
    }

    private static JsonObject fetchAudit(int apiPort) throws Exception {
        LibriumApiClient.Response response = new JdkHttpTransport().send(new LibriumApiClient.Request(
                "GET", URI.create("http://127.0.0.1:" + apiPort + "/__modci/audit"),
                Collections.<String, String>emptyMap(), null, Duration.ofSeconds(5)));
        require(response.status() == 200, "fixture audit endpoint failed: HTTP " + response.status());
        JsonObject root = JsonCompat.parse(response.body()).getAsJsonObject();
        require(root.has("success") && root.get("success").getAsBoolean() && root.has("data"), "fixture audit envelope is invalid");
        return root.getAsJsonObject("data");
    }

    private static void writeObservations(JsonObject observations) {
        try {
            Path artifact = Paths.get(System.getProperty("speedruns.test.artifactDir", "build/ci/logs/metadata"))
                    .resolve("restart-menu-observations.json");
            Files.createDirectories(artifact.getParent());
            Files.writeString(artifact, new GsonBuilder().setPrettyPrinting().create().toJson(observations), StandardCharsets.UTF_8);
            LOGGER.info("Restart/Mod Menu menu-profile observations written: {}", artifact.getFileName());
        } catch (IOException | RuntimeException failure) {
            System.err.println("Failed to write restart/menu observations: " + failure);
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
