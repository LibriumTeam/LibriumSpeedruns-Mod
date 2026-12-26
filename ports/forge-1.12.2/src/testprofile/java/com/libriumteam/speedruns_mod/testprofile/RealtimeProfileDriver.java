package com.libriumteam.speedruns_mod.testprofile;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.libriumteam.speedruns_mod.JsonCompat;
import com.libriumteam.speedruns_mod.LibriumForgeMod;
import com.libriumteam.speedruns_mod.LibriumVersion;
import com.libriumteam.speedruns_mod.RealtimeState;
import com.libriumteam.speedruns_mod.RunStateOwner;
import com.libriumteam.speedruns_mod.client.LibriumRealtime;
import com.libriumteam.speedruns_mod.client.LibriumService;
import com.libriumteam.speedruns_mod.client.forge.ForgeLibriumScreen;
import com.libriumteam.speedruns_mod.client.forge.ForgeRunScreen;
import java.io.File;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.resources.I18n;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** Test-only Forge 1.12.2 realtime and separate-JVM session-restore profile. */
final class RealtimeProfileDriver {
    private static final Logger LOGGER = LogManager.getLogger("librium-realtime-profile");
    private static final String SERVER_ADDRESS = "127.0.0.1:25575";

    private final String mode;
    private final JsonObject observations = new JsonObject();
    private RealtimeProfileFixture fixture;
    private Path artifactDir;
    private Path runDir;
    private Path configPath;
    private int phase;
    private int waitTicks;
    private int phaseTicks;
    private int sub;
    private boolean clickedConfirm;
    private boolean clickedDone;
    private boolean finished;
    private String screenshot = "";
    private String openRunRaw = "";
    private String openCommandId = "";
    private GuiScreen duplicateScreen;

    RealtimeProfileDriver(String mode) {
        this.mode = mode;
    }

    void initialize(FMLPreInitializationEvent event) {
        try {
            Minecraft mc = Minecraft.getMinecraft();
            if (mc == null) throw new IllegalStateException("Minecraft instance is unavailable during preInit");
            runDir = Paths.get(requiredProperty("speedruns.test.expectedGameDir")).toAbsolutePath().normalize();
            if (!samePath(runDir, mc.mcDataDir.toPath())) {
                throw new IllegalStateException("Actual game directory differs from expected: " + mc.mcDataDir + " vs " + runDir);
            }
            configPath = new File(event.getModConfigurationDirectory(), "librium-speedruns.json").toPath();
            boolean restore = "realtime-restore".equals(mode);
            boolean seed = "realtime-seed".equals(mode);
            int requestedPort = optionalIntProperty("speedruns.test.fixturePort", 0);
            if (restore) {
                require(Files.isRegularFile(configPath), "refresh-only config is missing before restore: " + configPath);
                JsonObject existing = parseObject(new String(Files.readAllBytes(configPath), StandardCharsets.UTF_8));
                require(!existing.has("accessToken"), "restore config must not contain an access token");
                String refresh = string(existing, "refreshToken");
                require(!refresh.isEmpty(), "restore config must contain a refresh token");
                require(!existing.has("tokenApi") || !string(existing, "tokenApi").isEmpty(),
                        "restore config tokenApi must be bound to the issuing API");
                fixture = new RealtimeProfileFixture(requestedPort, true);
                String site = "http://127.0.0.1:" + fixture.port();
                String api = site + "/speedruns";
                require(site.equals(string(existing, "site")) && api.equals(string(existing, "api")),
                        "restore config is not bound to the current loopback fixture");
                require(api.equals(string(existing, "tokenApi")), "restore config tokenApi mismatch");
                require(fixture.matchesRefreshToken(refresh), "restore config refresh token does not match the fixture session");
                observations.addProperty("existingRefreshOnlyConfigBeforeStart", true);
                observations.addProperty("configAccessTokenAbsent", true);
                observations.addProperty("configRefreshTokenPresentBeforeStart", true);
                observations.addProperty("configRefreshTokenMatchesFixture", true);
                observations.addProperty("configTokenApiMatchesApi", true);
                observations.addProperty("configWritten", configPath.toString());
                observations.addProperty("restoredConfigPreserved", true);
            } else {
                if (Files.isRegularFile(configPath)) {
                    JsonObject existing = parseObject(new String(Files.readAllBytes(configPath), StandardCharsets.UTF_8));
                    String refresh = string(existing, "refreshToken");
                    if (!refresh.isEmpty()) throw new IllegalStateException("Fresh isolated test session is required");
                }
                fixture = new RealtimeProfileFixture(requestedPort, seed);
                if (configPath.getParent() != null) Files.createDirectories(configPath.getParent());
                Files.write(configPath, fixture.configJson().getBytes(StandardCharsets.UTF_8));
                observations.addProperty("freshSessionBeforeLogin", true);
                observations.addProperty("configWritten", configPath.toString());
            }
            artifactDir = Paths.get(System.getProperty("speedruns.test.artifactDir",
                    new File(event.getModConfigurationDirectory().getParentFile(), "test-profile-metadata").getAbsolutePath()));
            Files.createDirectories(artifactDir);
            observations.addProperty("mode", mode);
            observations.addProperty("fixturePort", fixture.port());
            observations.addProperty("fixtureLoopback", true);
            observations.addProperty("expectedGameDir", runDir.toString());
            observations.addProperty("actualGameDir", mc.mcDataDir.getAbsolutePath());
            observations.addProperty("runDirVerifiedBeforeActions", true);
            observations.addProperty("jvmName", ManagementFactory.getRuntimeMXBean().getName());
            LOGGER.info("Forge realtime profile fixture started on 127.0.0.1:{} mode={}", fixture.port(), mode);
            phase = restore ? 100 : 0;
        } catch (Throwable failure) {
            if (fixture != null) fixture.close();
            throw new IllegalStateException("Cannot initialize the isolated Forge realtime profile", failure);
        }
    }

    boolean finished() { return finished; }

    void tick(Minecraft mc) throws Exception {
        if (finished) return;
        phaseTicks++;
        if (phaseTicks > phaseTimeout(phase)) {
            throw new IllegalStateException("Timed out in realtime phase " + phase + " (state="
                    + LibriumRealtime.INSTANCE.state() + ", fixturePort=" + (fixture == null ? -1 : fixture.port()) + ")");
        }
        LibriumService service = LibriumService.INSTANCE;
        if ("realtime-restore".equals(mode)) {
            tickRestore(mc, service);
            return;
        }
        if (phase == 0) phaseMainMenu(mc, service);
        else if (phase == 1) phaseLibriumMenu(mc, service);
        else if (phase == 2) phaseLinkAccount(mc, service);
        else if (phase == 3) phaseAccountLinked(mc, service);
        else if (phase == 4) phaseManualRestFallback(mc, service);
        else if (phase == 45) phaseBackToMenuAndRetry(mc, service);
        else if (phase == 5) phaseHandshakeHello(mc, service);
        else if (phase == 6) phaseRunChanged(mc, service);
        else if (phase == 7) phaseOpenRunAck(mc, service);
        else if (phase == 8) phaseDuplicate(mc, service);
        else if (phase == 9) phaseDisconnectReconnect(mc, service);
        else if (phase == 10) phaseSupersede(mc, service);
        else if (phase == 11) phaseRevoke(mc, service);
    }

    private void phaseMainMenu(Minecraft mc, LibriumService service) throws Exception {
        if (!(mc.currentScreen instanceof GuiMainMenu)) return;
        GuiButton entry = findButton(mc.currentScreen, "Librium Speedruns");
        if (entry == null) return;
        if (waitTicks(12)) return;
        String site = "http://127.0.0.1:" + fixture.port();
        String api = site + "/speedruns";
        require(site.equals(service.site), "effective site is not the isolated fixture");
        require(api.equals(service.api), "effective API is not the isolated fixture");
        require(!service.hasStoredSession(), "initial session must be empty");
        require("".equals(String.valueOf(readField(service, "tokenApi"))), "initial tokenApi must be empty");
        verifyConfigOnDisk(site, api, false);
        writeField(service, "verificationBrowser", (LibriumService.UriBrowser) uri -> { });
        observations.addProperty("effectiveLoopbackVerified", true);
        observations.addProperty("freshSessionVerified", true);
        observations.addProperty("verificationBrowserSuppressed", true);
        observations.addProperty("displayWidth", mc.displayWidth);
        observations.addProperty("displayHeight", mc.displayHeight);
        screenshot = capture(mc, "rt-01-main-menu.png");
        click(mc.currentScreen, entry);
        setPhase(1);
    }

    private void phaseLibriumMenu(Minecraft mc, LibriumService service) throws Exception {
        if (!screenClassEndsWith(mc, "ForgeLibriumScreen")) return;
        if (waitTicks(12)) return;
        observations.addProperty("libriumScreenOpened", true);
        GuiButton link = findButton(mc.currentScreen, "Привязать аккаунт");
        require(link != null && link.enabled, "link account button is missing");
        click(mc.currentScreen, link);
        setPhase(2);
    }

    private void phaseLinkAccount(Minecraft mc, LibriumService service) throws Exception {
        if (!screenClassEndsWith(mc, "ForgeLinkAccountScreen")) return;
        String code = service.code();
        if (code.isEmpty()) return;
        if (waitTicks(12)) return;
        observations.addProperty("deviceCodeDisplayed", code);
        observations.addProperty("deviceCodeMatchesFixture", code.equals(fixture.latestUserCode()));
        fixture.approve();
        GuiButton confirm = findButton(mc.currentScreen, "Проверить подтверждение");
        require(confirm != null && confirm.enabled, "confirm button is missing");
        if (!clickedConfirm) {
            clickedConfirm = true;
            click(mc.currentScreen, confirm);
        }
        setPhase(3);
    }

    private void phaseAccountLinked(Minecraft mc, LibriumService service) throws Exception {
        if (service.nickname.isEmpty() || service.busy) return;
        if (waitTicks(12)) return;
        observations.addProperty("accountLinked", "TestRunner".equals(service.nickname));
        observations.addProperty("nickname", service.nickname);
        if ("realtime-seed".equals(mode)) {
            require("TestRunner".equals(service.nickname), "restored nickname mismatch");
            String site = "http://127.0.0.1:" + fixture.port();
            String api = site + "/speedruns";
            JsonObject config = parseObject(new String(Files.readAllBytes(configPath), StandardCharsets.UTF_8));
            require(site.equals(string(config, "site")) && api.equals(string(config, "api")),
                    "seed config addresses are not the isolated loopback fixture");
            require(!config.has("accessToken"), "seed config must not persist an access token");
            String refresh = string(config, "refreshToken");
            require(!refresh.isEmpty() && fixture.matchesRefreshToken(refresh), "seed config refresh token was not persisted");
            require(api.equals(string(config, "tokenApi")), "seed config tokenApi was not persisted");
            observations.addProperty("seedRefreshTokenStored", true);
            observations.addProperty("seedAccessTokenAbsent", true);
            observations.addProperty("seedTokenApiMatchesApi", true);
            observations.addProperty("seedCompleted", true);
            finish(mc);
            return;
        }
        if (LibriumRealtime.INSTANCE.state() != RealtimeState.MANUAL_SYNC || fixture.frontend().upgradeAttempts() < 1) {
            return;
        }
        RealtimeTestFrontend.UpgradeAttempt fallback = fixture.frontend().lastUpgradeAttempt();
        require(fallback != null, "missing 404 upgrade attempt audit");
        require(RealtimeTestFrontend.WEBSOCKET_PATH.equals(fallback.path), "unexpected 404 upgrade path: " + fallback.path);
        require(!fallback.queryPresent, "realtime URL must not have a query string");
        require(!fallback.tokenInUrl, "access token leaked into WebSocket URL");
        require(fallback.authorizationHeaderPresent && fallback.authorized, "fallback upgrade was not authenticated");
        observations.addProperty("fallback404Observed", true);
        observations.addProperty("fallbackState", LibriumRealtime.INSTANCE.state().name());
        observations.addProperty("fallbackUpgradeAttempts", fixture.frontend().upgradeAttempts());
        observations.addProperty("fallbackUpgradePath", fallback.path);
        observations.addProperty("fallbackAuthorizationHeaderPresent", fallback.authorizationHeaderPresent);
        observations.addProperty("fallbackTokenInUrl", fallback.tokenInUrl);
        screenshot = capture(mc, "rt-02-linked-fallback.png");
        if (screenClassEndsWith(mc, "ForgeLinkAccountScreen")) {
            GuiButton done = findButton(mc.currentScreen, "Готово");
            if (done != null && !clickedDone) {
                clickedDone = true;
                click(mc.currentScreen, done);
            }
        }
        setPhase(4);
    }

    private void phaseManualRestFallback(Minecraft mc, LibriumService service) throws Exception {
        if (sub == 0) {
            if (!screenClassEndsWith(mc, "ForgeLibriumScreen")) return;
            if (waitTicks(8)) return;
            int getBefore = fixture.requestCount("/mod/runs/current");
            TestProfileFixture.Run issued = fixture.issueRun(SERVER_ADDRESS, "minecraft:emerald", "Изумруд",
                    "Test Survival", "1.12.2");
            observations.addProperty("manualRestIssuedRunId", issued.id);
            observations.addProperty("manualRestGetBefore", getBefore);
            GuiButton task = findButton(mc.currentScreen, "Ваше задание");
            require(task != null && task.enabled, "task button is missing");
            click(mc.currentScreen, task);
            sub = 1;
            return;
        }
        if (sub == 1) {
            String issuedRunId = observations.get("manualRestIssuedRunId").getAsString();
            if (!(mc.currentScreen instanceof ForgeRunScreen)) return;
            if (service.busy || !issuedRunId.equals(service.runId())) return;
            if (waitTicks(40)) return;
            require(issuedRunId.equals(service.runId()) && "issued".equals(service.runSnapshot().status()),
                    "manual REST fallback did not load the issued run");
            require(LibriumRealtime.INSTANCE.state() == RealtimeState.MANUAL_SYNC,
                    "404 fallback must stay in manual REST mode");
            int getBefore = observations.get("manualRestGetBefore").getAsInt();
            int getAfter = fixture.requestCount("/mod/runs/current");
            require(getAfter >= getBefore + 1, "manual REST fallback did not fetch /mod/runs/current");
            int upgradesBeforeEnable = fixture.frontend().upgradeAttempts();
            fixture.setWebSocketEnabled(true);
            observations.addProperty("manualRestFallbackLoadedRun", true);
            observations.addProperty("manualRestFallbackState", LibriumRealtime.INSTANCE.state().name());
            observations.addProperty("manualRestFetchDelta", getAfter - getBefore);
            observations.addProperty("fallbackNoAutoReconnect", fixture.frontend().upgradeAttempts() == upgradesBeforeEnable);
            screenshot = capture(mc, "rt-03-404-manual-rest.png");
            GuiButton back = findButton(mc.currentScreen, I18n.format("gui.back"));
            require(back != null && back.enabled, "run screen back button is missing");
            click(mc.currentScreen, back);
            setPhase(45);
        }
    }

    private void phaseBackToMenuAndRetry(Minecraft mc, LibriumService service) throws Exception {
        if (!screenClassEndsWith(mc, "ForgeLibriumScreen")) return;
        if (waitTicks(4)) return;
        GuiButton reconnect = findButtonById(mc.currentScreen, ForgeLibriumScreen.RECONNECT_BUTTON);
        require(reconnect != null && reconnect.visible && reconnect.enabled, "reconnect button is missing after 404 fallback");
        observations.addProperty("fallbackReconnectButtonVisible", true);
        click(mc.currentScreen, reconnect);
        setPhase(5);
    }

    private void phaseHandshakeHello(Minecraft mc, LibriumService service) throws Exception {
        if (sub == 0) {
            if (fixture.frontend().upgradeAttempts() < 2
                    || fixture.frontend().connectionCount() < 1
                    || fixture.frontend().helloCount() < 1) {
                return;
            }
            if (waitTicks(5)) return;
            RealtimeTestFrontend.UpgradeAttempt attempt = fixture.frontend().lastUpgradeAttempt();
            require(attempt != null, "missing authenticated upgrade audit");
            require(RealtimeTestFrontend.WEBSOCKET_PATH.equals(attempt.path), "unexpected realtime path: " + attempt.path);
            require(!attempt.queryPresent, "realtime URL must not have a query string");
            require(attempt.authorizationHeaderPresent && attempt.authorized, "authenticated WebSocket upgrade failed");
            require(!attempt.tokenInUrl, "access token leaked into WebSocket URL");
            require(fixture.frontend().allUpgradeAttemptsAuthorized(), "unauthorized upgrade attempts observed");
            List<RealtimeTestFrontend.Hello> hellos = fixture.frontend().helloList();
            RealtimeTestFrontend.Hello hello = hellos.get(hellos.size() - 1);
            require(hello.connectionId == fixture.frontend().currentConnectionId(), "client.hello came from wrong connection");
            JsonObject envelope = hello.envelope;
            require(JsonCompat.keys(envelope).equals(setOf("v", "type", "data")), "client.hello envelope keys: " + JsonCompat.keys(envelope));
            require(envelope.get("v").getAsInt() == 1, "client.hello version must be 1");
            require("client.hello".equals(envelope.get("type").getAsString()), "expected client.hello");
            JsonObject data = envelope.getAsJsonObject("data");
            require(JsonCompat.keys(data).equals(setOf("minecraftVersion", "modVersion", "deviceName")),
                    "client.hello data keys: " + JsonCompat.keys(data));
            require("1.12.2".equals(data.get("minecraftVersion").getAsString()),
                    "client.hello minecraftVersion: " + data.get("minecraftVersion"));
            require(LibriumVersion.VERSION.equals(data.get("modVersion").getAsString()),
                    "client.hello modVersion: " + data.get("modVersion"));
            String deviceName = data.get("deviceName").getAsString();
            require(!deviceName.trim().isEmpty() && deviceName.length() <= 64, "client.hello deviceName invalid");
            require(!fixture.containsCredential(envelope.toString()), "credential leaked into client.hello");
            observations.addProperty("authenticatedUpgrade", true);
            observations.addProperty("upgradePath", attempt.path);
            observations.addProperty("upgradeQueryPresent", attempt.queryPresent);
            observations.addProperty("upgradeAuthorizationHeaderPresent", attempt.authorizationHeaderPresent);
            observations.addProperty("upgradeAuthorized", attempt.authorized);
            observations.addProperty("upgradeTokenInUrl", attempt.tokenInUrl);
            observations.addProperty("helloVerified", true);
            observations.addProperty("helloConnectionId", hello.connectionId);
            observations.addProperty("helloMinecraftVersion", data.get("minecraftVersion").getAsString());
            observations.addProperty("helloModVersion", data.get("modVersion").getAsString());
            observations.addProperty("helloDeviceName", deviceName);
            observations.addProperty("helloNoCredentials", true);
            screenshot = capture(mc, "rt-04-authenticated-hello.png");
            TestProfileFixture.Run readyRun = fixture.issueRun(SERVER_ADDRESS, "minecraft:diamond", "Алмаз",
                    "Test Survival", "1.12.2");
            observations.addProperty("connectionReadyRunId", readyRun.id);
            observations.addProperty("connectionReadyGetBefore", fixture.requestCount("/mod/runs/current"));
            fixture.frontend().sendEvent("connection.ready", new JsonObject());
            sub = 1;
            return;
        }
        String readyRunId = observations.get("connectionReadyRunId").getAsString();
        if (!(LibriumRealtime.INSTANCE.state() == RealtimeState.CONNECTED
                && readyRunId.equals(service.runId()) && !service.busy)) return;
        if (waitTicks(3)) return;
        int getBefore = observations.get("connectionReadyGetBefore").getAsInt();
        require(fixture.requestCount("/mod/runs/current") == getBefore + 1,
                "connection.ready did not perform exactly one REST sync");
        require("minecraft:diamond".equals(service.targetId()), "connection.ready loaded wrong target");
        observations.addProperty("connectionReadyRestSync", true);
        observations.addProperty("connectionReadyRestFetchDelta", 1);
        setPhase(6);
    }

    private void phaseRunChanged(Minecraft mc, LibriumService service) throws Exception {
        if (sub == 0) {
            if (waitTicks(3)) return;
            TestProfileFixture.Run changed = fixture.issueRun(SERVER_ADDRESS, "minecraft:iron_pickaxe", "Железная кирка",
                    "Test Survival", "1.12.2");
            observations.addProperty("runChangedRunId", changed.id);
            observations.addProperty("runChangedGetBefore", fixture.requestCount("/mod/runs/current"));
            JsonObject data = new JsonObject();
            data.addProperty("runId", changed.id);
            data.addProperty("revision", changed.revision);
            data.addProperty("status", changed.status);
            fixture.frontend().sendEvent("run.changed", data);
            sub = 1;
            return;
        }
        String changedId = observations.get("runChangedRunId").getAsString();
        if (!(changedId.equals(service.runId()) && !service.busy)) return;
        if (waitTicks(3)) return;
        int getBefore = observations.get("runChangedGetBefore").getAsInt();
        require(fixture.requestCount("/mod/runs/current") == getBefore + 1,
                "run.changed did not perform exactly one REST sync");
        require("minecraft:iron_pickaxe".equals(service.targetId()), "run.changed loaded wrong target");
        require(LibriumRealtime.INSTANCE.state() == RealtimeState.CONNECTED, "run.changed broke realtime state");
        observations.addProperty("runChangedRestSync", true);
        observations.addProperty("runChangedRestFetchDelta", 1);
        screenshot = capture(mc, "rt-05-run-changed.png");
        setPhase(7);
    }

    private void phaseOpenRunAck(Minecraft mc, LibriumService service) throws Exception {
        if (sub == 0) {
            if (!screenClassEndsWith(mc, "ForgeLibriumScreen")) return;
            if (waitTicks(3)) return;
            TestProfileFixture.Run current = fixture.currentRun();
            require(current != null, "no current run for client.open_run");
            int getBefore = fixture.requestCount("/mod/runs/current");
            String commandId = UUID.randomUUID().toString();
            JsonObject data = new JsonObject();
            data.addProperty("commandId", commandId);
            data.addProperty("runId", current.id);
            RealtimeTestFrontend.SentEvent sent = fixture.frontend().sendEvent("client.open_run", data);
            openRunRaw = sent.raw;
            openCommandId = commandId;
            observations.addProperty("openRunGetBefore", getBefore);
            observations.addProperty("openRunCommandId", commandId);
            observations.addProperty("openRunExpectedRunId", current.id);
            sub = 1;
            return;
        }
        String currentRunId = observations.get("openRunExpectedRunId").getAsString();
        if (!(fixture.frontend().ackCount() >= 1 && mc.currentScreen instanceof ForgeRunScreen
                && currentRunId.equals(service.runId()) && !service.busy)) return;
        if (waitTicks(3)) return;
        int getBefore = observations.get("openRunGetBefore").getAsInt();
        String commandId = observations.get("openRunCommandId").getAsString();
        require(fixture.requestCount("/mod/runs/current") == getBefore + 1,
                "client.open_run did not perform exactly one REST sync");
        List<RealtimeTestFrontend.ClientAck> acks = fixture.frontend().ackList();
        require(acks.size() == 1, "expected exactly one client.command_ack");
        RealtimeTestFrontend.ClientAck ack = acks.get(0);
        JsonObject envelope = ack.envelope;
        require(JsonCompat.keys(envelope).equals(setOf("v", "type", "data")), "ACK envelope keys: " + JsonCompat.keys(envelope));
        require(envelope.get("v").getAsInt() == 1 && "client.command_ack".equals(envelope.get("type").getAsString()),
                "expected client.command_ack v1");
        JsonObject ackData = envelope.getAsJsonObject("data");
        require(JsonCompat.keys(ackData).equals(setOf("commandId", "status")), "ACK data keys: " + JsonCompat.keys(ackData));
        require(commandId.equals(ackData.get("commandId").getAsString()), "ACK commandId mismatch");
        require("opened".equals(ackData.get("status").getAsString()), "unexpected ACK status: " + ackData.get("status"));
        require(ack.connectionId == fixture.frontend().currentConnectionId(), "ACK arrived on unexpected connection");
        observations.addProperty("openRunOpenedCard", true);
        observations.addProperty("openRunRestFetchDelta", 1);
        observations.addProperty("openRunAckStatus", "opened");
        observations.addProperty("openRunAckCount", 1);
        observations.addProperty("openRunAckConnectionId", ack.connectionId);
        screenshot = capture(mc, "rt-06-open-run-ack.png");
        GuiButton back = findButton(mc.currentScreen, I18n.format("gui.back"));
        require(back != null && back.enabled, "run card back button missing");
        click(mc.currentScreen, back);
        setPhase(8);
    }

    private void phaseDuplicate(Minecraft mc, LibriumService service) throws Exception {
        if (sub == 0) {
            if (!screenClassEndsWith(mc, "ForgeLibriumScreen")) return;
            if (waitTicks(2)) return;
            GuiScreen screenBefore = mc.currentScreen;
            int ackBefore = fixture.frontend().ackCount();
            int getBefore = fixture.requestCount("/mod/runs/current");
            String runBefore = service.runId();
            observations.addProperty("duplicateAckBefore", ackBefore);
            observations.addProperty("duplicateRestBefore", getBefore);
            observations.addProperty("duplicateRunBefore", runBefore);
            fixture.frontend().sendDuplicateRaw(openRunRaw);
            duplicateScreen = screenBefore;
            sub = 1;
            return;
        }
        if (waitTicks(30)) return;
        GuiScreen screenBefore = duplicateScreen;
        int ackBefore = observations.get("duplicateAckBefore").getAsInt();
        int getBefore = observations.get("duplicateRestBefore").getAsInt();
        String runBefore = observations.get("duplicateRunBefore").getAsString();
        require(mc.currentScreen == screenBefore && mc.currentScreen instanceof ForgeLibriumScreen,
                "duplicate client.open_run changed or reopened the screen");
        require(fixture.frontend().ackCount() == ackBefore, "duplicate eventId produced another ACK");
        require(fixture.requestCount("/mod/runs/current") == getBefore, "duplicate eventId produced another REST sync");
        require(runBefore.equals(service.runId()), "duplicate eventId changed assignment state");
        int duplicates = 0;
        for (RealtimeTestFrontend.SentEvent event : fixture.frontend().sentEventList()) if (event.duplicate) duplicates++;
        require(duplicates == 1, "duplicate raw event was not sent once");
        observations.addProperty("duplicateNoSecondEffect", true);
        observations.addProperty("duplicateAckCountUnchanged", true);
        observations.addProperty("duplicateRestCountUnchanged", true);
        observations.addProperty("duplicateScreenPreserved", true);
        observations.addProperty("duplicateRawSends", duplicates);
        screenshot = capture(mc, "rt-07-duplicate-ignored.png");
        setPhase(9);
    }

    private void phaseDisconnectReconnect(Minecraft mc, LibriumService service) throws Exception {
        if (sub == 0) {
            TestProfileFixture.Run reconnectRun = fixture.issueRun(SERVER_ADDRESS, "minecraft:gold_ingot", "Золотой слиток",
                    "Test Survival", "1.12.2");
            observations.addProperty("reconnectRunId", reconnectRun.id);
            int connectionsBefore = fixture.frontend().connectionCount();
            int attemptsBefore = fixture.frontend().upgradeAttempts();
            int hellosBefore = fixture.frontend().helloCount();
            int getBefore = fixture.requestCount("/mod/runs/current");
            observations.addProperty("reconnectGetBefore", getBefore);
            observations.addProperty("reconnectConnectionsBefore", connectionsBefore);
            observations.addProperty("reconnectAttemptsBefore", attemptsBefore);
            observations.addProperty("reconnectHellosBefore", hellosBefore);
            fixture.frontend().abortCurrent();
            sub = 1;
            return;
        }
        if (sub == 1) {
            int connectionsBefore = observations.get("reconnectConnectionsBefore").getAsInt();
            int attemptsBefore = observations.get("reconnectAttemptsBefore").getAsInt();
            int hellosBefore = observations.get("reconnectHellosBefore").getAsInt();
            if (!(fixture.frontend().connectionCount() == connectionsBefore + 1
                    && fixture.frontend().helloCount() == hellosBefore + 1)) return;
            if (waitTicks(5)) return;
            require(fixture.frontend().upgradeAttempts() == attemptsBefore + 1,
                    "abrupt disconnect did not create exactly one reconnect upgrade");
            require(fixture.frontend().currentConnectionActive(), "reconnected WebSocket is not active");
            RealtimeTestFrontend.UpgradeAttempt attempt = fixture.frontend().lastUpgradeAttempt();
            require(attempt != null && !attempt.queryPresent && attempt.authorizationHeaderPresent
                    && attempt.authorized && !attempt.tokenInUrl, "reconnect handshake audit failed");
            List<RealtimeTestFrontend.Hello> hellos = fixture.frontend().helloList();
            RealtimeTestFrontend.Hello hello = hellos.get(hellos.size() - 1);
            require(hello.connectionId == fixture.frontend().currentConnectionId()
                    && "client.hello".equals(hello.envelope.get("type").getAsString()),
                    "reconnect did not send client.hello on the new connection");
            int getBefore = observations.get("reconnectGetBefore").getAsInt();
            require(fixture.requestCount("/mod/runs/current") == getBefore,
                    "unexpected REST fetch before reconnect connection.ready");
            observations.addProperty("abruptDisconnectReconnected", true);
            observations.addProperty("reconnectHelloSent", true);
            observations.addProperty("reconnectNoFetchBeforeReady", true);
            observations.addProperty("reconnectUpgradeAttemptsDelta", 1);
            fixture.frontend().sendEvent("connection.ready", new JsonObject());
            sub = 2;
            return;
        }
        String reconnectRunId = observations.get("reconnectRunId").getAsString();
        if (!(LibriumRealtime.INSTANCE.state() == RealtimeState.CONNECTED
                && reconnectRunId.equals(service.runId()) && !service.busy)) return;
        if (waitTicks(3)) return;
        int getBefore = observations.get("reconnectGetBefore").getAsInt();
        require(fixture.requestCount("/mod/runs/current") == getBefore + 1,
                "reconnect connection.ready did not perform exactly one REST sync");
        require("minecraft:gold_ingot".equals(service.targetId()), "reconnect loaded wrong target");
        observations.addProperty("reconnectRestSync", true);
        observations.addProperty("reconnectRestFetchDelta", 1);
        screenshot = capture(mc, "rt-08-reconnected.png");
        setPhase(10);
    }

    private void phaseSupersede(Minecraft mc, LibriumService service) throws Exception {
        if (sub == 0) {
            int connectionsBefore = fixture.frontend().connectionCount();
            int attemptsBefore = fixture.frontend().upgradeAttempts();
            String runBefore = service.runId();
            JsonObject data = new JsonObject();
            data.addProperty("reason", "new_connection");
            fixture.frontend().sendEvent("connection.superseded", data);
            observations.addProperty("supersededConnectionsBefore", connectionsBefore);
            observations.addProperty("supersededAttemptsBefore", attemptsBefore);
            observations.addProperty("supersededRunBefore", runBefore);
            sub = 1;
            return;
        }
        if (sub == 1) {
            if (LibriumRealtime.INSTANCE.state() != RealtimeState.SESSION_SUPERSEDED) return;
            if (waitTicks(45)) return;
            int connectionsBefore = observations.get("supersededConnectionsBefore").getAsInt();
            int attemptsBefore = observations.get("supersededAttemptsBefore").getAsInt();
            require(fixture.frontend().connectionCount() == connectionsBefore,
                    "superseded state opened another connection");
            require(fixture.frontend().upgradeAttempts() == attemptsBefore,
                    "superseded state attempted reconnect");
            require(service.hasStoredSession(), "superseded state cleared the stored session");
            require("TestRunner".equals(service.nickname), "superseded state cleared the nickname");
            require(observations.get("supersededRunBefore").getAsString().equals(service.runId()),
                    "superseded state cleared the current run");
            GuiButton reconnect = mc.currentScreen == null ? null
                    : findButtonById(mc.currentScreen, ForgeLibriumScreen.RECONNECT_BUTTON);
            require(reconnect != null && reconnect.visible && reconnect.enabled,
                    "superseded resume button is not available");
            observations.addProperty("supersededPausesReconnect", true);
            observations.addProperty("supersededRetainsSession", true);
            observations.addProperty("supersededResumeButtonVisible", true);
            screenshot = capture(mc, "rt-09-superseded.png");
            click(mc.currentScreen, reconnect);
            int hellosBefore = fixture.frontend().helloCount();
            observations.addProperty("supersededHellosBefore", hellosBefore);
            sub = 2;
            return;
        }
        if (sub == 2) {
            int connectionsBefore = observations.get("supersededConnectionsBefore").getAsInt();
            int attemptsBefore = observations.get("supersededAttemptsBefore").getAsInt();
            int hellosBefore = observations.get("supersededHellosBefore").getAsInt();
            if (!(fixture.frontend().connectionCount() == connectionsBefore + 1
                    && fixture.frontend().helloCount() == hellosBefore + 1)) return;
            if (waitTicks(5)) return;
            require(fixture.frontend().upgradeAttempts() == attemptsBefore + 1,
                    "explicit resume did not create one upgrade");
            RealtimeTestFrontend.UpgradeAttempt attempt = fixture.frontend().lastUpgradeAttempt();
            require(attempt != null && attempt.authorizationHeaderPresent && attempt.authorized && !attempt.tokenInUrl,
                    "resume handshake audit failed");
            observations.addProperty("explicitResumeReconnected", true);
            int getBefore = fixture.requestCount("/mod/runs/current");
            observations.addProperty("resumedGetBefore", getBefore);
            fixture.frontend().sendEvent("connection.ready", new JsonObject());
            sub = 3;
            return;
        }
        String runBefore = observations.get("supersededRunBefore").getAsString();
        if (!(LibriumRealtime.INSTANCE.state() == RealtimeState.CONNECTED
                && runBefore.equals(service.runId()) && !service.busy)) return;
        if (waitTicks(3)) return;
        int getBefore = observations.get("resumedGetBefore").getAsInt();
        require(fixture.requestCount("/mod/runs/current") == getBefore + 1,
                "explicit resume connection.ready did not sync via REST");
        observations.addProperty("explicitResumeRestSync", true);
        setPhase(11);
    }

    private void phaseRevoke(Minecraft mc, LibriumService service) throws Exception {
        if (sub == 0) {
            fixture.revokeSession();
            int connectionsBefore = fixture.frontend().connectionCount();
            int attemptsBefore = fixture.frontend().upgradeAttempts();
            JsonObject data = new JsonObject();
            data.addProperty("reason", "device_revoked");
            fixture.frontend().sendEvent("connection.revoked", data);
            observations.addProperty("revokedConnectionsBefore", connectionsBefore);
            observations.addProperty("revokedAttemptsBefore", attemptsBefore);
            sub = 1;
            return;
        }
        if (sub == 1) {
            if (!(LibriumRealtime.INSTANCE.state() == RealtimeState.DEVICE_REVOKED
                    && !service.hasStoredSession() && service.nickname.isEmpty() && service.runId().isEmpty())) return;
            if (waitTicks(45)) return;
            int connectionsBefore = observations.get("revokedConnectionsBefore").getAsInt();
            int attemptsBefore = observations.get("revokedAttemptsBefore").getAsInt();
            require(fixture.frontend().connectionCount() == connectionsBefore,
                    "revoked state opened another connection");
            require(fixture.frontend().upgradeAttempts() == attemptsBefore,
                    "revoked state attempted reconnect");
            JsonObject config = parseObject(new String(Files.readAllBytes(configPath), StandardCharsets.UTF_8));
            require(!config.has("accessToken"), "revoked state persisted an access token");
            require(string(config, "refreshToken").isEmpty(), "revoked state left refresh token in config");
            observations.addProperty("revokedClearsSession", true);
            observations.addProperty("revokedNoReconnect", true);
            observations.addProperty("revokedClearsRun", true);
            observations.addProperty("revokedConfigTokenCleared", true);
            screenshot = capture(mc, "rt-10-revoked.png");
            finish(mc);
        }
    }

    private void tickRestore(Minecraft mc, LibriumService service) throws Exception {
        if (phase == 100) {
            if (!(mc.currentScreen instanceof GuiMainMenu)) return;
            if (!service.hasStoredSession()) return;
            if (fixture.requestCount("/mod/auth/refresh") < 1) return;
            if (waitTicks(12)) return;
            String site = "http://127.0.0.1:" + fixture.port();
            String api = site + "/speedruns";
            require(site.equals(service.site), "restored effective site is not the isolated fixture");
            require(api.equals(service.api), "restored effective API is not the isolated fixture");
            require(service.hasStoredSession(), "refresh-only session was not restored");
            require(fixture.requestCount("/mod/auth/refresh") == 1,
                    "refresh-only startup must perform exactly one refresh, got " + fixture.requestCount("/mod/auth/refresh"));
            observations.addProperty("restoredEffectiveLoopbackVerified", true);
            observations.addProperty("restoredRefreshRequestCount", fixture.requestCount("/mod/auth/refresh"));
            phase = 101;
            return;
        }
        if (phase == 101) {
            if (!"TestRunner".equals(service.nickname) || service.busy) return;
            if (fixture.frontend().helloCount() < 1 || fixture.frontend().connectionCount() < 1) return;
            if (waitTicks(5)) return;
            require(fixture.requestCount("/mod/auth/me") >= 1, "restored account was not verified through /mod/auth/me");
            observations.addProperty("restoredNickname", service.nickname);
            observations.addProperty("restoredMeRequestCount", fixture.requestCount("/mod/auth/me"));
            require(fixture.frontend().allUpgradeAttemptsAuthorized(), "restored upgrade was not authenticated");
            RealtimeTestFrontend.UpgradeAttempt attempt = fixture.frontend().lastUpgradeAttempt();
            require(attempt != null && !attempt.queryPresent && attempt.authorizationHeaderPresent
                    && attempt.authorized && !attempt.tokenInUrl, "restored handshake audit failed");
            List<RealtimeTestFrontend.Hello> hellos = fixture.frontend().helloList();
            RealtimeTestFrontend.Hello hello = hellos.get(hellos.size() - 1);
            require(hello.connectionId == fixture.frontend().currentConnectionId(),
                    "restored client.hello came from wrong connection");
            require("client.hello".equals(hello.envelope.get("type").getAsString()), "restored client.hello missing");
            require("1.12.2".equals(hello.envelope.getAsJsonObject("data").get("minecraftVersion").getAsString()),
                    "restored hello minecraftVersion mismatch");
            require(LibriumVersion.VERSION.equals(hello.envelope.getAsJsonObject("data").get("modVersion").getAsString()),
                    "restored hello modVersion mismatch");
            require(!fixture.containsCredential(hello.envelope.toString()), "credential leaked into restored hello");
            observations.addProperty("restoredAuthenticatedUpgrade", true);
            observations.addProperty("restoredHelloSent", true);
            observations.addProperty("restoredUpgradePath", attempt.path);
            observations.addProperty("restoredTokenInUrl", attempt.tokenInUrl);
            TestProfileFixture.Run restoredRun = fixture.issueRun(SERVER_ADDRESS, "minecraft:emerald", "Изумруд",
                    "Test Survival", "1.12.2");
            observations.addProperty("restoredRunId", restoredRun.id);
            int getBefore = fixture.requestCount("/mod/runs/current");
            observations.addProperty("restoredGetBefore", getBefore);
            fixture.frontend().sendEvent("connection.ready", new JsonObject());
            phase = 102;
            return;
        }
        if (phase == 102) {
            String runId = observations.get("restoredRunId").getAsString();
            if (!(LibriumRealtime.INSTANCE.state() == RealtimeState.CONNECTED
                    && runId.equals(service.runId()) && !service.busy)) return;
            if (waitTicks(3)) return;
            int getBefore = observations.get("restoredGetBefore").getAsInt();
            require(fixture.requestCount("/mod/runs/current") == getBefore + 1,
                    "restored connection.ready did not sync via REST");
            JsonObject config = parseObject(new String(Files.readAllBytes(configPath), StandardCharsets.UTF_8));
            require(!config.has("accessToken"), "restored config persisted an access token");
            require(!string(config, "refreshToken").isEmpty(), "restored config lost refresh token");
            observations.addProperty("restoredRealtimeConnected", true);
            observations.addProperty("restoredRestSync", true);
            observations.addProperty("configStillRefreshOnly", true);
            observations.addProperty("separateJvmSessionRestore", true);
            screenshot = capture(mc, "restore-01-connected.png");
            finish(mc);
        }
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
        if (currentPhase == 9 || currentPhase == 10) return 2400;
        if (currentPhase == 100 || currentPhase == 101 || currentPhase == 102) return 2400;
        return 1200;
    }

    void fail(Throwable failure) {
        LOGGER.error("Forge realtime profile failed in phase " + phase, failure);
        observations.addProperty("profileError", String.valueOf(failure));
        finish(Minecraft.getMinecraft());
    }

    private void finish(Minecraft mc) {
        if (finished) return;
        finished = true;
        try {
            observations.addProperty("minecraftVersion", "1.12.2");
            observations.addProperty("forgeVersion", ForgeVersion.getVersion());
            observations.addProperty("loaderMinecraftVersion", Loader.MC_VERSION);
            observations.addProperty("modVersion", LibriumVersion.VERSION);
            observations.addProperty("productModId", LibriumForgeMod.MOD_ID);
            observations.addProperty("javaVersion", System.getProperty("java.version"));
            observations.addProperty("javaVendor", System.getProperty("java.vendor"));
            observations.addProperty("productInitialized", LibriumForgeMod.clientInitialized());
            observations.addProperty("screenshot", screenshot);
            observations.addProperty("realtimeState", LibriumRealtime.INSTANCE.state().name());
            observations.addProperty("realtimeTransportClass", realtimeTransportClass());
            if (fixture != null) {
                observations.add("realtimeAudit", fixture.frontend().observationSummary());
                JsonArray requests = new JsonArray();
                for (TestProfileFixture.RecordedRequest request : fixture.requests()) {
                    requests.add(request.method + " " + request.path + " -> " + request.status);
                }
                observations.add("requests", requests);
                observations.addProperty("fixtureRequestCount", fixture.requests().size());
            }
            observations.addProperty("completed", !observations.has("profileError"));
            String fileName = "realtime-seed".equals(mode) ? "realtime-seed-observations.json"
                    : "realtime-restore".equals(mode) ? "session-restore-observations.json"
                    : "realtime-observations.json";
            Files.write(artifactDir.resolve(fileName),
                    new GsonBuilder().setPrettyPrinting().create().toJson(observations).getBytes(StandardCharsets.UTF_8));
            LOGGER.info("Forge test profile observation written: {}", artifactDir);
        } catch (Exception failure) {
            LOGGER.error("Cannot write realtime profile observations", failure);
        }
        if (fixture != null) fixture.close();
        if (mc != null) mc.shutdown();
    }

    private static String realtimeTransportClass() {
        try {
            Field field = LibriumRealtime.class.getDeclaredField("transport");
            field.setAccessible(true);
            Object value = field.get(LibriumRealtime.INSTANCE);
            return value == null ? "" : value.getClass().getName();
        } catch (Exception ignored) {
            return "";
        }
    }

    private String capture(Minecraft mc, String name) {
        try {
            java.awt.image.BufferedImage image = net.minecraft.util.ScreenShotHelper.createScreenshot(
                    mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
            javax.imageio.ImageIO.write(image, "PNG", artifactDir.resolve(name).toFile());
        } catch (Exception failure) {
            LOGGER.warn("Cannot capture realtime screenshot {}", name, failure);
        }
        return name;
    }

    private void verifyConfigOnDisk(String site, String api, boolean allowRefresh) throws Exception {
        require(Files.isRegularFile(configPath), "isolated config is missing: " + configPath);
        JsonObject root = parseObject(new String(Files.readAllBytes(configPath), StandardCharsets.UTF_8));
        require(site.equals(string(root, "site")) && api.equals(string(root, "api")),
                "config addresses are not the isolated loopback API");
        require(!root.has("accessToken"), "config must not contain an access token");
        if (!allowRefresh) require(string(root, "refreshToken").isEmpty(), "fresh config session must be empty");
    }

    private static JsonObject parseObject(String raw) {
        JsonElement parsed = new JsonParser().parse(raw);
        return parsed.getAsJsonObject();
    }

    private static String string(JsonObject object, String key) {
        return object.has(key) && object.get(key).isJsonPrimitive() ? object.get(key).getAsString() : "";
    }

    private static Set<String> setOf(String... values) {
        java.util.HashSet<String> result = new java.util.HashSet<String>();
        for (String value : values) result.add(value);
        return result;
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

    private static int optionalIntProperty(String key, int fallback) {
        String value = System.getProperty(key, "").trim();
        return value.isEmpty() ? fallback : Integer.parseInt(value);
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
        for (GuiButton button : buttons(screen)) if (button.id == id) return button;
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
