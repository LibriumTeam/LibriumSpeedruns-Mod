package com.libriumteam.speedruns_mod.testprofile;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.libriumteam.speedruns_mod.LibriumForgeMod;
import com.libriumteam.speedruns_mod.LibriumVersion;
import com.libriumteam.speedruns_mod.RunStateOwner;
import com.libriumteam.speedruns_mod.client.LibriumService;
import com.libriumteam.speedruns_mod.client.forge.ForgeGameplayAdapter;
import com.libriumteam.speedruns_mod.client.forge.ForgeLibriumScreen;
import com.libriumteam.speedruns_mod.client.forge.ForgeRunScreen;
import com.libriumteam.speedruns_mod.client.forge.ForgeTargetItem;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import javax.imageio.ImageIO;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiDisconnected;
import net.minecraft.client.gui.GuiGameOver;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ScreenShotHelper;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.client.GuiModList;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** Test-only real-client UI and gameplay observation for Forge 1.12.2 slice 2. */
@Mod(modid = "speedruns-test-profile", name = "Librium Test Profile Driver", version = "1.0.0",
        clientSideOnly = true, acceptableRemoteVersions = "*")
public final class ForgeUiObservationDriver {
    private static final Logger LOGGER = LogManager.getLogger("speedruns-test-profile");
    private static final String GRASS = "minecraft:grass";
    private static final String SERVER_ADDRESS = "127.0.0.1:25575";

    private RealtimeProfileDriver realtimeDriver;
    private TestProfileFixture fixture;
    private Path artifactDir;
    private Path runDir;
    private Path serverJar;
    private final JsonObject observations = new JsonObject();
    private int phase;
    private int waitTicks;
    private int phaseTicks;
    private int sub;
    private boolean clickedLinkCode;
    private boolean clickedLinkedDone;
    private String mainMenuScreenshot;
    private String menuScreenshot;
    private String linkScreenshot;
    private String linkedScreenshot;
    private String cardScreenshot;
    private String modsConfigScreenshot;
    private boolean modsConfigChecked;
    private ForgeTestServer server;
    private String firstRunId = "";
    private String pauseRunId = "";
    private String resetRunId = "";
    private long frozenElapsed = -1;
    private long frozenBackendElapsed = -1;
    private long firstElapsed = -1;
    private int heartbeatStartCount;
    private int emptyFetchBefore;
    private long finishRevisionBefore = -1;

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        try {
            String mode = System.getProperty("speedruns.test.mode", "gameplay").trim();
            if (!mode.isEmpty() && !"gameplay".equals(mode)) {
                if (!"realtime".equals(mode) && !"realtime-seed".equals(mode) && !"realtime-restore".equals(mode)) {
                    throw new IllegalArgumentException("Unknown Forge test profile mode: " + mode);
                }
                realtimeDriver = new RealtimeProfileDriver(mode);
                realtimeDriver.initialize(event);
                MinecraftForge.EVENT_BUS.register(this);
                return;
            }
            fixture = new TestProfileFixture();
            Minecraft mc = Minecraft.getMinecraft();
            if (mc == null) throw new IllegalStateException("Minecraft instance is unavailable during preInit");
            runDir = Paths.get(requiredProperty("speedruns.test.expectedGameDir")).toAbsolutePath().normalize();
            if (!samePath(runDir, mc.mcDataDir.toPath())) {
                throw new IllegalStateException("Actual game directory differs from expected: " + mc.mcDataDir + " vs " + runDir);
            }
            File config = new File(event.getModConfigurationDirectory(), "librium-speedruns.json");
            if (config.exists()) {
                JsonObject existing = parseObject(new String(Files.readAllBytes(config.toPath()), StandardCharsets.UTF_8));
                String refresh = string(existing, "refreshToken");
                if (!refresh.isEmpty()) throw new IllegalStateException("Fresh isolated test session is required");
            }
            verifyServerSetup();
            if (config.getParentFile() != null) config.getParentFile().mkdirs();
            Files.write(config.toPath(), fixture.configJson().getBytes(StandardCharsets.UTF_8));
            artifactDir = Paths.get(System.getProperty("speedruns.test.artifactDir",
                    new File(event.getModConfigurationDirectory().getParentFile(), "test-profile-metadata").getAbsolutePath()));
            Files.createDirectories(artifactDir);
            observations.addProperty("fixturePort", fixture.port());
            observations.addProperty("fixtureLoopback", true);
            observations.addProperty("configWritten", config.getAbsolutePath());
            observations.addProperty("expectedGameDir", runDir.toString());
            observations.addProperty("actualGameDir", mc.mcDataDir.getAbsolutePath());
            observations.addProperty("runDirVerifiedBeforeClicks", true);
            observations.addProperty("freshSessionBeforeLogin", true);
            observations.addProperty("serverJar", serverJar.toString());
            observations.addProperty("serverJarSha1Verified", true);
            LOGGER.info("Forge test profile fixture started on 127.0.0.1:{}", fixture.port());
            MinecraftForge.EVENT_BUS.register(this);
        } catch (Throwable failure) {
            if (fixture != null) fixture.close();
            throw new IllegalStateException("Cannot initialize the isolated Forge test profile", failure);
        }
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || event.type != TickEvent.Type.CLIENT) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null) return;
        if (realtimeDriver != null) {
            if (realtimeDriver.finished()) return;
            try {
                realtimeDriver.tick(mc);
            } catch (Throwable failure) {
                realtimeDriver.fail(failure);
            }
            return;
        }
        if (phase == 99) return;
        try {
            phaseTicks++;
            if (phaseTicks > phaseTimeout(phase)) {
                throw new IllegalStateException("Timed out in phase " + phase + " (sub=" + sub + ")");
            }
            LibriumService service = LibriumService.INSTANCE;
            if (phase == 0) {
                phaseMainMenu(mc, service);
            } else if (phase == 1) {
                phaseLibriumMenu(mc, service);
            } else if (phase == 2) {
                phaseLinkAccount(mc, service);
            } else if (phase == 3) {
                phaseAccountLinked(mc, service);
            } else if (phase == 4) {
                phaseOpenAssignment(mc, service);
            } else if (phase == 5) {
                phaseEmptyAssignmentPolling(mc, service);
            } else if (phase == 6) {
                phaseAssignmentCard(mc, service);
            } else if (phase == 7) {
                phaseStartServerAndJoin(mc, service);
            } else if (phase == 8) {
                phaseHudTimer(mc, service);
            } else if (phase == 9) {
                phaseNegativeItems(mc, service);
            } else if (phase == 10) {
                phaseHeartbeat(mc, service);
            } else if (phase == 11) {
                phaseDisconnectPause(mc, service);
            } else if (phase == 12) {
                phaseReconnect(mc, service);
            } else if (phase == 13) {
                phaseDeathReset(mc, service);
            } else if (phase == 14) {
                phaseRespawnStart(mc, service);
            } else if (phase == 15) {
                phaseFinish(mc, service);
            } else if (phase == 16) {
                phaseFinishStable(mc, service);
            }
        } catch (Throwable failure) {
            LOGGER.error("Test profile observation failed in phase " + phase, failure);
            observations.addProperty("profileError", String.valueOf(failure));
            finish(mc);
        }
    }

    private void phaseMainMenu(Minecraft mc, LibriumService service) throws Exception {
        if (sub == 1) {
            if (!(mc.currentScreen instanceof GuiModList)) return;
            if (waitTicks(10)) return;
            GuiModList modsScreen = (GuiModList) mc.currentScreen;
            Object rawMods = readField(modsScreen, "mods");
            require(rawMods instanceof List, "Forge Mods list is unavailable");
            List<?> mods = (List<?>) rawMods;
            int speedrunsIndex = -1;
            for (int index = 0; index < mods.size(); index++) {
                Object candidate = mods.get(index);
                if (candidate instanceof ModContainer
                        && "speedruns-mod".equals(((ModContainer) candidate).getModId())) {
                    speedrunsIndex = index;
                    break;
                }
            }
            require(speedrunsIndex >= 0, "Librium Speedruns is missing from the standard Forge Mods list");
            modsScreen.selectModIndex(speedrunsIndex);
            GuiButton config = findButton(modsScreen, "Config");
            require(config != null && config.visible && config.enabled,
                    "standard Forge Mods Config button is missing or disabled");
            observations.addProperty("modsConfigButtonPresent", true);
            observations.addProperty("modsListEntryPresent", true);
            modsConfigScreenshot = capture(mc, "00-mods-config-button.png");
            click(modsScreen, config);
            sub = 2;
            waitTicks = 0;
            phaseTicks = 0;
            return;
        }
        if (sub == 2) {
            if (!(mc.currentScreen instanceof ForgeLibriumScreen)) return;
            if (waitTicks(8)) return;
            observations.addProperty("modsConfigEntryOpened", true);
            observations.addProperty("modsConfigScreenClass", mc.currentScreen.getClass().getName());
            modsConfigChecked = true;
            mc.displayGuiScreen(new GuiMainMenu());
            sub = 0;
            waitTicks = 0;
            phaseTicks = 0;
            return;
        }
        if (!(mc.currentScreen instanceof GuiMainMenu)) return;
        GuiButton entry = findButton(mc.currentScreen, "Librium Speedruns");
        if (entry == null) return;
        if (waitTicks(12)) return;
        String fixtureSite = "http://127.0.0.1:" + fixture.port();
        String fixtureApi = fixtureSite + "/speedruns";
        require(fixtureSite.equals(service.site), "effective site is not the isolated fixture");
        require(fixtureApi.equals(service.api), "effective API is not the isolated fixture");
        require(!service.hasStoredSession(), "initial session must be empty");
        require("".equals(String.valueOf(readField(service, "tokenApi"))), "initial tokenApi must be empty");
        verifyConfigOnDisk(fixtureSite, fixtureApi);
        writeField(service, "verificationBrowser", (LibriumService.UriBrowser) uri -> { });
        ScaledResolution resolution = new ScaledResolution(mc);
        require(mc.displayWidth == 854 && mc.displayHeight == 480,
                "expected 854x480 window, got " + mc.displayWidth + "x" + mc.displayHeight);
        require(resolution.getScaleFactor() == 2 && resolution.getScaledWidth() == 427
                && resolution.getScaledHeight() == 240, "expected GUI scale 2 / 427x240, got "
                + resolution.getScaleFactor() + " / " + resolution.getScaledWidth() + "x" + resolution.getScaledHeight());
        observations.addProperty("effectiveLoopbackVerified", true);
        observations.addProperty("freshSessionVerified", true);
        observations.addProperty("verificationBrowserSuppressed", true);
        observations.addProperty("displayWidth", mc.displayWidth);
        observations.addProperty("displayHeight", mc.displayHeight);
        observations.addProperty("guiScale", resolution.getScaleFactor());
        observations.addProperty("guiWidth", resolution.getScaledWidth());
        observations.addProperty("guiHeight", resolution.getScaledHeight());
        observations.addProperty("mainMenuClass", mc.currentScreen.getClass().getName());
        observations.addProperty("mainMenuButtonPresent", true);
        observations.addProperty("mainMenuButtonVisible", entry.visible);
        observations.addProperty("mainMenuButtonEnabled", entry.enabled);
        observations.addProperty("mainMenuButtonInsideViewport",
                entry.x >= 0 && entry.y >= 0 && entry.x + entry.width <= mc.currentScreen.width
                        && entry.y + entry.height <= mc.currentScreen.height);
        mainMenuScreenshot = capture(mc, "01-main-menu.png");
        if (!modsConfigChecked) {
            mc.displayGuiScreen(new GuiModList(mc.currentScreen));
            sub = 1;
            waitTicks = 0;
            phaseTicks = 0;
            return;
        }
        click(mc.currentScreen, entry);
        setPhase(1);
    }

    private void phaseLibriumMenu(Minecraft mc, LibriumService service) throws Exception {
        if (!screenClassEndsWith(mc, "ForgeLibriumScreen")) return;
        if (waitTicks(12)) return;
        observations.addProperty("libriumScreenOpened", true);
        menuScreenshot = capture(mc, "02-librium-menu.png");
        GuiButton link = findButton(mc.currentScreen, "Привязать аккаунт");
        observations.addProperty("linkAccountButtonPresent", link != null && link.enabled);
        require(link != null && link.enabled, "link account button is missing");
        click(mc.currentScreen, link);
        setPhase(2);
    }

    private void phaseLinkAccount(Minecraft mc, LibriumService service) throws Exception {
        if (!screenClassEndsWith(mc, "ForgeLinkAccountScreen")) return;
        String code = service.code();
        if (code.isEmpty()) return;
        if (waitTicks(12)) return;
        observations.addProperty("linkScreenOpened", true);
        observations.addProperty("deviceCodeDisplayed", code);
        observations.addProperty("deviceCodeMatchesFixture", code.equals(fixture.latestUserCode()));
        linkScreenshot = capture(mc, "03-link-account.png");
        fixture.approve();
        GuiButton confirm = findButton(mc.currentScreen, "Проверить подтверждение");
        observations.addProperty("confirmButtonPresent", confirm != null && confirm.enabled);
        require(confirm != null && confirm.enabled, "confirm button is missing");
        if (!clickedLinkCode) {
            clickedLinkCode = true;
            click(mc.currentScreen, confirm);
        }
        setPhase(3);
    }

    private void phaseAccountLinked(Minecraft mc, LibriumService service) throws Exception {
        if (service.nickname.isEmpty() || service.busy) return;
        if (waitTicks(12)) return;
        observations.addProperty("accountLinked", "TestRunner".equals(service.nickname));
        observations.addProperty("nickname", service.nickname);
        linkedScreenshot = capture(mc, "04-linked-account.png");
        if (screenClassEndsWith(mc, "ForgeLinkAccountScreen")) {
            GuiButton done = findButton(mc.currentScreen, "Готово");
            if (done != null && !clickedLinkedDone) {
                clickedLinkedDone = true;
                click(mc.currentScreen, done);
            }
        }
        setPhase(4);
    }

    private void phaseOpenAssignment(Minecraft mc, LibriumService service) throws Exception {
        if (!screenClassEndsWith(mc, "ForgeLibriumScreen")) return;
        if (waitTicks(12)) return;
        GuiButton account = findButton(mc.currentScreen, "TestRunner");
        observations.addProperty("linkedNicknameOnMenu", account != null);
        GuiButton task = findButton(mc.currentScreen, "Ваше задание");
        observations.addProperty("taskButtonPresent", task != null && task.enabled);
        require(task != null && task.enabled, "task button is missing");
        click(mc.currentScreen, task);
        setPhase(5);
    }

    private void phaseEmptyAssignmentPolling(Minecraft mc, LibriumService service) throws Exception {
        if (sub == 0) {
            if (!screenClassEndsWith(mc, "ForgeRunScreen") || service.busy) return;
            observations.addProperty("runScreenOpened", true);
            require(service.runId().isEmpty(), "assignment must start empty");
            capture(mc, "05-empty-assignment.png");
            GuiButton acquire = findButton(mc.currentScreen, "Получить задание");
            require(acquire != null && acquire.enabled, "acquire button is missing");
            emptyFetchBefore = fixture.requestCount("/mod/runs/current");
            observations.addProperty("emptyFetchCountBeforeAcquire", emptyFetchBefore);
            click(mc.currentScreen, acquire);
            sub = 1;
            return;
        }
        if (sub == 1) {
            int after = fixture.requestCount("/mod/runs/current");
            if (after < emptyFetchBefore + 2) return;
            require(service.runId().isEmpty(), "empty polling should not invent a run");
            observations.addProperty("emptyReloadObserved", true);
            observations.addProperty("emptyReloadRequests", after - emptyFetchBefore);
            TestProfileFixture.Run issued = fixture.issueRun(SERVER_ADDRESS, GRASS, "Блок травы", "Test Survival", "1.12.2");
            firstRunId = issued.id;
            observations.addProperty("issuedRunId", issued.id);
            sub = 2;
            return;
        }
        if (sub == 2) {
            if (!firstRunId.equals(service.runId()) || service.busy) return;
            RunStateOwner.Snapshot run = service.runSnapshot();
            if (!"issued".equals(run.status())) return;
            observations.addProperty("assignmentLoadedByPolling", true);
            sub = 3;
            waitTicks = 0;
            return;
        }
        if (sub == 3) {
            if (waitTicks(4)) return;
            if (mc.currentScreen instanceof ForgeRunScreen) {
                Object value = readField(mc.currentScreen, "assignmentCheckUntil");
                boolean stopped = value instanceof Number && ((Number) value).longValue() == 0L;
                observations.addProperty("assignmentPollingStopped", stopped);
                require(stopped, "assignment polling did not stop after the run arrived");
            }
            setPhase(6);
        }
    }

    private void phaseAssignmentCard(Minecraft mc, LibriumService service) throws Exception {
        if (!screenClassEndsWith(mc, "ForgeRunScreen")) return;
        if (waitTicks(12)) return;
        RunStateOwner.Snapshot run = service.runSnapshot();
        observations.addProperty("runId", run.runId());
        observations.addProperty("rawTargetId", run.targetId());
        observations.addProperty("runVersion", run.version());
        observations.addProperty("runStatus", run.status());
        observations.addProperty("runAddress", run.address());
        require(GRASS.equals(run.targetId()), "raw targetId must stay minecraft:grass: " + run.targetId());
        TestProfileFixture.Run backendRun = fixture.currentRun();
        require(backendRun != null && GRASS.equals(backendRun.targetId), "backend targetId changed");
        ForgeTargetItem.Target target = ForgeTargetItem.resolve(run.targetId(), run.targetName());
        observations.addProperty("targetResolved", target.resolved());
        observations.addProperty("targetDisplayName", target.displayName);
        observations.addProperty("targetMetadata", target.metadata);
        if (target.item != null && target.item.getRegistryName() != null) {
            observations.addProperty("targetRegistryName", target.item.getRegistryName().toString());
        }
        observations.addProperty("targetStackDisplayName", target.stack == null ? "" : target.stack.getDisplayName());
        boolean stone3Grass = ForgeTargetItem.matches(new ItemStack(Blocks.STONE, 1, 3), GRASS);
        boolean stone3Stone = ForgeTargetItem.matches(new ItemStack(Blocks.STONE, 1, 3), "minecraft:stone");
        boolean stone0Stone = ForgeTargetItem.matches(new ItemStack(Blocks.STONE, 1, 0), "minecraft:stone");
        boolean stone3Metadata3 = ForgeTargetItem.matches(new ItemStack(Blocks.STONE, 1, 3), "minecraft:stone:3");
        boolean grass0 = ForgeTargetItem.matches(new ItemStack(Blocks.GRASS, 1, 0), GRASS);
        boolean dirtGrass = ForgeTargetItem.matches(new ItemStack(Blocks.DIRT, 1, 0), GRASS);
        boolean tallgrassGrass = ForgeTargetItem.matches(new ItemStack(Blocks.TALLGRASS, 1, 1), GRASS);
        boolean damagedPickaxe = ForgeTargetItem.matches(new ItemStack(Items.IRON_PICKAXE, 1, 50), "minecraft:iron_pickaxe");
        observations.addProperty("stoneMetadata3MatchesGrass", stone3Grass);
        observations.addProperty("stoneMetadata3MatchesPlainStone", stone3Stone);
        observations.addProperty("plainStoneMetadata0MatchesPlainStone", stone0Stone);
        observations.addProperty("stoneMetadata3MatchesStoneMetadata3", stone3Metadata3);
        observations.addProperty("grassMetadata0MatchesGrass", grass0);
        observations.addProperty("dirtMatchesGrass", dirtGrass);
        observations.addProperty("tallgrassMatchesGrass", tallgrassGrass);
        observations.addProperty("ironPickaxeDamagedMatchesIronPickaxe", damagedPickaxe);
        require(!stone3Grass && !stone3Stone && stone0Stone && stone3Metadata3 && grass0
                && !dirtGrass && !tallgrassGrass && damagedPickaxe, "target metadata/subtype regression check failed");

        ForgeRunScreen screen = (ForgeRunScreen) mc.currentScreen;
        GuiScreen baseScreen = (GuiScreen) screen;
        ForgeRunScreen.Layout layout = ForgeRunScreen.computeLayout(baseScreen.width, baseScreen.height);
        int fontHeight = mc.fontRenderer.FONT_HEIGHT;
        boolean statusClear = layout.statusY + fontHeight <= layout.connectY;
        boolean detailClear = layout.detailY + fontHeight <= layout.statusY;
        boolean buttonsInside = layout.backY + layout.buttonHeight <= baseScreen.height
                && layout.left >= 0 && layout.right <= baseScreen.width;
        observations.addProperty("layoutGuiWidth", baseScreen.width);
        observations.addProperty("layoutGuiHeight", baseScreen.height);
        observations.addProperty("layoutStatusY", layout.statusY);
        observations.addProperty("layoutConnectY", layout.connectY);
        observations.addProperty("layoutStatusClearOfButtons", statusClear);
        observations.addProperty("layoutDetailClearOfStatus", detailClear);
        observations.addProperty("layoutButtonsInsideViewport", buttonsInside);
        require(statusClear && detailClear && buttonsInside, "assignment card text/button overlap at GUI 427x240");
        boolean narrowAndWideFit = true;
        for (int width : new int[] {320, 427, 854}) {
            for (int height : new int[] {240, 320, 480}) {
                ForgeRunScreen.Layout candidate = ForgeRunScreen.computeLayout(width, height);
                boolean fits = candidate.statusY + fontHeight <= candidate.connectY
                        && candidate.detailY + fontHeight <= candidate.statusY
                        && candidate.backY + candidate.buttonHeight <= height
                        && candidate.left >= 0 && candidate.right <= width;
                if (!fits) narrowAndWideFit = false;
            }
        }
        String longName = "Очень длинное локализованное название предмета для проверки узкого окна";
        int textWidth = Math.max(40, baseScreen.width - 20);
        boolean longNameFits = mc.fontRenderer.getStringWidth(mc.fontRenderer.trimStringToWidth(longName, textWidth)) <= textWidth;
        observations.addProperty("layoutNarrowAndWideFit", narrowAndWideFit);
        observations.addProperty("longLocalizedNameFits", longNameFits);
        require(narrowAndWideFit && longNameFits, "narrow window or long localized name layout check failed");

        BufferedImage image = captureImage(mc, "05-run-card-grass.png");
        cardScreenshot = "05-run-card-grass.png";
        int[] pixels = analyzeIcon(image, layout.iconX, layout.iconY, 16, new ScaledResolution(mc).getScaleFactor());
        observations.addProperty("iconBrightPixels", pixels[0]);
        observations.addProperty("iconGreenPixels", pixels[1]);
        observations.addProperty("iconNonDarkPixels", pixels[2]);
        require(pixels[0] >= 20 && pixels[1] >= 5, "target icon rendered no positively lit model pixels: bright="
                + pixels[0] + " green=" + pixels[1] + " nonDark=" + pixels[2]);
        setPhase(7);
    }

    private void phaseStartServerAndJoin(Minecraft mc, LibriumService service) throws Exception {
        if (sub == 0) {
            require(!screenClassEndsWith(mc, "GuiConnecting"), "unexpected connecting screen");
            require(acceptedEvents(firstRunId, "start").isEmpty(), "start event sent before click");
            require(!service.running() && "issued".equals(service.runStatus()), "run active before join");
            Exception lastBindFailure = null;
            for (int attempt = 0; attempt < 6 && server == null; attempt++) {
                ForgeTestServer candidate = new ForgeTestServer(runDir, serverJar);
                try {
                    candidate.start();
                    candidate.awaitReady(90000L);
                    server = candidate;
                } catch (IllegalStateException failure) {
                    candidate.close();
                    String message = String.valueOf(failure.getMessage());
                    if (message.contains("FAILED TO BIND TO PORT") || message.contains("Address already in use")) {
                        lastBindFailure = failure;
                        try { Thread.sleep(5000L); } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            throw failure;
                        }
                    } else {
                        throw failure;
                    }
                }
            }
            if (server == null) throw lastBindFailure == null
                    ? new IllegalStateException("Dedicated server did not start") : lastBindFailure;
            require(server.listenAddress().contains("127.0.0.1:25575"), "server did not bind loopback");
            observations.addProperty("serverStarted", true);
            observations.addProperty("serverVersionLine", server.serverVersion());
            observations.addProperty("serverListenAddress", server.listenAddress());
            observations.addProperty("startSentBeforeConnectClick", !acceptedEvents(firstRunId, "start").isEmpty());
            require(acceptedEvents(firstRunId, "start").isEmpty(), "start event sent while starting server");
            GuiButton connect = findButton(mc.currentScreen, "Начать и подключиться");
            require(connect != null && connect.enabled, "start/connect button missing");
            click(mc.currentScreen, connect);
            sub = 1;
            return;
        }
        if (sub == 1) {
            if (mc.player == null || mc.world == null) {
                require(acceptedEvents(firstRunId, "start").isEmpty(), "start event sent before real join");
                return;
            }
            if (service.busy || !service.running() || !"running".equals(service.runSnapshot().status())) return;
            if (waitTicks(10)) return;
            TestProfileFixture.Run backend = fixture.currentRun();
            require(backend != null && "running".equals(backend.status), "backend did not enter running");
            require(firstRunId.equals(service.runId()), "runId changed on start");
            require(firstRunId.equals(backend.id), "backend runId changed on start");
            require(acceptedEvents(firstRunId, "start").size() == 1, "expected exactly one accepted start");
            observations.addProperty("realJoinObserved", true);
            observations.addProperty("startAfterJoin", true);
            observations.addProperty("acceptedStartEvents", 1);
            observations.addProperty("startedRunId", firstRunId);
            capture(mc, "06-joined-started.png");
            setPhase(8);
        }
    }

    private void phaseHudTimer(Minecraft mc, LibriumService service) throws Exception {
        require(service.running(), "run stopped before HUD timer check");
        if (firstElapsed < 0) firstElapsed = service.elapsedNowMilliseconds();
        if (service.elapsedNowMilliseconds() < firstElapsed + 100) return;
        if (waitTicks(4)) return;
        long elapsed = service.elapsedNowMilliseconds();
        require(elapsed > firstElapsed, "HUD timer did not advance");
        observations.addProperty("hudTimerStartMillis", firstElapsed);
        observations.addProperty("hudTimerAdvancedMillis", elapsed);
        observations.addProperty("hudTimerAdvanced", true);
        capture(mc, "07-hud-timer.png");
        setPhase(9);
    }

    private void phaseNegativeItems(Minecraft mc, LibriumService service) throws Exception {
        if (sub == 0) {
            server.command("give @a minecraft:dirt 1");
            server.command("give @a minecraft:tallgrass 1 1");
            server.command("give @a minecraft:stone 1 3");
            sub = 1;
            return;
        }
        if (sub == 1) {
            if (countItemId(mc, "minecraft:dirt") <= 0) return;
            if (countItemId(mc, "minecraft:tallgrass") <= 0) return;
            if (countItemMeta(mc, "minecraft:stone", 3) <= 0) return;
            if (waitTicks(15)) return;
            require(service.running() && "running".equals(fixture.currentRun().status), "negative items finished/paused run");
            require(acceptedEvents(firstRunId, "finish").isEmpty(), "negative items sent a finish");
            require(ForgeTargetItem.countInventory(mc.player, GRASS) == 0, "negative items counted as grass target");
            require(GRASS.equals(service.targetId()) && GRASS.equals(fixture.currentRun().targetId),
                    "raw minecraft:grass target changed in API");
            observations.addProperty("negativeDirtCount", countItemId(mc, "minecraft:dirt"));
            observations.addProperty("negativeTallgrassCount", countItemId(mc, "minecraft:tallgrass"));
            observations.addProperty("negativeStone3Count", countItemMeta(mc, "minecraft:stone", 3));
            observations.addProperty("negativeItemsRejected", true);
            observations.addProperty("negativeFinishCount", 0);
            capture(mc, "08-negative-items.png");
            setPhase(10);
        }
    }

    private void phaseHeartbeat(Minecraft mc, LibriumService service) throws Exception {
        if (sub == 0) {
            heartbeatStartCount = acceptedEvents(firstRunId, "heartbeat").size();
            sub = 1;
            return;
        }
        int current = acceptedEvents(firstRunId, "heartbeat").size();
        if (current <= heartbeatStartCount) return;
        require(service.running(), "run stopped during heartbeat wait");
        observations.addProperty("heartbeatAccepted", true);
        observations.addProperty("heartbeatAcceptedCount", current);
        setPhase(11);
    }

    private void phaseDisconnectPause(Minecraft mc, LibriumService service) throws Exception {
        if (sub == 0) {
            require(service.running(), "run not active before pause");
            pauseRunId = service.runId();
            observations.addProperty("pauseRunId", pauseRunId);
            require(mc.world != null, "client is not in a world");
            mc.world.sendQuittingDisconnectingPacket();
            sub = 1;
            return;
        }
        if (sub == 1) {
            TestProfileFixture.Run current = fixture.currentRun();
            if (service.busy || mc.player != null || mc.world != null || current == null) return;
            if (!pauseRunId.equals(current.id) || !"running".equals(current.status) || current.pausedAtMillis < 0) return;
            if (service.running() || !service.runSnapshot().serverPaused()) return;
            if (acceptedEvents(pauseRunId, "disconnect").size() != 1) return;
            observations.addProperty("pauseAccepted", true);
            observations.addProperty("pauseRunIdUnchanged", true);
            observations.addProperty("acceptedDisconnectEvents", 1);
            frozenElapsed = service.elapsedNowMilliseconds();
            frozenBackendElapsed = backendElapsed(current);
            observations.addProperty("pausedClientElapsed", frozenElapsed);
            observations.addProperty("pausedBackendElapsed", frozenBackendElapsed);
            require(frozenElapsed >= 0 && frozenElapsed == frozenBackendElapsed,
                    "paused client/backend timer mismatch: " + frozenElapsed + " vs " + frozenBackendElapsed);
            capture(mc, "09-paused.png");
            waitTicks = 0;
            sub = 2;
            return;
        }
        if (sub == 2) {
            if (waitTicks(40)) return;
            require(service.elapsedNowMilliseconds() == frozenElapsed, "client timer moved while paused");
            require(fixture.currentRun() != null && backendElapsed(fixture.currentRun()) == frozenBackendElapsed,
                    "backend timer moved while paused");
            observations.addProperty("pausedTimerFrozen", true);
            setPhase(12);
        }
    }

    private void phaseReconnect(Minecraft mc, LibriumService service) throws Exception {
        if (sub == 0) {
            if (mc.currentScreen instanceof GuiDisconnected) {
                GuiButton back = findButtonById(mc.currentScreen, 0);
                if (back == null) {
                    List<GuiButton> buttons = buttons(mc.currentScreen);
                    for (GuiButton candidate : buttons) if (candidate.enabled) { back = candidate; break; }
                }
                require(back != null, "disconnected screen has no back button");
                click(mc.currentScreen, back);
                return;
            }
            if (mc.currentScreen == null) {
                mc.displayGuiScreen(new GuiMainMenu());
                return;
            }
            if (mc.currentScreen instanceof GuiMainMenu) {
                GuiButton entry = findButton(mc.currentScreen, "Librium Speedruns");
                if (entry != null) click(mc.currentScreen, entry);
                return;
            }
            if (screenClassEndsWith(mc, "ForgeLibriumScreen")) {
                GuiButton task = findButton(mc.currentScreen, "Ваше задание");
                if (task != null && task.enabled) click(mc.currentScreen, task);
                return;
            }
            if (screenClassEndsWith(mc, "ForgeRunScreen")) {
                if (service.busy || !pauseRunId.equals(service.runId()) || !service.runSnapshot().serverPaused()) return;
                if (waitTicks(8)) return;
                observations.addProperty("resumeCardLoaded", true);
                observations.addProperty("resumeCardRunIdUnchanged", pauseRunId.equals(service.runId()));
                require(service.elapsedNowMilliseconds() == frozenElapsed, "reloaded paused timer changed");
                capture(mc, "10-resume-card.png");
                GuiButton resume = findButton(mc.currentScreen, "Продолжить и подключиться");
                require(resume != null && resume.enabled && resume.displayString.startsWith("Продолжить"),
                        "resume button missing/disabled: " + (resume == null ? "null" : resume.displayString));
                click(mc.currentScreen, resume);
                sub = 1;
                firstElapsed = -1;
                return;
            }
            mc.displayGuiScreen(new GuiMainMenu());
            return;
        }
        if (sub == 1) {
            if (mc.player == null || mc.world == null) return;
            RunStateOwner.Snapshot run = service.runSnapshot();
            if (service.busy || !service.running() || !"running".equals(run.status()) || run.serverPaused()) return;
            if (!pauseRunId.equals(service.runId())) return;
            if (waitTicks(8)) return;
            TestProfileFixture.Run backend = fixture.currentRun();
            require(backend != null && pauseRunId.equals(backend.id) && "running".equals(backend.status)
                    && backend.pausedAtMillis < 0, "backend did not resume the same runId");
            require(acceptedEvents(pauseRunId, "start").size() >= 2, "resume did not send another start");
            observations.addProperty("reconnectedSameRunId", true);
            observations.addProperty("resumedAcceptedStartEvents", acceptedEvents(pauseRunId, "start").size());
            firstElapsed = service.elapsedNowMilliseconds();
            sub = 2;
            return;
        }
        if (sub == 2) {
            if (service.elapsedNowMilliseconds() < firstElapsed + 100) return;
            observations.addProperty("resumedTimerAdvanced", true);
            capture(mc, "11-resumed.png");
            setPhase(13);
        }
    }

    private void phaseDeathReset(Minecraft mc, LibriumService service) throws Exception {
        if (sub == 0) {
            require(service.running() && pauseRunId.equals(service.runId()), "run not active before death");
            server.command("kill @a");
            sub = 1;
            return;
        }
        if (sub == 1) {
            TestProfileFixture.Run current = fixture.currentRun();
            if (service.busy || current == null) return;
            if (pauseRunId.equals(current.id) || !"issued".equals(current.status)) return;
            if (!current.id.equals(service.runId()) || service.runSnapshot().resetPending()) return;
            if (!"issued".equals(service.runSnapshot().status())) return;
            resetRunId = current.id;
            require(acceptedResets(pauseRunId, "death").size() == 1, "death reset was not accepted once");
            observations.addProperty("deathResetRunId", resetRunId);
            observations.addProperty("deathResetCreatedNewRun", true);
            observations.addProperty("deathResetReason", "death");
            observations.addProperty("deathResetNotice", service.resetNotice);
            sub = 2;
            waitTicks = 0;
            return;
        }
        if (sub == 2) {
            if (!(mc.currentScreen instanceof GuiGameOver)) return;
            GuiButton restart = findButtonById(mc.currentScreen, ForgeGameplayAdapter.DEATH_RESTART_BUTTON);
            if (restart == null || !restart.enabled) return;
            if (waitTicks(4)) return;
            observations.addProperty("deathScreenShown", true);
            observations.addProperty("deathRestartButtonPresent", true);
            observations.addProperty("deathRestartButtonEnabled", true);
            capture(mc, "12-death-reset.png");
            click(mc.currentScreen, restart);
            setPhase(14);
        }
    }

    private void phaseRespawnStart(Minecraft mc, LibriumService service) throws Exception {
        if (mc.player == null || mc.world == null) return;
        Entity entity = mc.player;
        EntityLivingBase living = mc.player;
        if (entity.isDead || living.getHealth() <= 0.0F) return;
        if (mc.currentScreen instanceof GuiGameOver) return;
        RunStateOwner.Snapshot run = service.runSnapshot();
        if (service.busy || !service.running() || !$safeEquals(resetRunId, run.runId()) || !"running".equals(run.status())) return;
        if (!resetRunId.equals(fixture.currentRun().id)) return;
        if (waitTicks(12)) return;
        require(acceptedEvents(resetRunId, "start").size() == 1, "respawned run did not send one start");
        require(run.elapsedMilliseconds() < Math.max(5000, frozenElapsed), "reset run timer did not restart from zero");
        observations.addProperty("respawnedAndStartedNewRun", true);
        observations.addProperty("respawnAcceptedStartEvents", acceptedEvents(resetRunId, "start").size());
        observations.addProperty("resetElapsedMilliseconds", run.elapsedMilliseconds());
        capture(mc, "13-respawn-started.png");
        setPhase(15);
    }

    private void phaseFinish(Minecraft mc, LibriumService service) throws Exception {
        if (sub == 0) {
            TestProfileFixture.Run backend = fixture.currentRun();
            require(service.running() && resetRunId.equals(service.runId()), "new run not active before finish");
            require(backend != null && resetRunId.equals(backend.id) && "running".equals(backend.status)
                    && backend.pausedAtMillis < 0, "backend not running before finish");
            require(acceptedEvents(resetRunId, "finish").isEmpty(), "finish sent before target item");
            finishRevisionBefore = backend.revision;
            server.command("give @a minecraft:grass 1");
            sub = 1;
            return;
        }
        if (sub == 1) {
            TestProfileFixture.Run backend = fixture.currentRun();
            if (backend == null || !"finished".equals(backend.status)) return;
            if (service.busy || service.running() || !service.runId().isEmpty()) return;
            if (waitTicks(10)) return;
            List<TestProfileFixture.RecordedRequest> accepted = acceptedEvents(resetRunId, "finish");
            require(accepted.size() == 1, "expected exactly one accepted finish, got " + accepted.size());
            JsonObject body = parseObject(accepted.get(0).body);
            require(GRASS.equals(string(body, "targetId")), "finish targetId mismatch: " + body);
            require(backend.revision == finishRevisionBefore + 1, "finish revision increased more than once");
            require(GRASS.equals(backend.targetId), "finish backend targetId changed");
            observations.addProperty("acceptedFinishEvents", accepted.size());
            observations.addProperty("finishTargetId", string(body, "targetId"));
            observations.addProperty("finishRevisionIncrementedOnce", true);
            observations.addProperty("finishedRunId", resetRunId);
            observations.addProperty("runClearedAfterFinish", true);
            capture(mc, "14-finished.png");
            setPhase(16);
        }
    }

    private void phaseFinishStable(Minecraft mc, LibriumService service) throws Exception {
        if (sub == 0) {
            if (waitTicks(40)) return;
            List<TestProfileFixture.RecordedRequest> accepted = acceptedEvents(resetRunId, "finish");
            require(accepted.size() == 1, "duplicate finish accepted after wait");
            require(fixture.currentRun() != null && fixture.currentRun().revision == finishRevisionBefore + 1,
                    "finish revision changed after notification");
            require(!service.running(), "completed run still active");
            observations.addProperty("finishStableNoDuplicates", true);
            capture(mc, "15-finished-stable.png");
            if (mc.world != null) {
                try { mc.world.sendQuittingDisconnectingPacket(); } catch (RuntimeException ignored) { }
            }
            sub = 1;
            waitTicks = 0;
            return;
        }
        if (waitTicks(40)) return;
        if (server != null) {
            server.close();
            server = null;
            observations.addProperty("serverStopped", true);
        }
        finish(mc);
    }

    private void setPhase(int next) {
        phase = next;
        waitTicks = 0;
        phaseTicks = 0;
        sub = 0;
    }

    private boolean waitTicks(int ticks) {
        if (++waitTicks < ticks) return true;
        waitTicks = 0;
        return false;
    }

    private int phaseTimeout(int currentPhase) {
        if (currentPhase == 7) return 2400;
        if (currentPhase == 10) return 2400;
        if (currentPhase == 11) return 1200;
        if (currentPhase == 12) return 1600;
        if (currentPhase == 13) return 1200;
        return 1200;
    }

    private void finish(Minecraft mc) {
        if (phase == 99) return;
        phase = 99;
        try {
            if (server != null) {
                try { server.close(); } catch (Throwable ignored) { }
                server = null;
            }
            observations.addProperty("mainMenuScreenshot", mainMenuScreenshot);
            observations.addProperty("menuScreenshot", menuScreenshot);
            observations.addProperty("linkScreenshot", linkScreenshot);
            observations.addProperty("linkedScreenshot", linkedScreenshot);
            observations.addProperty("cardScreenshot", cardScreenshot);
            observations.addProperty("modsConfigScreenshot", modsConfigScreenshot == null ? "" : modsConfigScreenshot);
            observations.addProperty("minecraftVersion", "1.12.2");
            observations.addProperty("forgeVersion", ForgeVersion.getVersion());
            observations.addProperty("loaderMinecraftVersion", Loader.MC_VERSION);
            observations.addProperty("modVersion", LibriumVersion.VERSION);
            observations.addProperty("productModId", LibriumForgeMod.MOD_ID);
            observations.addProperty("javaVersion", System.getProperty("java.version"));
            observations.addProperty("javaVendor", System.getProperty("java.vendor"));
            observations.addProperty("productInitialized", LibriumForgeMod.clientInitialized());
            JsonArray requests = new JsonArray();
            for (TestProfileFixture.RecordedRequest request : fixture.requests()) {
                requests.add(request.method + " " + request.path + " -> " + request.status);
            }
            observations.add("requests", requests);
            observations.addProperty("completed", !observations.has("profileError"));
            Files.write(artifactDir.resolve("ui-observations.json"),
                    new GsonBuilder().setPrettyPrinting().create().toJson(observations).getBytes(StandardCharsets.UTF_8));
            LOGGER.info("Forge test profile observation written: {}", artifactDir);
        } catch (Exception failure) {
            LOGGER.error("Cannot write profile observations", failure);
        }
        if (fixture != null) fixture.close();
        mc.shutdown();
    }

    private BufferedImage captureImage(Minecraft mc, String name) throws Exception {
        BufferedImage image = ScreenShotHelper.createScreenshot(mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
        ImageIO.write(image, "PNG", artifactDir.resolve(name).toFile());
        return image;
    }

    private String capture(Minecraft mc, String name) throws Exception {
        captureImage(mc, name);
        return name;
    }

    private static int[] analyzeIcon(BufferedImage image, int guiX, int guiY, int guiSize, int scale) {
        int bright = 0, green = 0, nonDark = 0;
        int startX = guiX * scale, startY = guiY * scale, size = guiSize * scale;
        for (int y = startY; y < startY + size && y < image.getHeight(); y++) {
            for (int x = startX; x < startX + size && x < image.getWidth(); x++) {
                int rgb = image.getRGB(x, y);
                int r = (rgb >> 16) & 0xff, g = (rgb >> 8) & 0xff, b = rgb & 0xff;
                int max = Math.max(r, Math.max(g, b));
                if (r + g + b > 80) nonDark++;
                if (max >= 100) bright++;
                if (g > r + 10 && g > b + 10 && g > 60) green++;
            }
        }
        return new int[] {bright, green, nonDark};
    }

    private void verifyConfigOnDisk(String site, String api) throws Exception {
        Path config = runDir.resolve("config").resolve("librium-speedruns.json");
        require(Files.isRegularFile(config), "isolated config is missing: " + config);
        JsonObject root = parseObject(new String(Files.readAllBytes(config), StandardCharsets.UTF_8));
        require(site.equals(string(root, "site")) && api.equals(string(root, "api")),
                "config addresses are not the isolated loopback API");
        require(!root.has("accessToken"), "config must not contain an access token");
        require(string(root, "refreshToken").isEmpty(), "fresh config session must be empty");
    }

    private void verifyServerSetup() throws Exception {
        serverJar = Paths.get(requiredProperty("speedruns.test.serverJar")).toAbsolutePath().normalize();
        require(Files.isRegularFile(serverJar), "official server JAR is missing: " + serverJar);
        long expectedSize = Long.parseLong(requiredProperty("speedruns.test.expectedServerSize"));
        require(Files.size(serverJar) == expectedSize, "official server JAR size mismatch");
        String expectedSha1 = requiredProperty("speedruns.test.expectedServerSha1").toLowerCase(java.util.Locale.ROOT);
        require(expectedSha1.equalsIgnoreCase(sha1(serverJar)), "official server JAR SHA-1 mismatch");
        Path serverDir = runDir.resolve("server");
        Path eula = serverDir.resolve("eula.txt");
        require(Files.isRegularFile(eula), "isolated server eula.txt is missing");
        String eulaText = new String(Files.readAllBytes(eula), StandardCharsets.UTF_8);
        require(eulaText.contains("eula=true"), "isolated server EULA is not accepted");
        Path propertiesFile = serverDir.resolve("server.properties");
        require(Files.isRegularFile(propertiesFile), "isolated server.properties is missing");
        Properties properties = new Properties();
        InputStream input = Files.newInputStream(propertiesFile);
        try { properties.load(input); } finally { input.close(); }
        require("127.0.0.1".equals(properties.getProperty("server-ip")), "server-ip is not loopback");
        require("25575".equals(properties.getProperty("server-port")), "server-port is not 25575");
        require("false".equals(properties.getProperty("online-mode")), "server online-mode must be false");
    }

    private static String sha1(Path file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-1");
        InputStream input = Files.newInputStream(file);
        try {
            byte[] buffer = new byte[65536];
            int read;
            while ((read = input.read(buffer)) != -1) digest.update(buffer, 0, read);
        } finally { input.close(); }
        StringBuilder hex = new StringBuilder();
        for (byte value : digest.digest()) hex.append(String.format("%02x", value));
        return hex.toString();
    }

    private static boolean samePath(Path left, Path right) {
        Path a = left.toAbsolutePath().normalize();
        Path b = right.toAbsolutePath().normalize();
        try {
            if (Files.exists(a) && Files.exists(b)) return Files.isSameFile(a, b);
        } catch (Exception ignored) { }
        return a.equals(b);
    }

    private static String requiredProperty(String key) {
        String value = System.getProperty(key, "").trim();
        if (value.isEmpty()) throw new IllegalStateException("Missing test configuration property: " + key);
        return value;
    }

    private static JsonObject parseObject(String raw) {
        JsonElement parsed = new JsonParser().parse(raw);
        return parsed.getAsJsonObject();
    }

    private static String string(JsonObject object, String key) {
        return object.has(key) && object.get(key).isJsonPrimitive() ? object.get(key).getAsString() : "";
    }

    private static Object readField(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static void writeField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static boolean $safeEquals(String left, String right) {
        return left != null && left.equals(right);
    }

    private static long backendElapsed(TestProfileFixture.Run run) {
        if ("finished".equals(run.status)) return Math.max(0, run.finishedElapsedMillis);
        if (run.startedAtMillis == 0) return 0;
        long end = run.pausedAtMillis >= 0 ? run.pausedAtMillis : System.currentTimeMillis();
        return Math.max(0, end - run.startedAtMillis - run.accumulatedPausedMillis);
    }

    private List<TestProfileFixture.RecordedRequest> acceptedEvents(String runId, String type) {
        List<TestProfileFixture.RecordedRequest> result = new ArrayList<TestProfileFixture.RecordedRequest>();
        String suffix = "/mod/runs/" + runId + "/events";
        for (TestProfileFixture.RecordedRequest request : fixture.requestsMatching(suffix)) {
            if (request.status != 200) continue;
            try {
                JsonObject body = parseObject(request.body);
                if (type.equals(string(body, "type"))) result.add(request);
            } catch (RuntimeException ignored) { }
        }
        return result;
    }

    private List<TestProfileFixture.RecordedRequest> acceptedResets(String runId, String reason) {
        List<TestProfileFixture.RecordedRequest> result = new ArrayList<TestProfileFixture.RecordedRequest>();
        String suffix = "/mod/runs/" + runId + "/reset";
        for (TestProfileFixture.RecordedRequest request : fixture.requestsMatching(suffix)) {
            if (request.status != 200) continue;
            try {
                JsonObject body = parseObject(request.body);
                if (reason.equals(string(body, "reason"))) result.add(request);
            } catch (RuntimeException ignored) { }
        }
        return result;
    }

    private static int countItemId(Minecraft mc, String rawId) {
        if (mc == null || mc.player == null) return 0;
        EntityPlayer player = mc.player;
        ForgeTargetItem.Target target = ForgeTargetItem.resolve(rawId, "");
        if (!target.resolved()) return 0;
        int total = 0;
        for (int slot = 0; slot < player.inventory.getSizeInventory(); slot++) {
            ItemStack stack = player.inventory.getStackInSlot(slot);
            if (!stack.isEmpty() && stack.getItem() == target.item) total += stack.getCount();
        }
        return total;
    }

    private static int countItemMeta(Minecraft mc, String rawId, int metadata) {
        if (mc == null || mc.player == null) return 0;
        EntityPlayer player = mc.player;
        ForgeTargetItem.Target target = ForgeTargetItem.resolve(rawId, "");
        if (!target.resolved()) return 0;
        int total = 0;
        for (int slot = 0; slot < player.inventory.getSizeInventory(); slot++) {
            ItemStack stack = player.inventory.getStackInSlot(slot);
            if (!stack.isEmpty() && stack.getItem() == target.item && stack.getMetadata() == metadata) {
                total += stack.getCount();
            }
        }
        return total;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    @SuppressWarnings("unchecked")
    private static List<GuiButton> buttons(GuiScreen screen) throws Exception {
        Field field = ReflectionHelper.findField(GuiScreen.class, "buttonList", "field_146292_n");
        field.setAccessible(true);
        return (List<GuiButton>) field.get(screen);
    }

    private static GuiButton findButton(GuiScreen screen, String labelPrefix) throws Exception {
        for (GuiButton button : buttons(screen)) {
            if (button.displayString != null && button.displayString.startsWith(labelPrefix)) return button;
        }
        return null;
    }

    private static GuiButton findButtonById(GuiScreen screen, int id) throws Exception {
        for (GuiButton button : buttons(screen)) {
            if (button.id == id) return button;
        }
        return null;
    }

    private static void click(GuiScreen screen, GuiButton button) throws Exception {
        int x = button.x + button.width / 2;
        int y = button.y + button.height / 2;
        Method mouseClicked = ReflectionHelper.findMethod(GuiScreen.class, "mouseClicked", "func_73864_a",
                int.class, int.class, int.class);
        mouseClicked.setAccessible(true);
        mouseClicked.invoke(screen, x, y, 0);
    }

    private static boolean screenClassEndsWith(Minecraft mc, String suffix) {
        return mc.currentScreen != null && mc.currentScreen.getClass().getName().endsWith(suffix);
    }
}
