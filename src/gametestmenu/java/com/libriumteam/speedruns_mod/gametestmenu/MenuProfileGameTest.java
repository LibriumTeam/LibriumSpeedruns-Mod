package com.libriumteam.speedruns_mod.gametestmenu;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.libriumteam.speedruns_mod.client.LibriumScreen;
import com.libriumteam.speedruns_mod.client.LibriumService;
import com.libriumteam.speedruns_mod.client.compat.WidgetCompat;
import com.libriumteam.speedruns_mod.integration.ClientRuntime;
import com.mojang.blaze3d.platform.InputConstants;
import com.terraformersmc.modmenu.api.ModMenuApi;
import com.terraformersmc.modmenu.gui.ModsScreen;
import com.terraformersmc.modmenu.gui.widget.ModListWidget;
import com.terraformersmc.modmenu.gui.widget.entries.ModListEntry;
import com.terraformersmc.modmenu.util.ModMenuScreenTexts;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Second isolated real Minecraft process for E2E-16 (preserved refresh-only restart) and
 * E2E-18 (real Mod Menu add-on settings entrypoint). Test-only, never part of release JAR.
 */
public final class MenuProfileGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("speedruns-mod-gametest-menu");
    private static final int API_PORT = Integer.parseInt(System.getProperty("speedruns.test.apiPort", "48731"));

    @Override
    public void runTest(ClientGameTestContext context) {
        Evidence evidence = new Evidence("menu");
        JsonObject observations = new JsonObject();
        observations.addProperty("suite", "menu");
        observations.addProperty("generatedAt", Instant.now().toString());
        observations.addProperty("pid", ProcessHandle.current().pid());
        observations.addProperty("gameDir", FabricLoader.getInstance().getGameDir().getFileName().toString());
        observations.addProperty("minecraftVersion", ClientRuntime.minecraftVersion());
        observations.addProperty("modVersion", ClientRuntime.speedrunsModVersion());
        observations.addProperty("fabricLoaderVersion", ClientRuntime.loaderVersion());
        observations.addProperty("fabricApiVersion", ClientRuntime.fabricApiVersion());
        observations.addProperty("javaVersion", System.getProperty("java.version"));
        observations.addProperty("api", "http://127.0.0.1:" + API_PORT + "/speedruns");
        observations.addProperty("modMenuLoaded", FabricLoader.getInstance().isModLoaded("modmenu"));
        observations.add("runtime", ClientRuntime.snapshot());
        boolean completed = false;
        try {
            ClientRuntime.writeArtifact("menu", Path.of(System.getProperty("speedruns.test.artifactDir", "build/ci/client-metadata")));
            context.waitForScreen(TitleScreen.class);
            context.waitFor(client -> client.gui.overlay() == null, 100);
            context.waitTicks(20);
            runRestartCheck(context, evidence, observations);
            runModMenuCheck(context, evidence, observations);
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

    private static void runRestartCheck(ClientGameTestContext context, Evidence evidence, JsonObject observations) {
        evidence.check("E2E-16", "New real client restores the preserved refresh-only session with one refresh+me and no new device-code", () -> {
            ClientRuntime.requireExpectedRuntime(true);
            LibriumService service = LibriumService.INSTANCE;
            context.waitFor(client -> service.nickname.equals("TestRunner") && !service.busy, 400);
            // Let any initial realtime fallback settle so no late auth call is missed by the audit.
            context.waitTicks(30);
            require(service.hasStoredSession(), "restored session is missing in the new client process");
            require("TestRunner".equals(service.nickname), "restored nickname mismatch: " + service.nickname);
            JsonObject audit = fetchAudit();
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
            require(refreshPosts == 1 && audit.get("refreshOk").getAsBoolean(),
                    "expected exactly one successful refresh, posts=" + refreshPosts);
            require(meGets == 1 && audit.get("meOk").getAsBoolean(),
                    "expected exactly one successful me, gets=" + meGets);
            require(devicePosts == 0, "new device-code request occurred after restart: " + devicePosts);
            require(tokenPosts == 0, "device token endpoint was called after restart: " + tokenPosts);
            require("TestRunner".equals(audit.get("currentNickname").getAsString()), "fixture nickname mismatch");
            require(audit.get("storedConfigPresent").getAsBoolean() && audit.get("storedConfigHasRefresh").getAsBoolean(),
                    "rotated refresh token was not persisted to the isolated config");
            require(audit.get("storedConfigNoAccessToken").getAsBoolean(), "rotated config persisted an access token");
            require(audit.get("storedConfigTokenApiBound").getAsBoolean(), "rotated refresh token is not bound to loopback API");
            require(audit.get("storedConfigRefreshChanged").getAsBoolean(), "persisted refresh token did not rotate");

            ButtonInfo entry = context.computeOnClient(client -> findButton(client.gui.screen(), "Librium Speedruns", client));
            require(entry != null && entry.visible && entry.active, "Librium title entry unavailable after restart");
            click(context, entry);
            context.waitForScreen(LibriumScreen.class);
            context.waitFor(client -> findButton(client.gui.screen(), "TestRunner", client) != null, 200);
            context.waitTicks(2);
            context.takeScreenshot("e2e-16-restarted-linked-account");
            observations.add("restart", audit.deepCopy());
            context.getInput().pressKey(InputConstants.KEY_ESCAPE);
            context.waitForScreen(TitleScreen.class);
            context.waitTicks(2);
        });
    }

    private static void runModMenuCheck(ClientGameTestContext context, Evidence evidence, JsonObject observations) {
        evidence.check("E2E-18", "Real Mod Menu opens Librium add-on settings through the standard modmenu entrypoint", () -> {
            require(FabricLoader.getInstance().isModLoaded("modmenu"), "Mod Menu is not loaded in the Mod Menu profile");
            require(FabricLoader.getInstance().isModLoaded("speedruns-mod"), "production mod is not loaded");
            ClientRuntime.requireExpectedRuntime(true);
            String version = FabricLoader.getInstance().getModContainer("modmenu").orElseThrow()
                    .getMetadata().getVersion().getFriendlyString();
            require(ClientRuntime.expectedModMenuVersion().equals(version), "unexpected Mod Menu version: " + version);
            context.waitForScreen(TitleScreen.class);
            context.waitTicks(2);
            String modsLabel = ModMenuApi.createModsButtonText().getString();
            ButtonInfo mods = context.computeOnClient(client -> findButton(client.gui.screen(), modsLabel, client));
            require(mods != null && mods.visible && mods.active, "Mod Menu title button missing: label=" + modsLabel);
            click(context, mods);
            context.waitForScreen(ModsScreen.class);
            context.waitTicks(3);
            context.takeScreenshot("e2e-18-modmenu-opened");
            context.getInput().typeChars("Librium");
            context.waitTicks(4);
            int[] entryTarget = context.computeOnClient(client -> {
                if (!(client.gui.screen() instanceof ModsScreen modsScreen)) return null;
                try {
                    var field = ModsScreen.class.getDeclaredField("modList");
                    field.setAccessible(true);
                    ModListWidget list = (ModListWidget) field.get(modsScreen);
                    for (int i = 0; i < 64; i++) {
                        ModListEntry entry = list.getEntry(i);
                        if (entry == null) break;
                        if ("speedruns-mod".equals(entry.getMod().getId())) {
                            int x = entry.getX() + Math.max(64, entry.getWidth() * 3 / 4);
                            int y = entry.getY() + entry.getHeight() / 2;
                            return new int[] {x, y};
                        }
                    }
                    return null;
                } catch (ReflectiveOperationException failure) {
                    throw new RuntimeException(failure);
                }
            });
            require(entryTarget != null, "Librium Speedruns entry not found in Mod Menu list");
            clickGui(context, entryTarget[0], entryTarget[1]);
            context.waitTicks(3);
            String configureLabel = ModMenuScreenTexts.CONFIGURE.getString();
            context.waitFor(client -> {
                ButtonInfo button = findButton(client.gui.screen(), configureLabel, client);
                return button != null && button.visible && button.active;
            }, 100);
            context.waitTicks(2);
            context.takeScreenshot("e2e-18-modmenu-librium-selected");
            ButtonInfo configure = context.computeOnClient(client -> findButton(client.gui.screen(), configureLabel, client));
            require(configure != null && configure.visible && configure.active, "Mod Menu configure button is not active for Librium");
            click(context, configure);
            context.waitForScreen(LibriumScreen.class);
            context.waitTicks(2);
            boolean parentIsModsScreen = context.computeOnClient(client -> {
                try {
                    var field = LibriumScreen.class.getDeclaredField("parent");
                    field.setAccessible(true);
                    return field.get(client.gui.screen()) instanceof ModsScreen;
                } catch (ReflectiveOperationException failure) {
                    throw new RuntimeException(failure);
                }
            });
            require(parentIsModsScreen, "Librium settings screen was not opened with ModsScreen as its parent");
            List<String> screenLabels = context.computeOnClient(client -> labels(client.gui.screen()));
            require(screenLabels.contains("Ваше задание") && screenLabels.contains("Открыть сайт Librium"),
                    "Mod Menu opened an unexpected screen: " + screenLabels);
            context.takeScreenshot("e2e-18-modmenu-librium-settings");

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

            context.getInput().pressKey(InputConstants.KEY_ESCAPE);
            context.waitForScreen(ModsScreen.class);
            context.getInput().pressKey(InputConstants.KEY_ESCAPE);
            context.waitForScreen(TitleScreen.class);
            context.waitTicks(2);
        });
    }

    private static JsonObject fetchAudit() throws Exception {
        HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(5)).build();
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + API_PORT + "/__modci/audit"))
                .timeout(Duration.ofSeconds(5)).GET().build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        require(response.statusCode() == 200, "fixture audit endpoint failed: HTTP " + response.statusCode());
        JsonObject root = JsonParser.parseString(response.body()).getAsJsonObject();
        require(root.has("success") && root.get("success").getAsBoolean() && root.has("data"),
                "fixture audit envelope is invalid");
        return root.getAsJsonObject("data");
    }

    private static void writeObservations(JsonObject observations) {
        try {
            Path artifact = Path.of(System.getProperty("speedruns.test.artifactDir", "build/ci/client-metadata"))
                    .resolve("restart-menu-observations.json");
            Files.createDirectories(artifact.getParent());
            Files.writeString(artifact, new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(observations),
                    StandardCharsets.UTF_8);
            LOGGER.info("Restart/Mod Menu menu-profile observations written: {}", artifact.getFileName());
        } catch (IOException | RuntimeException failure) {
            System.err.println("Failed to write restart/menu observations: " + failure);
        }
    }

    private static void click(ClientGameTestContext context, ButtonInfo button) {
        double targetX = (button.x + button.width / 2.0) * button.scaleX;
        double targetY = (button.y + button.height / 2.0) * button.scaleY;
        context.getInput().setCursorPos(targetX, targetY);
        context.waitTick();
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
    }

    private static void clickGui(ClientGameTestContext context, double guiX, double guiY) {
        double[] target = context.computeOnClient(client -> {
            double scaleX = (double) client.getWindow().getScreenWidth() / client.getWindow().getGuiScaledWidth();
            double scaleY = (double) client.getWindow().getScreenHeight() / client.getWindow().getGuiScaledHeight();
            return new double[] {guiX * scaleX, guiY * scaleY};
        });
        context.getInput().setCursorPos(target[0], target[1]);
        context.waitTick();
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
    }

    private static ButtonInfo findButton(Screen screen, String label, Minecraft client) {
        if (screen == null) return null;
        for (AbstractWidget widget : Screens.getWidgets(screen)) {
            if (widget instanceof net.minecraft.client.gui.components.Button button && button.getMessage().getString().equals(label)) {
                double scaleX = (double) client.getWindow().getScreenWidth() / client.getWindow().getGuiScaledWidth();
                double scaleY = (double) client.getWindow().getScreenHeight() / client.getWindow().getGuiScaledHeight();
                return new ButtonInfo(button.getX(), button.getY(), button.getWidth(), button.getHeight(),
                        WidgetCompat.isVisible(button), button.active, scaleX, scaleY);
            }
        }
        return null;
    }

    private static List<String> labels(Screen screen) {
        List<String> result = new ArrayList<>();
        if (screen != null) for (AbstractWidget widget : Screens.getWidgets(screen)) result.add(widget.getMessage().getString());
        return result;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private record ButtonInfo(int x, int y, int width, int height, boolean visible, boolean active, double scaleX, double scaleY) { }

    private record Case(String id, String name, String status, long durationMillis, String failure) { }

    @FunctionalInterface
    private interface Checked { void run() throws Exception; }

    private static final class Evidence {
        private final String suite;
        private final Path junitDirectory;
        private final Path artifactDirectory;
        private final List<Case> cases = new ArrayList<>();
        private boolean completed;

        Evidence(String suite) {
            this.suite = suite;
            junitDirectory = Path.of(System.getProperty("speedruns.test.junitDir", "build/test-results/clientMenuTest"));
            artifactDirectory = Path.of(System.getProperty("speedruns.test.artifactDir", "build/ci/client-metadata"));
        }

        void check(String id, String name, Checked action) {
            long started = System.nanoTime();
            try {
                action.run();
                cases.add(new Case(id, name, "PASSED", elapsed(started), ""));
            } catch (Throwable failure) {
                String message = failure.getMessage();
                if (message == null || message.isBlank()) message = failure.getClass().getSimpleName();
                cases.add(new Case(id, name, "FAILED", elapsed(started), message));
                if (failure instanceof Error error) throw error;
                if (failure instanceof RuntimeException runtime) throw runtime;
                throw new AssertionError(message, failure);
            }
        }

        private static long elapsed(long started) { return (System.nanoTime() - started) / 1_000_000L; }

        void complete() throws IOException {
            completed = true;
            writeArtifact();
            Runtime.getRuntime().addShutdownHook(new Thread(this::recordNormalShutdown,
                    "speedruns-gametest-menu-shutdown-evidence"));
        }

        private void writeArtifact() throws IOException {
            Files.createDirectories(artifactDirectory);
            StringBuilder json = new StringBuilder("{\n  \"suite\": \"").append(escapeJson(suite)).append("\",\n  \"cases\": [\n");
            for (int i = 0; i < cases.size(); i++) {
                Case item = cases.get(i);
                json.append("    {\"id\": \"").append(escapeJson(item.id())).append("\", \"name\": \"").append(escapeJson(item.name()))
                        .append("\", \"status\": \"").append(item.status()).append("\", \"durationMillis\": ")
                        .append(item.durationMillis()).append("}").append(i + 1 < cases.size() ? ",\n" : "\n");
            }
            json.append("  ]\n}\n");
            Files.writeString(artifactDirectory.resolve("game-checks-" + suite + ".json"), json, StandardCharsets.UTF_8);
        }

        private void recordNormalShutdown() {
            if (!completed) return;
            try {
                Files.createDirectories(junitDirectory);
                String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><testsuite name=\"client-shutdown\" tests=\"1\" failures=\"0\" errors=\"0\" skipped=\"0\"><testcase classname=\"gametest." + escapeXml(suite) + "\" name=\"GAME-09 clean Minecraft shutdown\" time=\"0.001\"/></testsuite>";
                Files.writeString(junitDirectory.resolve("TEST-client-shutdown-" + suite + ".xml"), xml, StandardCharsets.UTF_8);
            } catch (IOException ignored) { }
        }

        void writeJUnit() {
            try {
                writeArtifact();
                Files.createDirectories(junitDirectory);
                int failures = (int) cases.stream().filter(c -> c.status().equals("FAILED")).count();
                StringBuilder xml = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?><testsuite name=\"client-")
                        .append(escapeXml(suite)).append("\" tests=\"").append(cases.size()).append("\" failures=\"")
                        .append(failures).append("\" errors=\"0\" skipped=\"0\">");
                for (Case item : cases) {
                    xml.append("<testcase classname=\"gametest.").append(escapeXml(suite)).append("\" name=\"")
                            .append(escapeXml(item.id() + " " + item.name())).append("\" time=\"")
                            .append(String.format(Locale.ROOT, "%.3f", item.durationMillis() / 1000.0)).append("\">");
                    if (item.status().equals("FAILED")) {
                        xml.append("<failure message=\"").append(escapeXml(item.failure())).append("\"/>");
                    }
                    xml.append("</testcase>");
                }
                xml.append("</testsuite>");
                Files.writeString(junitDirectory.resolve("TEST-client-" + suite + ".xml"), xml, StandardCharsets.UTF_8);
            } catch (IOException persistenceFailure) {
                persistenceFailure.printStackTrace();
            }
        }

        private static String escapeXml(String value) {
            if (value == null) return "";
            return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                    .replace("\"", "&quot;").replace("'", "&apos;");
        }

        private static String escapeJson(String value) {
            return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ");
        }
    }
}
