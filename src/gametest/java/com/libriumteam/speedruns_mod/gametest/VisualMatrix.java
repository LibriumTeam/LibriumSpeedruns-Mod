package com.libriumteam.speedruns_mod.gametest;

import static com.libriumteam.speedruns_mod.gametest.SpeedrunsClientGameTest.clickLabel;
import static com.libriumteam.speedruns_mod.gametest.SpeedrunsClientGameTest.findButton;
import static com.libriumteam.speedruns_mod.gametest.SpeedrunsClientGameTest.require;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.libriumteam.speedruns_mod.client.LibriumScreen;
import com.libriumteam.speedruns_mod.client.LibriumService;
import com.libriumteam.speedruns_mod.client.LinkAccountScreen;
import com.libriumteam.speedruns_mod.client.RunScreen;
import com.libriumteam.speedruns_mod.client.TargetItem;
import com.libriumteam.speedruns_mod.integration.ClientRuntime;
import com.libriumteam.speedruns_mod.integration.LocalLibriumBackend;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.Window;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Items;

/**
 * Compact, repeatable visual acceptance matrix in the real Full Minecraft client.
 * It records actual framebuffer/GUI metrics and validates layout/text/PNG dimensions instead of
 * comparing pixels against the randomized/blurred menu background.
 */
final class VisualMatrix {
    private static final int ICON_PIXEL_THRESHOLD = 40;
    private static final String SERVER_ADDRESS = "127.0.0.1:25575";
    private static final Map<String, LiveSnapshot> BASELINE_SNAPSHOTS = new ConcurrentHashMap<>();
    private static final Map<String, String> BASELINE_SCENARIOS = linkedMapOf(
            "e2e-01-code-expired", "link-expired-baseline",
            "06-challenge-hud", "hud-running",
            "e2e-06-start-rejected", "hud-start-error",
            "e2e-07-death-screen", "death-screen");

    private static final Env E1 = new Env("854x480-en_us-gui2", 854, 480, "en_us", 2, false);
    private static final Env E2 = new Env("1280x720-ru_ru-gui3", 1280, 720, "ru_ru", 3, false);
    private static final Env E3 = new Env("1280x720-ru_ru-gui2", 1280, 720, "ru_ru", 2, false);
    private static final Env E4 = new Env("1920x1080-en_us-gui2", 1920, 1080, "en_us", 2, true);
    private static final List<Env> ENVS = List.of(E1, E2, E3, E4);

    private static final CardScenario CARD_PLATE = new CardScenario(
            "card-plate", "minecraft:diorite_slab", "Плита из диорита", "lightNeutral");
    private static final CardScenario CARD_DIAMOND = new CardScenario(
            "card-diamond", "minecraft:diamond", "Алмаз", "teal");
    private static final CardScenario CARD_LONG = new CardScenario(
            "card-long-localized", "minecraft:jungle_hanging_sign", "Висячая табличка из тропического дерева", null);
    private static final CardScenario CARD_UNKNOWN = new CardScenario(
            "card-unknown", "minecraft:definitely_not_a_real_item", "", "red");
    private static final List<CardScenario> CARD_SCENARIOS = List.of(CARD_PLATE, CARD_DIAMOND, CARD_LONG, CARD_UNKNOWN);

    private record Env(String id, int width, int height, String locale, int guiScale, boolean optional) {}
    private record CardScenario(String id, String targetId, String targetName, String iconSignal) {}

    private final ClientGameTestContext context;
    private final LocalLibriumBackend api;
    private final LibriumService service;
    private final JsonArray cells = new JsonArray();
    private final JsonArray transitions = new JsonArray();
    private final JsonArray unreachable = new JsonArray();
    private final List<String> failures = new ArrayList<>();
    private final Map<String, String> envFailureReasons = new LinkedHashMap<>();
    private final Map<String, JsonObject> matrixCells = new LinkedHashMap<>();
    private final LiveSnapshot original;
    private final int originalGuiScaleOption;
    private boolean baselineCellsAdded;

    private VisualMatrix(ClientGameTestContext context, LocalLibriumBackend api, LibriumService service) {
        this.context = context;
        this.api = api;
        this.service = service;
        this.original = liveSnapshot(context);
        this.originalGuiScaleOption = context.computeOnClient(client -> client.options.guiScale().get());
    }

    static void run(ClientGameTestContext context, GameEvidence evidence,
                    LocalLibriumBackend api, LibriumService service) {
        VisualMatrix matrix = new VisualMatrix(context, api, service);
        try {
            evidence.check("VISUAL-BASELINE", "Full visual baseline captures the main menu at 854x480", matrix::runBaseline);
            evidence.check("VISUAL-MATRIX", "Full visual matrix covers 854x480, 1280x720, 1920x1080, two real GUI scales, locales and live resize", matrix::runMatrix);
        } finally {
            try {
                matrix.restoreGlobals();
            } catch (Throwable cleanupFailure) {
                matrix.recordFailure("RESTORE", cleanupFailure);
            }
            matrix.writeObservations();
        }
    }

    private void runBaseline() {
        try {
            applyEnvironment(E1);
        } catch (UnreachableException failure) {
            throw new AssertionError("Mandatory baseline environment unavailable: " + failure.getMessage(), failure);
        }
        ensureTitleScreen();
        context.waitTicks(2);
        boolean ok = captureMainCell(E1, "full-854x480-main-menu");
        require(ok, "baseline main menu capture/validation failed; see visual-matrix.json");
    }

    private void runMatrix() {
        try {
            prepareUnlinkedForLinkCells();
            for (Env env : ENVS) {
                try {
                    applyEnvironment(env);
                    ensureTitleScreen();
                    captureLinkExpiredCell(env);
                } catch (UnreachableException unavailable) {
                    recordUnreachable(env, "link-expired", unavailable.getMessage());
                }
            }

            pairAgainThroughUi();

            for (Env env : ENVS) {
                String cellId = cellId("main-title", env.id());
                if (matrixCells.containsKey(cellId)) continue;
                try {
                    applyEnvironment(env);
                    ensureTitleScreen();
                    context.waitTicks(2);
                    captureMainCell(env, "visual-" + env.id() + "-main-title");
                } catch (UnreachableException unavailable) {
                    recordUnreachable(env, "main-title", unavailable.getMessage());
                }
            }

            captureCardGroup(E1, E4);
            captureCardGroup(E2, E3);
            finishAfterCards();
        } catch (RuntimeException | AssertionError failure) {
            recordFailure("MATRIX-FLOW", failure);
        }
        addBaselineCellsIfMissing();
        for (Env env : ENVS) {
            if (!env.optional() && envFailureReasons.containsKey(env.id())) {
                recordFailure("ENV-" + env.id(), envFailureReasons.get(env.id()));
            }
        }
        if (!failures.isEmpty()) {
            throw new AssertionError("Visual matrix failures: " + String.join(" | ", failures));
        }
    }

    private void prepareUnlinkedForLinkCells() {
        ensureTitleScreen();
        context.runOnClient(client -> service.logout());
        context.waitFor(client -> !service.busy && !service.hasStoredSession() && service.nickname.isEmpty(), 400);
        context.waitTicks(2);
        require(!storedTokenPresent(), "logout before link-error matrix must clear the isolated test session");
    }

    private void pairAgainThroughUi() {
        ensureTitleScreen();
        context.waitFor(client -> !service.busy, 200);
        SpeedrunsClientGameTest.pairViaUi(context, api, service);
        context.waitFor(client -> service.hasStoredSession() && service.nickname.equals("TestRunner") && !service.busy, 400);
        require(service.hasStoredSession() && service.nickname.equals("TestRunner"), "re-pairing failed after link-error matrix");
        context.getInput().pressKey(InputConstants.KEY_ESCAPE);
        context.waitForScreen(TitleScreen.class);
        context.waitTicks(2);
    }

    private void captureLinkExpiredCell(Env env) {
        int devicesBefore = api.requests("/mod/auth/device").size();
        clickLabel(context, "Librium Speedruns");
        context.waitForScreen(LibriumScreen.class);
        clickLabel(context, "Привязать аккаунт");
        context.waitForScreen(LinkAccountScreen.class);
        context.waitFor(client -> api.requests("/mod/auth/device").size() == devicesBefore + 1 && !service.code().isEmpty(), 400);
        api.failNext("/mod/auth/token", 410, "EXPIRED");
        clickLabel(context, "Проверить подтверждение");
        context.waitFor(client -> !service.busy && service.code().isEmpty() && service.message.contains("истёк"), 400);
        context.waitFor(client -> {
            SpeedrunsClientGameTest.ButtonInfo button = findButton(client.gui.screen(), "Получить новый код", client);
            return button != null && button.visible() && button.active();
        }, 100);
        context.waitFor(client -> client.gui.overlay() == null, 100);
        context.waitTicks(2);
        takeValidatedCell(env, "link-expired", "visual-" + env.id() + "-link-expired",
                (snapshot, png, checks) -> validateLinkExpired(env, checks));
        context.getInput().pressKey(InputConstants.KEY_ESCAPE);
        context.waitForScreen(LibriumScreen.class);
        context.getInput().pressKey(InputConstants.KEY_ESCAPE);
        context.waitForScreen(TitleScreen.class);
        context.waitTicks(2);
    }

    private boolean captureMainCell(Env env, String screenshotName) {
        String failure = takeValidatedCell(env, "main-title", screenshotName,
                (snapshot, png, checks) -> validateMainScreen(env, checks));
        return failure == null;
    }

    private void captureCardGroup(Env first, Env second) {
        try {
            applyEnvironment(first);
            ensureTitleScreen();
            CardScenario initial = CARD_SCENARIOS.get(0);
            LocalLibriumBackend.Run run = issueRun(initial);
            context.runOnClient(client -> service.fetch());
            context.waitFor(client -> !service.busy && run.id.equals(service.runId()) && initial.targetId().equals(service.targetId()), 400);
            ensureTitleScreen();
            clickLabel(context, "Librium Speedruns");
            context.waitForScreen(LibriumScreen.class);
            clickLabel(context, "Ваше задание");
            context.waitForScreen(RunScreen.class);
            context.waitFor(client -> !service.busy && run.id.equals(service.runId()) && initial.targetId().equals(service.targetId()), 400);
            context.waitTicks(5);
            for (int i = 0; i < CARD_SCENARIOS.size(); i++) {
                CardScenario scenario = CARD_SCENARIOS.get(i);
                if (i > 0) refreshCardOnOpenRunScreen(scenario);
                context.waitTicks(5);
                captureCardCell(first, scenario);
            }

            Object screenBefore = context.computeOnClient(client -> client.gui.screen());
            LiveSnapshot before = liveSnapshot(context);
            try {
                applyEnvironment(second);
                context.waitFor(client -> client.gui.screen() instanceof RunScreen && client.gui.overlay() == null, 100);
                context.waitTicks(2);
                Object screenAfter = context.computeOnClient(client -> client.gui.screen());
                LiveSnapshot after = liveSnapshot(context);
                boolean sameScreen = screenBefore == screenAfter && screenAfter instanceof RunScreen;
                recordTransition(first, second, "RunScreen", sameScreen, before, after);
                require(sameScreen, "RunScreen was not retained across live environment change " + first.id() + " -> " + second.id());
                for (CardScenario scenario : CARD_SCENARIOS) {
                    refreshCardOnOpenRunScreen(scenario);
                    context.waitTicks(5);
                    captureCardCell(second, scenario);
                }
            } catch (UnreachableException unavailable) {
                recordUnreachable(second, CARD_SCENARIOS.stream().map(CardScenario::id).toList(), unavailable.getMessage());
            }
        } catch (UnreachableException unavailable) {
            recordUnreachable(first, CARD_SCENARIOS.stream().map(CardScenario::id).toList(), unavailable.getMessage());
        } finally {
            closeScreenToTitleQuietly();
        }
    }

    private LocalLibriumBackend.Run issueRun(CardScenario scenario) {
        return api.issueModRun(new LocalLibriumBackend.Scenario(SERVER_ADDRESS, scenario.targetId(), scenario.targetName(), "Test Survival", ClientRuntime.minecraftVersion()));
    }

    private void refreshCardOnOpenRunScreen(CardScenario scenario) {
        require(context.computeOnClient(client -> client.gui.screen() instanceof RunScreen), "expected open RunScreen before updating card");
        context.waitFor(client -> !service.busy, 200);
        LocalLibriumBackend.Run run = issueRun(scenario);
        clickLabel(context, "Обновить задание");
        context.waitFor(client -> !service.busy && run.id.equals(service.runId()) && scenario.targetId().equals(service.targetId()), 400);
    }

    private void captureCardCell(Env env, CardScenario scenario) {
        takeValidatedCell(env, scenario.id(), "visual-" + env.id() + "-" + scenario.id(),
                (snapshot, png, checks) -> validateRunCard(env, scenario, png, checks));
    }

    private void finishAfterCards() {
        closeScreenToTitleQuietly();
        api.cancelCurrentRun();
        context.runOnClient(client -> service.fetch());
        context.waitFor(client -> !service.busy && service.runId().isEmpty(), 400);
        try {
            verifyRefreshOnlyConfig();
        } catch (AssertionError invalidConfig) {
            recordFailure("E2E-16-CONFIG", invalidConfig);
        }
    }

    private void verifyRefreshOnlyConfig() {
        Path config = FabricLoader.getInstance().getConfigDir().resolve("librium-speedruns.json");
        require(Files.exists(config), "matrix lost the preserved E2E-16 isolated config");
        try {
            JsonObject root = JsonParser.parseString(Files.readString(config, StandardCharsets.UTF_8)).getAsJsonObject();
            String expectedApi = api.baseUrl();
            String expectedSite = expectedApi.substring(0, expectedApi.length() - "/speedruns".length());
            require(root.keySet().equals(Set.of("site", "api", "refreshToken", "tokenApi")),
                    "matrix changed isolated config keys: " + root.keySet());
            require(expectedSite.equals(root.get("site").getAsJsonPrimitive().getAsString()), "isolated config site changed");
            require(expectedApi.equals(root.get("api").getAsJsonPrimitive().getAsString()), "isolated config api changed");
            require(expectedApi.equals(root.get("tokenApi").getAsJsonPrimitive().getAsString()), "isolated config tokenApi changed");
            require(!root.get("refreshToken").getAsJsonPrimitive().getAsString().isEmpty(),
                    "isolated config lost its refresh token");
        } catch (IOException failure) {
            throw new AssertionError("cannot read isolated test config", failure);
        }
    }

    private void ensureTitleScreen() {
        context.waitFor(client -> client.gui.overlay() == null, 100);
        // Always rebuild the screen so localized labels and Librium title hooks are current after a locale change.
        context.runOnClient(client -> client.gui.setScreen(new TitleScreen()));
        context.waitForScreen(TitleScreen.class);
        context.waitFor(client -> client.gui.overlay() == null, 100);
        context.waitTicks(2);
    }

    private void closeScreenToTitleQuietly() {
        try {
            context.waitFor(client -> client.gui.overlay() == null, 100);
            for (int i = 0; i < 3; i++) {
                Screen screen = context.computeOnClient(client -> client.gui.screen());
                if (screen instanceof TitleScreen) return;
                context.getInput().pressKey(InputConstants.KEY_ESCAPE);
                context.waitTicks(2);
            }
            ensureTitleScreen();
        } catch (RuntimeException | AssertionError ignored) { }
    }

    private void applyEnvironment(Env env) throws UnreachableException {
        if (envFailureReasons.containsKey(env.id())) throw new UnreachableException(envFailureReasons.get(env.id()));
        try {
            ensureLocale(env.locale());
            applyWindowAndScale(env);
        } catch (UnreachableException failure) {
            envFailureReasons.put(env.id(), failure.getMessage());
            throw failure;
        }
    }

    private void ensureLocale(String locale) throws UnreachableException {
        String current = context.computeOnClient(client -> client.getLanguageManager().getSelected());
        if (locale.equals(current)) {
            context.waitFor(client -> client.gui.overlay() == null, 100);
            return;
        }
        boolean available = context.computeOnClient(client -> client.getLanguageManager().getLanguages().containsKey(locale));
        if (!available) throw new UnreachableException("language asset unavailable in this client: " + locale);
        CompletableFuture<Void> reload;
        try {
            reload = context.computeOnClient(client -> {
                client.getLanguageManager().setSelected(locale);
                return client.reloadResourcePacks();
            });
        } catch (RuntimeException failure) {
            throw new UnreachableException("language resource reload could not start for " + locale + ": " + failure.getMessage());
        }
        String expected = "ru_ru".equals(locale) ? "Одиночная игра" : "Singleplayer";
        try {
            context.waitFor(client -> reload.isDone() && client.gui.overlay() == null
                    && locale.equals(client.getLanguageManager().getSelected())
                    && expected.equals(Component.translatable("menu.singleplayer").getString()), 400);
        } catch (AssertionError timeout) {
            String selected = context.computeOnClient(client -> client.getLanguageManager().getSelected());
            throw new UnreachableException("locale resources did not settle for " + locale
                    + " (selected=" + selected + ", reloadDone=" + reload.isDone() + ")");
        }
        context.waitTicks(2);
    }

    private void applyWindowAndScale(Env env) throws UnreachableException {
        try {
            context.runOnClient(client -> {
                // Resize first: the guiScale option clamps to the maximum real scale of the current framebuffer.
                client.getWindow().setWindowed(env.width(), env.height());
                client.options.guiScale().set(env.guiScale());
                client.resizeGui();
            });
            int expectedGuiWidth = (int) Math.ceil(env.width() / (double) env.guiScale());
            int expectedGuiHeight = (int) Math.ceil(env.height() / (double) env.guiScale());
            context.waitFor(client -> {
                Window window = client.getWindow();
                return client.gui.overlay() == null
                        && window.getWidth() == env.width() && window.getHeight() == env.height()
                        && window.getScreenWidth() == env.width() && window.getScreenHeight() == env.height()
                        && window.getGuiScale() == env.guiScale()
                        && window.getGuiScaledWidth() == expectedGuiWidth
                        && window.getGuiScaledHeight() == expectedGuiHeight;
            }, 100);
            context.waitTicks(2);
        } catch (AssertionError timeout) {
            LiveSnapshot actual = liveSnapshot(context);
            throw new UnreachableException("framebuffer/viewport did not reach requested " + env.width() + "x" + env.height()
                    + " guiScale=" + env.guiScale() + "; actual framebuffer=" + actual.framebufferWidth + "x" + actual.framebufferHeight
                    + " screen=" + actual.screenWidth + "x" + actual.screenHeight
                    + " gui=" + actual.guiScaledWidth + "x" + actual.guiScaledHeight + " scale=" + actual.guiScale);
        }
    }

    private void restoreGlobals() {
        try {
            context.runOnClient(client -> {
                client.getWindow().setWindowed(original.framebufferWidth, original.framebufferHeight);
                client.options.guiScale().set(originalGuiScaleOption);
                client.resizeGui();
            });
            if (!original.locale.equals(context.computeOnClient(client -> client.getLanguageManager().getSelected()))) {
                ensureLocale(original.locale);
            }
            context.waitFor(client -> client.gui.overlay() == null, 100);
            ensureTitleScreen();
            context.waitTicks(2);
        } catch (UnreachableException unreachable) {
            System.err.println("Visual matrix global settings restore note: " + unreachable.getMessage());
        } catch (RuntimeException failure) {
            System.err.println("Visual matrix global settings restore failed: " + failure);
        }
    }

    private String takeValidatedCell(Env env, String scenario, String screenshotName, Validator validator) {
        LiveSnapshot snapshot = liveSnapshot(context);
        String cellId = cellId(scenario, env.id());
        JsonObject cell = new JsonObject();
        cell.addProperty("cellId", cellId);
        cell.addProperty("kind", "matrix");
        cell.addProperty("scenario", scenario);
        cell.addProperty("env", env.id());
        cell.addProperty("requestedFramebuffer", env.width() + "x" + env.height());
        cell.addProperty("requestedGuiScale", env.guiScale());
        cell.addProperty("requestedLocale", env.locale());
        addSnapshot(cell, snapshot);
        JsonObject checks = new JsonObject();
        String failureMessage = null;
        Path screenshotPath = null;
        try {
            require(snapshot.framebufferWidth == env.width() && snapshot.framebufferHeight == env.height()
                            && snapshot.guiScale == env.guiScale() && env.locale().equals(snapshot.locale),
                    "actual environment differs from requested: " + snapshot);
            screenshotPath = context.takeScreenshot(screenshotName);
            require(Files.exists(screenshotPath), "screenshot was not written: " + screenshotPath);
            long bytes = Files.size(screenshotPath);
            require(bytes > 0, "screenshot is empty: " + screenshotPath);
            int[] pngSize;
            try (NativeImage image = NativeImage.read(Files.readAllBytes(screenshotPath))) {
                pngSize = new int[] {image.getWidth(), image.getHeight()};
            }
            require(pngSize[0] == snapshot.framebufferWidth && pngSize[1] == snapshot.framebufferHeight,
                    "PNG size " + pngSize[0] + "x" + pngSize[1] + " differs from actual framebuffer "
                            + snapshot.framebufferWidth + "x" + snapshot.framebufferHeight);
            checks.addProperty("pngWidth", pngSize[0]);
            checks.addProperty("pngHeight", pngSize[1]);
            checks.addProperty("pngBytes", bytes);
            checks.addProperty("pngMatchesFramebuffer", true);
            cell.addProperty("screenshot", "screenshots/" + screenshotPath.getFileName());
            validator.validate(snapshot, screenshotPath, checks);
            checks.addProperty("passed", true);
        } catch (Throwable failure) {
            failureMessage = failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
            checks.addProperty("passed", false);
            checks.addProperty("failure", failureMessage);
            if (screenshotPath != null && Files.exists(screenshotPath)) {
                try {
                    Path red = screenshotPath.resolveSibling("red-" + screenshotPath.getFileName());
                    Files.copy(screenshotPath, red, StandardCopyOption.REPLACE_EXISTING);
                    cell.addProperty("redScreenshot", "screenshots/" + red.getFileName());
                } catch (IOException copyFailure) {
                    checks.addProperty("redCopyFailure", copyFailure.toString());
                }
            }
        }
        cell.addProperty("status", failureMessage == null ? "PASSED" : "FAILED");
        if (failureMessage != null) {
            cell.addProperty("failure", failureMessage);
            recordFailure(cellId, failureMessage);
        }
        cell.add("checks", checks);
        cells.add(cell);
        matrixCells.put(cellId, cell);
        return failureMessage;
    }

    private void validateMainScreen(Env env, JsonObject checks) {
        context.computeOnClient(client -> {
            require(client.gui.screen() instanceof TitleScreen, "expected real TitleScreen, was " + screenName(client));
            int guiWidth = client.getWindow().getGuiScaledWidth();
            int guiHeight = client.getWindow().getGuiScaledHeight();
            String expectedSingle = "ru_ru".equals(env.locale()) ? "Одиночная игра" : "Singleplayer";
            String single = Component.translatable("menu.singleplayer").getString();
            require(expectedSingle.equals(single), "locale translation did not switch to " + env.locale() + ": " + single);
            JsonArray buttons = new JsonArray();
            collectButton(buttons, client, "Librium Speedruns", true, true, guiWidth, guiHeight);
            collectButton(buttons, client, single, true, true, guiWidth, guiHeight);
            collectButton(buttons, client, Component.translatable("menu.multiplayer").getString(), true, true, guiWidth, guiHeight);
            collectButton(buttons, client, Component.translatable("menu.options").getString(), true, true, guiWidth, guiHeight);
            collectButton(buttons, client, Component.translatable("menu.quit").getString(), true, true, guiWidth, guiHeight);
            SpeedrunsClientGameTest.ButtonInfo entry = findButton(client.gui.screen(), "Librium Speedruns", client);
            require(entry != null && entry.width() >= client.font.width("Librium Speedruns") + 44,
                    "Librium title entry has no room for its icon");
            checks.add("buttons", buttons);
            checks.addProperty("localeTranslation", single);
            checks.addProperty("libriumIconSpace", true);
            checks.addProperty("mandatoryButtonsInsideViewport", true);
            return null;
        });
    }

    private void validateLinkExpired(Env env, JsonObject checks) {
        context.computeOnClient(client -> {
            require(client.gui.screen() instanceof LinkAccountScreen, "expected LinkAccountScreen, was " + screenName(client));
            require(!service.hasStoredSession() && service.nickname.isEmpty(), "expired link must not bind a session");
            require(service.message.contains("истёк"), "expired link error title missing: " + service.message);
            require(service.code().isEmpty(), "expired link still exposes a code");
            int guiWidth = client.getWindow().getGuiScaledWidth();
            int guiHeight = client.getWindow().getGuiScaledHeight();
            JsonArray buttons = new JsonArray();
            collectButton(buttons, client, "Открыть страницу привязки", false, true, guiWidth, guiHeight);
            collectButton(buttons, client, "Скопировать код", false, true, guiWidth, guiHeight);
            collectButton(buttons, client, "Получить новый код", true, true, guiWidth, guiHeight);
            collectButton(buttons, client, "Проверить подтверждение", false, true, guiWidth, guiHeight);
            collectButton(buttons, client, Component.translatable("gui.back").getString(), true, true, guiWidth, guiHeight);
            int y = Math.min(guiHeight / 2, guiHeight - 134);
            JsonArray text = new JsonArray();
            collectText(text, client, "title", "Привязка аккаунта", guiWidth - 12, Math.max(8, y - 76));
            collectText(text, client, "instruction1", "Перейдите на сайт и привяжите аккаунт", guiWidth - 12, y - 58);
            collectText(text, client, "instruction2", "Введите одноразовый код и подтвердите его:", guiWidth - 12, y - 45);
            collectText(text, client, "codeState", "Код не получен", guiWidth - 12, y - 27);
            collectText(text, client, "site", service.site + "/speedruns/connect", guiWidth - 12, y - 14);
            collectText(text, client, "message", service.message, guiWidth - 12, guiHeight - 15);
            checks.add("buttons", buttons);
            checks.add("text", text);
            checks.addProperty("errorTitleVisible", true);
            checks.addProperty("noStoredSession", true);
            checks.addProperty("mandatoryButtonsInsideViewport", true);
            return null;
        });
    }

    private void validateRunCard(Env env, CardScenario scenario, Path png, JsonObject checks) {
        context.computeOnClient(client -> {
            require(client.gui.screen() instanceof RunScreen, "expected RunScreen, was " + screenName(client));
            require(service.runSnapshot().hasRun(), "RunScreen has no loaded assignment");
            require(scenario.targetId().equals(service.targetId()), "assignment target mismatch: "
                    + service.targetId() + " != " + scenario.targetId());
            int guiWidth = client.getWindow().getGuiScaledWidth();
            int guiHeight = client.getWindow().getGuiScaledHeight();
            int top = Math.max(8, Math.min(guiHeight / 2 - 116, guiHeight - 236));
            require(top >= 0 && top + 232 <= guiHeight, "RunScreen vertical layout exceeds viewport: top=" + top + " h=" + guiHeight);
            JsonArray buttons = new JsonArray();
            collectButton(buttons, client, "Начать и подключиться", true, true, guiWidth, guiHeight);
            collectButton(buttons, client, "Получить задание", true, true, guiWidth, guiHeight);
            collectButton(buttons, client, "Обновить задание", true, true, guiWidth, guiHeight);
            collectButton(buttons, client, "Сбросить", false, true, guiWidth, guiHeight);
            collectButton(buttons, client, Component.translatable("gui.back").getString(), true, true, guiWidth, guiHeight);
            String displayName = TargetItem.name(service.targetId(), service.targetName(), service.version()).getString();
            require(!displayName.isBlank(), "target name is empty");
            if ("card-diamond".equals(scenario.id())) {
                String expected = "ru_ru".equals(env.locale()) ? "Алмаз" : "Diamond";
                require(expected.equals(displayName), "localized diamond name mismatch: " + displayName + " != " + expected);
            }
            if ("card-unknown".equals(scenario.id())) {
                require(displayName.contains("definitely_not_a_real_item"), "unknown target id fallback missing: " + displayName);
            }
            boolean missingItem = TargetItem.resolve(service.targetId(), service.version()) == Items.AIR;
            String status = missingItem
                    ? "Предмет отсутствует в этой версии Minecraft"
                    : "Смерть или отмена сбрасывают попытку";
            JsonArray text = new JsonArray();
            collectText(text, client, "title", "Ваше задание", guiWidth - 12, top);
            collectText(text, client, "goal", "Цель: получить предмет", guiWidth - 12, top + 78);
            collectText(text, client, "targetName", displayName, guiWidth - 12, top + 111);
            collectText(text, client, "status", status, guiWidth - 12, top + 124);
            int left = guiWidth / 2 - 110;
            require(left >= 0 && left + 220 <= guiWidth, "RunScreen card panel exceeds viewport");
            checks.add("buttons", buttons);
            checks.add("text", text);
            checks.addProperty("targetDisplayName", displayName);
            checks.addProperty("locale", env.locale());
            checks.addProperty("titleReadable", true);
            checks.addProperty("goalReadable", true);
            checks.addProperty("mandatoryButtonsInsideViewport", true);
            if (scenario.iconSignal() != null) {
                IconPixels pixels = classifyIcon(client, png);
                checks.add("iconPixels", pixels.toJson());
                boolean matched = switch (scenario.iconSignal()) {
                    case "lightNeutral" -> pixels.lightNeutral() >= ICON_PIXEL_THRESHOLD;
                    case "teal" -> pixels.teal() >= ICON_PIXEL_THRESHOLD;
                    case "red" -> pixels.red() >= ICON_PIXEL_THRESHOLD;
                    default -> false;
                };
                require(matched, "target icon positive colour signature missing for " + scenario.id()
                        + " expected=" + scenario.iconSignal() + " pixels=" + pixels);
                checks.addProperty("iconSignatureMatched", true);
            }
            return null;
        });
    }

    private void collectButton(JsonArray array, Minecraft client, String label, boolean requireActive, boolean requireVisible,
                               int guiWidth, int guiHeight) {
        SpeedrunsClientGameTest.ButtonInfo button = findButton(client.gui.screen(), label, client);
        require(button != null, "missing required button: " + label);
        require(!requireVisible || button.visible(), "required button is not visible: " + label);
        require(!requireActive || button.active(), "required button is not active: " + label);
        boolean inside = button.x() >= 0 && button.y() >= 0
                && button.x() + button.width() <= guiWidth && button.y() + button.height() <= guiHeight;
        require(inside, "required button is outside viewport: " + label + " bounds="
                + button.x() + "," + button.y() + "," + button.width() + "x" + button.height()
                + " viewport=" + guiWidth + "x" + guiHeight);
        JsonObject item = new JsonObject();
        item.addProperty("label", label);
        item.addProperty("x", button.x());
        item.addProperty("y", button.y());
        item.addProperty("width", button.width());
        item.addProperty("height", button.height());
        item.addProperty("visible", button.visible());
        item.addProperty("active", button.active());
        item.addProperty("insideViewport", true);
        array.add(item);
    }

    private void collectText(JsonArray array, Minecraft client, String name, String text, int maxWidth, int y) {
        int width = client.font.width(text);
        int guiHeight = client.getWindow().getGuiScaledHeight();
        boolean fits = width <= maxWidth;
        require(!text.isBlank(), "required text is empty: " + name);
        require(fits, "text does not fit viewport: " + name + " width=" + width + " max=" + maxWidth + " text=" + text);
        require(y >= 0 && y + 9 <= guiHeight, "text is outside viewport vertically: " + name + " y=" + y + " guiHeight=" + guiHeight);
        JsonObject item = new JsonObject();
        item.addProperty("name", name);
        item.addProperty("text", text);
        item.addProperty("width", width);
        item.addProperty("maxWidth", maxWidth);
        item.addProperty("fits", true);
        item.addProperty("y", y);
        array.add(item);
    }

    private void recordTransition(Env from, Env to, String expectedScreen, boolean sameScreen,
                                  LiveSnapshot before, LiveSnapshot after) {
        JsonObject item = new JsonObject();
        item.addProperty("fromEnv", from.id());
        item.addProperty("toEnv", to.id());
        item.addProperty("screen", expectedScreen);
        item.addProperty("sameScreenInstance", sameScreen);
        item.addProperty("fromFramebuffer", before.framebufferWidth + "x" + before.framebufferHeight);
        item.addProperty("toFramebuffer", after.framebufferWidth + "x" + after.framebufferHeight);
        item.addProperty("fromGuiScale", before.guiScale);
        item.addProperty("toGuiScale", after.guiScale);
        item.addProperty("fromGui", before.guiScaledWidth + "x" + before.guiScaledHeight);
        item.addProperty("toGui", after.guiScaledWidth + "x" + after.guiScaledHeight);
        item.addProperty("fromLocale", before.locale);
        item.addProperty("toLocale", after.locale);
        transitions.add(item);
    }

    private void recordUnreachable(Env env, String scenario, String reason) {
        recordUnreachable(env, List.of(scenario), reason);
    }

    private void recordUnreachable(Env env, List<String> scenarios, String reason) {
        for (String scenario : scenarios) {
            String cellId = cellId(scenario, env.id());
            if (matrixCells.containsKey(cellId)) continue;
            JsonObject cell = new JsonObject();
            cell.addProperty("cellId", cellId);
            cell.addProperty("kind", "matrix");
            cell.addProperty("scenario", scenario);
            cell.addProperty("env", env.id());
            cell.addProperty("requestedFramebuffer", env.width() + "x" + env.height());
            cell.addProperty("requestedGuiScale", env.guiScale());
            cell.addProperty("requestedLocale", env.locale());
            cell.addProperty("status", "UNREACHABLE");
            cell.addProperty("reason", reason);
            cells.add(cell);
            matrixCells.put(cellId, cell);
            JsonObject unavailable = new JsonObject();
            unavailable.addProperty("env", env.id());
            unavailable.addProperty("scenario", scenario);
            unavailable.addProperty("reason", reason);
            unreachable.add(unavailable);
        }
    }

    private void recordFailure(String id, Throwable failure) {
        String message = failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
        recordFailure(id, message);
    }

    private void recordFailure(String id, String message) {
        String entry = id + ": " + message;
        if (!failures.contains(entry)) failures.add(entry);
    }

    private static String cellId(String scenario, String envId) {
        return scenario + "@" + envId;
    }

    private static String screenName(Minecraft client) {
        return client.gui.screen() == null ? "null" : client.gui.screen().getClass().getSimpleName();
    }

    static void recordBaseline(ClientGameTestContext context, String screenshotName) {
        try {
            LiveSnapshot snapshot = liveSnapshot(context);
            snapshot.screenshotName = screenshotName;
            BASELINE_SNAPSHOTS.put(screenshotName, snapshot);
        } catch (RuntimeException ignored) { }
    }

    private void addBaselineCellsIfMissing() {
        if (baselineCellsAdded) return;
        baselineCellsAdded = true;
        Path screenshots = FabricLoader.getInstance().getGameDir().resolve("screenshots");
        for (Map.Entry<String, LiveSnapshot> entry : BASELINE_SNAPSHOTS.entrySet()) {
            String screenshotName = entry.getKey();
            if (!BASELINE_SCENARIOS.containsKey(screenshotName)) continue;
            LiveSnapshot snapshot = entry.getValue();
            String scenario = BASELINE_SCENARIOS.get(screenshotName);
            String envId = snapshot.framebufferWidth + "x" + snapshot.framebufferHeight + "-"
                    + snapshot.locale + "-gui" + snapshot.guiScale;
            String cellId = cellId(scenario, envId);
            JsonObject cell = new JsonObject();
            cell.addProperty("cellId", cellId);
            cell.addProperty("kind", "baseline-e2e");
            cell.addProperty("scenario", scenario);
            cell.addProperty("env", envId);
            cell.addProperty("sourceScreenshotName", screenshotName);
            addSnapshot(cell, snapshot);
            JsonObject checks = new JsonObject();
            Path png = findScreenshot(screenshots, screenshotName);
            String failure = null;
            if (png == null || !Files.exists(png)) {
                failure = "real E2E baseline PNG not found: " + screenshotName;
            } else {
                try {
                    int[] size;
                    try (NativeImage image = NativeImage.read(Files.readAllBytes(png))) {
                        size = new int[] {image.getWidth(), image.getHeight()};
                    }
                    require(size[0] == snapshot.framebufferWidth && size[1] == snapshot.framebufferHeight,
                            "baseline PNG size " + size[0] + "x" + size[1] + " differs from actual framebuffer "
                                    + snapshot.framebufferWidth + "x" + snapshot.framebufferHeight);
                    checks.addProperty("pngWidth", size[0]);
                    checks.addProperty("pngHeight", size[1]);
                    checks.addProperty("pngMatchesFramebuffer", true);
                    cell.addProperty("screenshot", "screenshots/" + png.getFileName());
                    checks.addProperty("passed", true);
                } catch (IOException | RuntimeException failureObject) {
                    failure = failureObject.getMessage() == null ? failureObject.getClass().getSimpleName() : failureObject.getMessage();
                }
            }
            if (failure != null) {
                checks.addProperty("passed", false);
                checks.addProperty("failure", failure);
                cell.addProperty("status", "FAILED");
                cell.addProperty("failure", failure);
                recordFailure(cellId, failure);
            } else {
                cell.addProperty("status", "PASSED");
            }
            cell.add("checks", checks);
            cells.add(cell);
        }
    }

    private static Path findScreenshot(Path screenshots, String name) {
        if (!Files.isDirectory(screenshots)) return null;
        try (Stream<Path> stream = Files.list(screenshots)) {
            return stream.filter(path -> path.getFileName().toString().endsWith("_" + name + ".png"))
                    .findFirst().orElse(null);
        } catch (IOException failure) {
            return null;
        }
    }

    private void writeObservations() {
        addBaselineCellsIfMissing();
        JsonObject root = new JsonObject();
        root.addProperty("suite", System.getProperty("speedruns.test.suite", "full"));
        root.addProperty("generatedAt", Instant.now().toString());
        root.addProperty("minecraftVersion", ClientRuntime.minecraftVersion());
        root.addProperty("modVersion", ClientRuntime.speedrunsModVersion());
        root.add("runtime", ClientRuntime.snapshot());
        root.addProperty("apiLoopback", api.baseUrl());
        root.addProperty("productionApiUsed", false);
        root.addProperty("backgroundPixelComparisonUsed", false);
        JsonArray environmentArray = new JsonArray();
        for (Env env : ENVS) {
            JsonObject item = new JsonObject();
            item.addProperty("id", env.id());
            item.addProperty("requestedWidth", env.width());
            item.addProperty("requestedHeight", env.height());
            item.addProperty("requestedLocale", env.locale());
            item.addProperty("requestedGuiScale", env.guiScale());
            item.addProperty("optional", env.optional());
            if (envFailureReasons.containsKey(env.id())) item.addProperty("unreachableReason", envFailureReasons.get(env.id()));
            environmentArray.add(item);
        }
        root.add("environments", environmentArray);
        JsonArray scenarios = new JsonArray();
        List<String> scenarioIds = new ArrayList<>(List.of("main-title", "link-expired"));
        for (CardScenario card : CARD_SCENARIOS) scenarioIds.add(card.id());
        for (String scenario : scenarioIds) {
            JsonObject row = new JsonObject();
            row.addProperty("id", scenario);
            JsonObject rowCells = new JsonObject();
            for (Env env : ENVS) {
                JsonObject cell = matrixCells.get(cellId(scenario, env.id()));
                if (cell != null) rowCells.add(env.id(), cell);
            }
            row.add("cells", rowCells);
            scenarios.add(row);
        }
        root.add("matrix", scenarios);
        root.add("cells", cells);
        root.add("liveTransitions", transitions);
        root.add("unreachable", unreachable);
        JsonArray failureArray = new JsonArray();
        for (String failure : failures) failureArray.add(failure);
        root.add("failures", failureArray);
        root.addProperty("completed", failures.isEmpty());
        try {
            Path artifact = Path.of(System.getProperty("speedruns.test.artifactDir", "build/ci/client-metadata"))
                    .resolve("visual-matrix.json");
            Files.createDirectories(artifact.getParent());
            Files.writeString(artifact, new GsonBuilder().setPrettyPrinting().create().toJson(root), StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException failure) {
            System.err.println("Failed to write visual matrix observations: " + failure);
        }
    }

    private static void addSnapshot(JsonObject target, LiveSnapshot snapshot) {
        target.addProperty("framebufferWidth", snapshot.framebufferWidth);
        target.addProperty("framebufferHeight", snapshot.framebufferHeight);
        target.addProperty("screenWidth", snapshot.screenWidth);
        target.addProperty("screenHeight", snapshot.screenHeight);
        target.addProperty("guiScaledWidth", snapshot.guiScaledWidth);
        target.addProperty("guiScaledHeight", snapshot.guiScaledHeight);
        target.addProperty("guiScale", snapshot.guiScale);
        target.addProperty("locale", snapshot.locale);
        target.addProperty("screenClass", snapshot.screenClass);
    }

    private static LiveSnapshot liveSnapshot(ClientGameTestContext context) {
        return context.computeOnClient(client -> {
            Window window = client.getWindow();
            LiveSnapshot snapshot = new LiveSnapshot();
            snapshot.framebufferWidth = window.getWidth();
            snapshot.framebufferHeight = window.getHeight();
            snapshot.screenWidth = window.getScreenWidth();
            snapshot.screenHeight = window.getScreenHeight();
            snapshot.guiScaledWidth = window.getGuiScaledWidth();
            snapshot.guiScaledHeight = window.getGuiScaledHeight();
            snapshot.guiScale = window.getGuiScale();
            snapshot.locale = client.getLanguageManager().getSelected();
            snapshot.screenClass = screenName(client);
            return snapshot;
        });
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
        JsonObject toJson() {
            JsonObject object = new JsonObject();
            object.addProperty("lightNeutral", lightNeutral);
            object.addProperty("teal", teal);
            object.addProperty("red", red);
            return object;
        }
    }

    private static final class LiveSnapshot {
        int framebufferWidth;
        int framebufferHeight;
        int screenWidth;
        int screenHeight;
        int guiScaledWidth;
        int guiScaledHeight;
        int guiScale;
        String locale;
        String screenClass;
        String screenshotName;

        @Override public String toString() {
            return framebufferWidth + "x" + framebufferHeight + "/" + screenWidth + "x" + screenHeight
                    + " gui=" + guiScaledWidth + "x" + guiScaledHeight + " scale=" + guiScale + " locale=" + locale;
        }
    }

    private static final class UnreachableException extends Exception {
        UnreachableException(String message) { super(message); }
    }

    @FunctionalInterface
    private interface Validator {
        void validate(LiveSnapshot snapshot, Path png, JsonObject checks) throws Exception;
    }

    @SuppressWarnings("unchecked")
    private static <K, V> Map<K, V> linkedMapOf(Object... pairs) {
        Map<K, V> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) map.put((K) pairs[i], (V) pairs[i + 1]);
        return map;
    }
}
