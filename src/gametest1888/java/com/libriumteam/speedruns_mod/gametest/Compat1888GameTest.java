package com.libriumteam.speedruns_mod.gametest;

import static com.libriumteam.speedruns_mod.gametest.SpeedrunsClientGameTest.assertEqualsCount;
import static com.libriumteam.speedruns_mod.gametest.SpeedrunsClientGameTest.clickLabel;
import static com.libriumteam.speedruns_mod.gametest.SpeedrunsClientGameTest.eventCalls;
import static com.libriumteam.speedruns_mod.gametest.SpeedrunsClientGameTest.findButton;
import static com.libriumteam.speedruns_mod.gametest.SpeedrunsClientGameTest.hudTitle;
import static com.libriumteam.speedruns_mod.gametest.SpeedrunsClientGameTest.itemCount;
import static com.libriumteam.speedruns_mod.gametest.SpeedrunsClientGameTest.labels;
import static com.libriumteam.speedruns_mod.gametest.SpeedrunsClientGameTest.pairViaUi;
import static com.libriumteam.speedruns_mod.gametest.SpeedrunsClientGameTest.require;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.libriumteam.speedruns_mod.client.LibriumService;
import com.libriumteam.speedruns_mod.client.RunScreen;
import com.libriumteam.speedruns_mod.client.TargetItem;
import com.libriumteam.speedruns_mod.integration.ClientRuntime;
import com.libriumteam.speedruns_mod.integration.LocalLibriumBackend;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Opt-in compatibility probe for Minecraft 26.4.1 + Fabric Loader 0.20.1 against controlled
 * official vanilla dedicated servers. The direct run has no VFP on the classpath; the VFP runs
 * append ViaFabricPlus 5.2.2 only to their isolated client test classpath and select the
 * configured protocol through the public VFP API on the client thread.
 */
public final class Compat1888GameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("speedruns-mod-gametest-1888");

    @Override
    public void runTest(ClientGameTestContext context) {
        String suite = System.getProperty("speedruns.test.suite", "compat1888-direct");
        String mode = System.getProperty("speedruns.test.compatMode", "direct");
        boolean expectVfp = Boolean.parseBoolean(System.getProperty("speedruns.test.compatVfpExpected", "false"));
        int apiPort = Integer.parseInt(System.getProperty("speedruns.test.apiPort", "0"));
        int legacyPort = Integer.parseInt(System.getProperty("speedruns.test.legacyPort", "0"));
        String address = "127.0.0.1:" + legacyPort;
        Path artifactDir = Path.of(System.getProperty("speedruns.test.artifactDir", "build/ci/client-metadata"));
        Path legacyServerJar = Path.of(System.getProperty("speedruns.test.legacyServerJar", ""));
        String serverVersion = System.getProperty("speedruns.test.legacyServerVersion", "1.8.8");
        String protocolField = System.getProperty("speedruns.test.vfpProtocolField", "v1_8");
        int expectedProtocol = Integer.parseInt(System.getProperty("speedruns.test.expectedVfpProtocol", "47"));
        String serverJavaProperty = System.getProperty("speedruns.test.legacyServerJava", "");
        Path serverJava = serverJavaProperty.isBlank() ? defaultJavaExecutable() : Path.of(serverJavaProperty);
        GameEvidence evidence = new GameEvidence(suite);
        JsonObject observations = new JsonObject();
        List<String> screenshotNames = new ArrayList<>();
        OfficialVanillaServer legacyServer = new OfficialVanillaServer(legacyServerJar, legacyPort,
                Path.of(FabricLoader.getInstance().getGameDir().toString(), "legacy-server"), serverVersion, serverJava);
        LocalLibriumBackend api = null;
        Throwable failure = null;
        try {
            Files.createDirectories(artifactDir);
            observations.addProperty("suite", suite);
            observations.addProperty("mode", mode);
            observations.addProperty("generatedAt", Instant.now().toString());
            observations.addProperty("pid", ProcessHandle.current().pid());
            observations.addProperty("gameDir", FabricLoader.getInstance().getGameDir().getFileName().toString());
            observations.addProperty("minecraftVersion", ClientRuntime.minecraftVersion());
            observations.addProperty("modVersion", ClientRuntime.speedrunsModVersion());
            observations.addProperty("fabricLoaderVersion", ClientRuntime.loaderVersion());
            observations.addProperty("fabricApiVersion", ClientRuntime.fabricApiVersion());
            observations.addProperty("javaVersion", System.getProperty("java.version"));
            observations.addProperty("apiPort", apiPort);
            observations.addProperty("legacyServerPort", legacyPort);
            observations.addProperty("legacyServerAddress", address);
            observations.addProperty("serverVersion", serverVersion);
            observations.addProperty("serverJava", serverJava.toString());
            observations.addProperty("legacyServerJar", legacyServerJar.toString());
            observations.addProperty("legacyServerJarSha1", System.getProperty("speedruns.test.legacyServerSha1", ""));
            observations.addProperty("legacyServerJarSha256", System.getProperty("speedruns.test.legacyServerSha256", ""));
            observations.addProperty("vfpProtocolField", protocolField);
            observations.addProperty("expectedVfpProtocol", expectedProtocol);
            observations.addProperty("vfpExpected", expectVfp);
            observations.addProperty("vfpLoaded", FabricLoader.getInstance().isModLoaded("viafabricplus"));
            observations.addProperty("vfpVersion", ClientRuntime.optionalModVersion("viafabricplus"));
            observations.addProperty("vfpSha256", System.getProperty("speedruns.test.expectedVfpSha256", ""));
            observations.addProperty("productionApiAllowed", false);
            observations.addProperty("loopbackOnly", true);

            ClientRuntime.writeArtifact(suite, artifactDir);
            context.waitForScreen(TitleScreen.class);
            context.waitFor(client -> client.gui.overlay() == null, 100);
            context.waitTicks(10);

            final JsonObject obs = observations;
            evidence.check("COMPAT1888-RUNTIME", "Isolated 26.4.1/Fabric 0.20.1 runtime uses only loopback config and expected VFP presence", () -> {
                ClientRuntime.requireExpectedRuntime(false);
                require(apiPort > 0 && legacyPort > 0 && apiPort != legacyPort, "compat1888 requires two unique loopback ports");
                require(legacyServerJar.toFile().isFile(), "verified vanilla " + serverVersion + " server jar is missing: " + legacyServerJar);
                require(serverJava.toFile().isFile(), "configured vanilla server Java executable is missing: " + serverJava);
                Path config = FabricLoader.getInstance().getConfigDir().resolve("librium-speedruns.json");
                require(Files.isRegularFile(config), "isolated loopback config was not prepared at " + config);
                JsonObject configJson = JsonParser.parseString(Files.readString(config, StandardCharsets.UTF_8)).getAsJsonObject();
                String expectedSite = "http://127.0.0.1:" + apiPort;
                require(expectedSite.equals(configJson.get("site").getAsString()), "profile config site is not the isolated loopback API");
                require((expectedSite + "/speedruns").equals(configJson.get("api").getAsString()), "profile config api is not the isolated loopback API");
                require(configJson.get("refreshToken").getAsString().isEmpty(), "profile config must start with an empty test session");
                boolean loaded = FabricLoader.getInstance().isModLoaded("viafabricplus");
                require(loaded == expectVfp, "VFP presence mismatch: loaded=" + loaded + " expected=" + expectVfp);
                if (expectVfp) {
                    String expectedVersion = System.getProperty("speedruns.test.expectedVfpVersion", "5.2.2");
                    require(expectedVersion.equals(ClientRuntime.optionalModVersion("viafabricplus")),
                            "unexpected VFP version: " + ClientRuntime.optionalModVersion("viafabricplus"));
                }
                obs.add("runtime", ClientRuntime.snapshot());
                obs.addProperty("isolatedConfigLoopback", true);
                obs.addProperty("initialRefreshTokenEmpty", true);
            });

            if (expectVfp) {
                String protocolCheckId = "COMPAT1888-VFP-PROTOCOL-" + expectedProtocol;
                evidence.check(protocolCheckId, "Public ViaFabricPlus API selects " + protocolField
                        + " (protocol " + expectedProtocol + ") for vanilla " + serverVersion + " on the client thread", () -> {
                    JsonObject selected = context.computeOnClient(client -> {
                        try {
                            return selectVfpProtocol(protocolField);
                        } catch (Exception reflectFailure) {
                            throw new RuntimeException(reflectFailure);
                        }
                    });
                    obs.add("vfpSelectedProtocol", selected);
                    require(selected.has("field") && protocolField.equals(selected.get("field").getAsString()),
                            "VFP selected unexpected protocol field: " + selected);
                    require(selected.has("protocol") && selected.get("protocol").getAsInt() == expectedProtocol,
                            "VFP did not select protocol " + expectedProtocol + ": " + selected);
                    require(selected.has("includedVersions")
                                    && selected.get("includedVersions").toString().contains("\"" + serverVersion + "\""),
                            "selected VFP protocol does not include server " + serverVersion + ": " + selected);
                });
            }

            String serverCheckId = "COMPAT1888-SERVER-" + serverVersion.replace(".", "");
            evidence.check(serverCheckId, "Official vanilla " + serverVersion + " dedicated server starts on loopback", () -> {
                legacyServer.start();
                obs.addProperty("serverDone", true);
                obs.add("serverStartupLines", legacyServer.startupLines());
            });

            api = new LocalLibriumBackend(20, apiPort, ClientRuntime.minecraftVersion());
            final LocalLibriumBackend backend = api;
            obs.addProperty("api", backend.baseUrl());
            LibriumService service = LibriumService.INSTANCE;
            Field browserField = LibriumService.class.getDeclaredField("verificationBrowser");
            browserField.setAccessible(true);
            browserField.set(service, (LibriumService.UriBrowser) uri -> { });

            evidence.check("COMPAT1888-PAIR-UI", "Real Librium UI links the test account through the loopback fixture", () -> {
                pairViaUi(context, backend, service);
                require(service.hasStoredSession() && "TestRunner".equals(service.nickname),
                        "UI pairing did not establish TestRunner");
                require(backend.requests("/mod/auth/device").size() == 1
                                && backend.requests("/mod/auth/token").size() == 1
                                && backend.requests("/mod/auth/me").size() == 1,
                        "unexpected pairing request counts");
                obs.addProperty("uiPairingCompleted", true);
                obs.addProperty("nickname", service.nickname);
            });

            if ("direct".equals(mode)) {
                runDirect(context, evidence, backend, service, legacyServer, address, observations, screenshotNames);
            } else if ("vfp".equals(mode)) {
                runVfp(context, evidence, backend, service, legacyServer, address, observations, screenshotNames);
            } else if ("legacy-grass".equals(mode)) {
                runLegacyGrass(context, evidence, backend, service, legacyServer, address, observations, screenshotNames);
            } else if ("era".equals(mode)) {
                runEra(context, evidence, backend, service, legacyServer, address, observations, screenshotNames);
            } else {
                throw new IllegalArgumentException("Unknown compat1888 mode: " + mode);
            }

            evidence.complete();
        } catch (Throwable error) {
            failure = error;
            observations.addProperty("unexpectedError", String.valueOf(error));
            LOGGER.error("compat1888 {} failed", mode, error);
            if (error instanceof Error fatal) throw fatal;
            if (error instanceof RuntimeException runtimeFailure) throw runtimeFailure;
            throw new RuntimeException(error);
        } finally {
            try {
                context.runOnClient(client -> {
                    if (client.player != null) client.disconnectFromWorld(Component.literal("compat1888 cleanup"));
                });
                context.waitFor(client -> client.player == null && client.level == null, 200);
            } catch (Throwable cleanupWorld) {
                observations.addProperty("cleanupWorldNote", String.valueOf(cleanupWorld));
            }
            try {
                context.setScreen(TitleScreen::new);
                context.waitForScreen(TitleScreen.class);
            } catch (Throwable cleanupScreen) {
                observations.addProperty("cleanupScreenNote", String.valueOf(cleanupScreen));
            }
            legacyServer.stop();
            try {
                Path copiedLog = artifactDir.resolve("server-console-" + suite + ".log");
                if (legacyServer.logFile != null && Files.isRegularFile(legacyServer.logFile)) {
                    Files.copy(legacyServer.logFile, copiedLog, StandardCopyOption.REPLACE_EXISTING);
                    observations.addProperty("serverLog", copiedLog.getFileName().toString());
                }
            } catch (IOException copyFailure) {
                observations.addProperty("serverLogCopyError", String.valueOf(copyFailure));
            }
            observations.addProperty("serverExitCode", legacyServer.exitCode());
            observations.add("serverObservedLines", legacyServer.observedLines());
            if (api != null) {
                try {
                    observations.addProperty("backendRequestCount", api.requests().size());
                    api.close();
                } catch (Throwable closeFailure) {
                    observations.addProperty("backendCloseNote", String.valueOf(closeFailure));
                }
            }
            JsonArray shots = new JsonArray();
            for (String shot : screenshotNames) shots.add(shot);
            observations.add("screenshots", shots);
            observations.addProperty("completed", failure == null);
            observations.addProperty("completedAt", Instant.now().toString());
            try {
                String observationFile = "compat1888-" + ("era".equals(mode) ? suite : mode) + "-observations.json";
                Files.writeString(artifactDir.resolve(observationFile),
                        new GsonBuilder().setPrettyPrinting().create().toJson(observations), StandardCharsets.UTF_8);
            } catch (IOException writeFailure) {
                LOGGER.error("Failed to write compat1888 observations", writeFailure);
            }
            evidence.writeJUnit();
        }
    }

    private static void runDirect(ClientGameTestContext context, GameEvidence evidence, LocalLibriumBackend api,
                                  LibriumService service, OfficialVanillaServer legacyServer, String address,
                                  JsonObject observations, List<String> screenshots) {
        AtomicReference<LocalLibriumBackend.Run> runRef = new AtomicReference<>();
        evidence.check("COMPAT1888-DIRECT-CARD", "Librium card loads minecraft:diamond assignment targeted at vanilla 1.8.8", () -> {
            LocalLibriumBackend.Run run = api.issueModRun(new LocalLibriumBackend.Scenario(
                    address, "minecraft:diamond", "Алмаз", "Test Survival", catalogVersion()));
            runRef.set(run);
            clickLabel(context, "Ваше задание");
            context.waitForScreen(RunScreen.class);
            context.waitFor(client -> run.id.equals(service.runId()) && "minecraft:diamond".equals(service.targetId()) && !service.busy, 400);
            context.waitTicks(5);
            require(TargetItem.resolve("minecraft:diamond", catalogVersion()) == Items.DIAMOND, "diamond target does not resolve to minecraft:diamond");
            Path screenshot = context.takeScreenshot("compat1888-direct-card");
            screenshots.add(screenshot.getFileName().toString());
            context.waitTicks(1);
            IconPixels pixels = context.computeOnClient(client -> classifyIcon(client, screenshot));
            require(pixels.teal >= ICON_PIXEL_THRESHOLD, "diamond card rendered no teal icon signature: " + pixels);
            JsonObject card = new JsonObject();
            card.addProperty("runId", run.id);
            card.addProperty("targetId", run.targetId);
            card.addProperty("targetName", run.targetName);
            card.addProperty("address", run.address);
            card.addProperty("catalogVersion", run.version);
            card.addProperty("resolvedItemId", BuiltInRegistries.ITEM.getKey(TargetItem.resolve(run.targetId, run.version)).toString());
            card.addProperty("screenshot", screenshot.getFileName().toString());
            card.addProperty("tealPixels", pixels.teal);
            observations.add("card", card);
        });
        evidence.check("COMPAT1888-DIRECT-REJECTED", "Direct 26.4.1 -> 1.8.8 click reaches DisconnectedScreen with no join and no start/finish", () -> {
            LocalLibriumBackend.Run run = runRef.get();
            require(run != null, "direct control requires the card run");
            clickLabel(context, "Начать и подключиться");
            context.waitFor(client -> client.gui.screen() instanceof DisconnectedScreen, 600);
            context.waitTicks(5);
            boolean notJoined = context.computeOnClient(client -> client.player == null && client.level == null);
            JsonObject screen = context.computeOnClient(Compat1888GameTest::screenState);
            require(notJoined, "direct control joined a world despite incompatible protocol");
            Path screenshot = context.takeScreenshot("compat1888-direct-disconnected");
            screenshots.add(screenshot.getFileName().toString());
            assertEqualsCount(0, api.requests("/mod/runs/" + run.id + "/events").size(), "direct control event requests");
            require(!service.running(), "direct control started a run");
            require(!legacyServer.hasLineContaining("Player0 joined the game")
                            && !legacyServer.hasLineContaining("logged in"),
                    "direct control unexpectedly reached server login: " + legacyServer.observedLines());
            JsonObject direct = new JsonObject();
            direct.addProperty("runId", run.id);
            direct.addProperty("disconnectedScreen", true);
            direct.addProperty("notJoined", notJoined);
            direct.addProperty("startEvents", 0);
            direct.addProperty("finishEvents", 0);
            direct.addProperty("serverJoined", false);
            direct.addProperty("screenshot", screenshot.getFileName().toString());
            direct.add("screenState", screen);
            observations.add("directControl", direct);
        });
    }

    private static void runVfp(ClientGameTestContext context, GameEvidence evidence, LocalLibriumBackend api,
                               LibriumService service, OfficialVanillaServer legacyServer, String address,
                               JsonObject observations, List<String> screenshots) {
        AtomicReference<LocalLibriumBackend.Run> runRef = new AtomicReference<>();
        evidence.check("COMPAT1888-VFP-CARD", "ViaFabricPlus card shows exact minecraft:diamond id and real diamond icon", () -> {
            LocalLibriumBackend.Run run = api.issueModRun(new LocalLibriumBackend.Scenario(
                    address, "minecraft:diamond", "Алмаз", "Test Survival", catalogVersion()));
            runRef.set(run);
            clickLabel(context, "Ваше задание");
            context.waitForScreen(RunScreen.class);
            context.waitFor(client -> run.id.equals(service.runId()) && "minecraft:diamond".equals(service.targetId()) && !service.busy, 400);
            context.waitTicks(5);
            Item resolved = TargetItem.resolve("minecraft:diamond", catalogVersion());
            require(resolved == Items.DIAMOND, "diamond target resolved to " + BuiltInRegistries.ITEM.getKey(resolved));
            String displayName = TargetItem.name("minecraft:diamond", "Алмаз", catalogVersion()).getString();
            require(!displayName.isBlank() && !displayName.equals("minecraft:diamond"),
                    "diamond display name resolved incorrectly: " + displayName);
            Path screenshot = context.takeScreenshot("compat1888-vfp-card");
            screenshots.add(screenshot.getFileName().toString());
            context.waitTicks(1);
            IconPixels pixels = context.computeOnClient(client -> classifyIcon(client, screenshot));
            require(pixels.teal >= ICON_PIXEL_THRESHOLD, "diamond card rendered no teal icon signature: " + pixels);
            JsonObject card = new JsonObject();
            card.addProperty("runId", run.id);
            card.addProperty("targetId", run.targetId);
            card.addProperty("targetName", run.targetName);
            card.addProperty("address", run.address);
            card.addProperty("catalogVersion", run.version);
            card.addProperty("resolvedItemId", BuiltInRegistries.ITEM.getKey(resolved).toString());
            card.addProperty("displayName", displayName);
            card.addProperty("screenshot", screenshot.getFileName().toString());
            card.addProperty("tealPixels", pixels.teal);
            card.add("labels", toJsonArray(labels(context.computeOnClient(client -> client.gui.screen()))));
            observations.add("card", card);
        });
        evidence.check("COMPAT1888-VFP-CONNECT-START", "Real click joins vanilla 1.8.8, server log confirms Player0 and one accepted start", () -> {
            LocalLibriumBackend.Run run = runRef.get();
            require(run != null, "VFP card run is missing");
            clickLabel(context, "Начать и подключиться");
            context.waitFor(client -> client.player != null && client.level != null, 1_200);
            context.waitFor(client -> service.running() && "running".equals(service.runStatus()) && !service.busy, 600);
            context.waitFor(client -> legacyServer.hasLineContaining("Player0 joined the game")
                    && legacyServer.hasLineContaining("logged in"), 200);
            LocalLibriumBackend.Run backendRun = api.currentRun();
            require(backendRun != null && run.id.equals(backendRun.id) && "running".equals(backendRun.status),
                    "backend run is not running after real join");
            assertEqualsCount(1, eventCalls(api, run.id, "start").size(), "accepted start events");
            boolean loopbackServer = context.computeOnClient(client -> client.getCurrentServer() != null
                    && ("127.0.0.1:" + System.getProperty("speedruns.test.legacyPort", "")).equals(client.getCurrentServer().ip));
            require(loopbackServer, "client is not connected to the isolated 1.8.8 loopback address");
            long first = service.elapsedNowMilliseconds();
            context.waitFor(client -> service.elapsedNowMilliseconds() >= first + 100, 100);
            require(service.elapsedNowMilliseconds() > first, "timer did not advance after confirmed start");
            Path screenshot = context.takeScreenshot("compat1888-vfp-world-hud");
            screenshots.add(screenshot.getFileName().toString());
            String playerName = context.computeOnClient(client -> client.player.getName().getString());
            String serverAddress = context.computeOnClient(client -> client.getCurrentServer().ip);
            JsonObject joined = new JsonObject();
            joined.addProperty("runId", run.id);
            joined.addProperty("player", playerName);
            joined.addProperty("serverAddress", serverAddress);
            joined.addProperty("serverJoinedLine", legacyServer.firstLineContaining("Player0 joined the game"));
            joined.addProperty("startEvents", eventCalls(api, run.id, "start").size());
            joined.addProperty("screenshot", screenshot.getFileName().toString());
            observations.add("connectStart", joined);
        });
        evidence.check("COMPAT1888-VFP-STONE-METADATA-3", "1.8.8 stone metadata 3 arrives as exact modern minecraft:diorite and does not finish", () -> {
            LocalLibriumBackend.Run run = runRef.get();
            require(run != null, "VFP run is missing");
            legacyServer.send("give @a minecraft:stone 1 3");
            context.waitFor(client -> itemCount(client, "minecraft:diorite") >= 1, 300);
            context.waitTicks(20);
            JsonObject inventory = context.computeOnClient(Compat1888GameTest::inventorySnapshot);
            require(inventory.has("minecraft:diorite") && inventory.get("minecraft:diorite").getAsInt() >= 1,
                    "metadata 3 did not arrive as minecraft:diorite: " + inventory);
            assertEqualsCount(0, itemCount(context.computeOnClient(client -> client), "minecraft:stone"),
                    "metadata 3 must not be counted as plain minecraft:stone");
            assertEqualsCount(0, eventCalls(api, run.id, "finish").size(), "finish requests after unrelated metadata 3");
            require(service.running() && "running".equals(api.currentRun().status),
                    "metadata 3 stone incorrectly changed the active run state");
            Path screenshot = context.takeScreenshot("compat1888-vfp-negative-stone-meta3");
            screenshots.add(screenshot.getFileName().toString());
            JsonObject negative = new JsonObject();
            negative.addProperty("serverCommand", "give @a minecraft:stone 1 3");
            negative.addProperty("observedModernItemId", "minecraft:diorite");
            negative.addProperty("finishEvents", eventCalls(api, run.id, "finish").size());
            negative.addProperty("runStillRunning", true);
            negative.addProperty("screenshot", screenshot.getFileName().toString());
            negative.add("inventory", inventory);
            observations.add("negativeStoneMetadata3", negative);
        });
        evidence.check("COMPAT1888-VFP-FINISH-DIAMOND", "1.8.8 diamond finishes exactly once with unchanged targetId and visible result", () -> {
            LocalLibriumBackend.Run run = runRef.get();
            require(run != null, "VFP run is missing");
            long revisionBefore = api.currentRun().revision;
            int chatBefore = finishChatCount(context);
            legacyServer.send("give @a minecraft:diamond 1");
            context.waitFor(client -> itemCount(client, "minecraft:diamond") >= 1, 300);
            context.waitFor(client -> "finished".equals(api.currentRun().status) && service.runId().isEmpty()
                    && !service.running() && !service.busy, 600);
            context.waitFor(client -> {
                String title = hudTitle(client);
                return title.contains("Предмет получен") || title.contains("Получено");
            }, 100);
            List<LocalLibriumBackend.RecordedRequest> finishRequests = eventRequests(api, run.id, "finish");
            assertEqualsCount(1, eventCalls(api, run.id, "finish").size(), "accepted finish events");
            require(finishRequests.size() == 1 && finishRequests.get(0).status() == 200,
                    "expected one successful finish request, got " + finishRequests.size());
            JsonObject finishBody = JsonParser.parseString(finishRequests.get(0).body()).getAsJsonObject();
            require("minecraft:diamond".equals(finishBody.get("targetId").getAsString()),
                    "finish targetId changed: " + finishBody);
            LocalLibriumBackend.Run finishedRun = api.currentRun();
            require(finishedRun != null && run.id.equals(finishedRun.id) && "finished".equals(finishedRun.status),
                    "backend did not finish exactly this run");
            require(finishedRun.revision == revisionBefore + 1, "finish changed revision by wrong amount: "
                    + revisionBefore + " -> " + finishedRun.revision);
            int chatAfter = finishChatCount(context);
            assertEqualsCount(chatBefore + 1, chatAfter, "visible finish chat notification");
            require(service.runId().isEmpty() && !service.running(), "finished run was not cleared from client state");
            Path screenshot = context.takeScreenshot("compat1888-vfp-finish");
            screenshots.add(screenshot.getFileName().toString());
            context.waitTicks(30);
            try { Thread.sleep(150L); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            context.waitTicks(10);
            assertEqualsCount(1, eventCalls(api, run.id, "finish").size(), "finish events after waiting");
            assertEqualsCount(revisionBefore + 1, api.currentRun().revision, "run revision after waiting");
            Path stable = context.takeScreenshot("compat1888-vfp-finish-stable");
            screenshots.add(stable.getFileName().toString());
            JsonObject result = new JsonObject();
            result.addProperty("runId", run.id);
            result.addProperty("targetId", finishBody.get("targetId").getAsString());
            result.addProperty("acceptedFinishEvents", eventCalls(api, run.id, "finish").size());
            result.addProperty("revisionBefore", revisionBefore);
            result.addProperty("revisionAfter", api.currentRun().revision);
            result.addProperty("chatEffectsBefore", chatBefore);
            result.addProperty("chatEffectsAfter", chatAfter);
            String visibleTitle = context.computeOnClient(client -> hudTitle(client));
            result.addProperty("hudTitle", visibleTitle);
            result.addProperty("screenshot", screenshot.getFileName().toString());
            result.addProperty("stableScreenshot", stable.getFileName().toString());
            observations.add("diamondFinish", result);
        });
    }

    private static void runLegacyGrass(ClientGameTestContext context, GameEvidence evidence,
                                       LocalLibriumBackend api, LibriumService service,
                                       OfficialVanillaServer legacyServer, String address,
                                       JsonObject observations, List<String> screenshots) {
        final String version = catalogVersion();
        AtomicReference<LocalLibriumBackend.Run> runRef = new AtomicReference<>();
        evidence.check("COMPAT1888-LEGACY-GRASS-CARD", "Issued legacy target minecraft:grass (1.8.8 2:0) resolves to modern grass_block with real icon", () -> {
            LocalLibriumBackend.Run run = api.issueModRun(new LocalLibriumBackend.Scenario(
                    address, "minecraft:grass", "Блок травы", "Test Survival", version));
            runRef.set(run);
            clickLabel(context, "Ваше задание");
            context.waitForScreen(RunScreen.class);
            context.waitFor(client -> run.id.equals(service.runId()) && "minecraft:grass".equals(service.targetId()) && !service.busy, 400);
            context.waitTicks(5);
            Item resolved = TargetItem.resolve("minecraft:grass", version);
            require(resolved == Items.GRASS_BLOCK, "legacy grass did not resolve to minecraft:grass_block: "
                    + BuiltInRegistries.ITEM.getKey(resolved));
            require(TargetItem.resolve("minecraft:grass", "") == Items.AIR, "empty catalog version must not use legacy alias");
            require(TargetItem.resolve("minecraft:grass", "1.13") == Items.AIR, "1.13+ catalog version must not use legacy alias");
            String displayName = TargetItem.name("minecraft:grass", "Блок травы", version).getString();
            require(!displayName.isBlank(), "legacy grass localized name is empty");
            Path screenshot = context.takeScreenshot("compat1888-legacy-grass-card");
            screenshots.add(screenshot.getFileName().toString());
            context.waitTicks(1);
            IconPixels pixels = context.computeOnClient(client -> classifyIcon(client, screenshot));
            require(pixels.red < ICON_PIXEL_THRESHOLD, "legacy grass card rendered barrier-like red pixels: " + pixels);
            require(pixels.green + pixels.brown >= ICON_PIXEL_THRESHOLD,
                    "legacy grass card has no grass_block green/brown icon pixels: " + pixels);
            JsonObject card = new JsonObject();
            card.addProperty("runId", run.id);
            card.addProperty("targetId", run.targetId);
            card.addProperty("targetName", run.targetName);
            card.addProperty("catalogVersion", version);
            card.addProperty("resolvedItemId", BuiltInRegistries.ITEM.getKey(resolved).toString());
            card.addProperty("displayName", displayName);
            card.addProperty("redPixels", pixels.red);
            card.addProperty("greenPixels", pixels.green);
            card.addProperty("brownPixels", pixels.brown);
            card.addProperty("screenshot", screenshot.getFileName().toString());
            observations.add("legacyGrassCard", card);
        });
        evidence.check("COMPAT1888-LEGACY-GRASS-JOIN-START", "Real click joins vanilla 1.8.8, server log confirms Player0 and one accepted start", () -> {
            LocalLibriumBackend.Run run = runRef.get();
            require(run != null, "legacy grass run is missing");
            clickLabel(context, "Начать и подключиться");
            context.waitFor(client -> client.player != null && client.level != null, 1_200);
            context.waitFor(client -> service.running() && "running".equals(service.runStatus()) && !service.busy, 600);
            context.waitFor(client -> legacyServer.hasLineContaining("Player0 joined the game")
                    && legacyServer.hasLineContaining("logged in"), 200);
            LocalLibriumBackend.Run backendRun = api.currentRun();
            require(backendRun != null && run.id.equals(backendRun.id) && "running".equals(backendRun.status),
                    "backend run is not running after real join");
            assertEqualsCount(1, eventCalls(api, run.id, "start").size(), "legacy grass start events");
            boolean loopbackServer = context.computeOnClient(client -> client.getCurrentServer() != null
                    && ("127.0.0.1:" + System.getProperty("speedruns.test.legacyPort", "")).equals(client.getCurrentServer().ip));
            require(loopbackServer, "client is not connected to the isolated 1.8.8 loopback address");
            long first = service.elapsedNowMilliseconds();
            context.waitFor(client -> service.elapsedNowMilliseconds() >= first + 100, 100);
            require(service.elapsedNowMilliseconds() > first, "timer did not advance after confirmed legacy grass start");
            Path hud = context.takeScreenshot("compat1888-legacy-grass-world-hud");
            screenshots.add(hud.getFileName().toString());
            JsonObject world = new JsonObject();
            world.addProperty("runId", run.id);
            world.addProperty("serverJoinedLine", legacyServer.firstLineContaining("Player0 joined the game"));
            world.addProperty("startEvents", eventCalls(api, run.id, "start").size());
            world.addProperty("hudScreenshot", hud.getFileName().toString());
            observations.add("legacyGrassWorld", world);
        });
        evidence.check("COMPAT1888-LEGACY-GRASS-UNRELATED", "Legacy tallgrass (short_grass) and stone metadata 3 (diorite) do not finish", () -> {
            LocalLibriumBackend.Run run = runRef.get();
            require(run != null, "legacy grass run is missing");
            legacyServer.send("clear @a");
            context.waitFor(client -> itemCount(client, "minecraft:grass_block") == 0
                    && itemCount(client, "minecraft:short_grass") == 0
                    && itemCount(client, "minecraft:diorite") == 0, 200);
            legacyServer.send("give @a minecraft:tallgrass 1 1");
            context.waitFor(client -> itemCount(client, "minecraft:short_grass") >= 1, 300);
            context.waitTicks(20);
            JsonObject tallgrassInventory = context.computeOnClient(Compat1888GameTest::inventorySnapshot);
            require(tallgrassInventory.has("minecraft:short_grass") && !tallgrassInventory.has("minecraft:grass_block"),
                    "legacy tallgrass 1 1 did not arrive as modern short_grass: " + tallgrassInventory);
            assertEqualsCount(0, eventCalls(api, run.id, "finish").size(), "finish requests after unrelated tallgrass/short_grass");
            require(service.running() && "running".equals(api.currentRun().status),
                    "unrelated tallgrass/short_grass changed the active legacy grass run");
            Path tallgrassShot = context.takeScreenshot("compat1888-legacy-grass-negative-tallgrass");
            screenshots.add(tallgrassShot.getFileName().toString());

            legacyServer.send("give @a minecraft:stone 1 3");
            context.waitFor(client -> itemCount(client, "minecraft:diorite") >= 1, 300);
            context.waitTicks(20);
            JsonObject unrelatedInventory = context.computeOnClient(Compat1888GameTest::inventorySnapshot);
            require(unrelatedInventory.has("minecraft:diorite") && !unrelatedInventory.has("minecraft:grass_block"),
                    "stone metadata 3 did not arrive as unrelated minecraft:diorite: " + unrelatedInventory);
            assertEqualsCount(0, eventCalls(api, run.id, "finish").size(), "finish requests after unrelated stone metadata 3");
            require(service.running() && "running".equals(api.currentRun().status),
                    "unrelated stone metadata 3 changed the active legacy grass run");
            Path unrelatedShot = context.takeScreenshot("compat1888-legacy-grass-negative-unrelated");
            screenshots.add(unrelatedShot.getFileName().toString());

            JsonObject unrelated = new JsonObject();
            unrelated.addProperty("serverCommandTallgrass", "give @a minecraft:tallgrass 1 1");
            unrelated.addProperty("observedModernTallgrassId", "minecraft:short_grass");
            unrelated.addProperty("serverCommandDiorite", "give @a minecraft:stone 1 3");
            unrelated.addProperty("observedModernDioriteId", "minecraft:diorite");
            unrelated.addProperty("finishEvents", eventCalls(api, run.id, "finish").size());
            unrelated.addProperty("runStillRunning", true);
            unrelated.addProperty("tallgrassScreenshot", tallgrassShot.getFileName().toString());
            unrelated.addProperty("unrelatedScreenshot", unrelatedShot.getFileName().toString());
            unrelated.add("tallgrassInventory", tallgrassInventory);
            unrelated.add("inventory", unrelatedInventory);
            observations.add("legacyGrassUnrelated", unrelated);
        });
        evidence.check("COMPAT1888-LEGACY-GRASS-FINISH", "Server grass 2:0 finishes once with server targetId minecraft:grass and visible grass_block result", () -> {
            LocalLibriumBackend.Run run = runRef.get();
            require(run != null, "legacy grass run is missing");
            long revisionBefore = api.currentRun().revision;
            int chatBefore = finishChatCount(context);
            legacyServer.send("give @a minecraft:grass 1 0");
            context.waitFor(client -> itemCount(client, "minecraft:grass_block") >= 1, 300);
            context.waitFor(client -> "finished".equals(api.currentRun().status) && service.runId().isEmpty()
                    && !service.running() && !service.busy, 600);
            context.waitFor(client -> {
                String title = hudTitle(client);
                return title.contains("Предмет получен") || title.contains("Получено");
            }, 100);
            List<LocalLibriumBackend.RecordedRequest> finishRequests = eventRequests(api, run.id, "finish");
            assertEqualsCount(1, eventCalls(api, run.id, "finish").size(), "accepted legacy grass finish events");
            require(finishRequests.size() == 1 && finishRequests.get(0).status() == 200,
                    "expected one successful legacy grass finish request, got " + finishRequests.size());
            JsonObject finishBody = JsonParser.parseString(finishRequests.get(0).body()).getAsJsonObject();
            require("minecraft:grass".equals(finishBody.get("targetId").getAsString()),
                    "server targetId changed in finish JSON: " + finishBody);
            LocalLibriumBackend.Run finishedRun = api.currentRun();
            require(finishedRun != null && run.id.equals(finishedRun.id) && "finished".equals(finishedRun.status),
                    "backend did not finish exactly this legacy grass run");
            require(finishedRun.revision == revisionBefore + 1, "legacy grass finish changed revision by wrong amount: "
                    + revisionBefore + " -> " + finishedRun.revision);
            int chatAfter = finishChatCount(context);
            assertEqualsCount(chatBefore + 1, chatAfter, "visible legacy grass finish chat notification");
            require(service.runId().isEmpty() && !service.running(), "finished legacy grass run was not cleared from client state");
            Path screenshot = context.takeScreenshot("compat1888-legacy-grass-finish");
            screenshots.add(screenshot.getFileName().toString());
            String visibleTitle = context.computeOnClient(client -> hudTitle(client));
            String visibleSubtitle = context.computeOnClient(client -> hudSubtitle(client));
            require(!visibleSubtitle.isBlank(), "legacy grass finish subtitle is missing");
            context.waitTicks(30);
            try { Thread.sleep(150L); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            context.waitTicks(10);
            assertEqualsCount(1, eventCalls(api, run.id, "finish").size(), "legacy grass finish events after waiting");
            assertEqualsCount(revisionBefore + 1, api.currentRun().revision, "legacy grass run revision after waiting");
            Path stable = context.takeScreenshot("compat1888-legacy-grass-finish-stable");
            screenshots.add(stable.getFileName().toString());
            JsonObject result = new JsonObject();
            result.addProperty("runId", run.id);
            result.addProperty("serverTargetId", finishBody.get("targetId").getAsString());
            result.addProperty("acceptedFinishEvents", eventCalls(api, run.id, "finish").size());
            result.addProperty("revisionBefore", revisionBefore);
            result.addProperty("revisionAfter", api.currentRun().revision);
            result.addProperty("chatEffectsBefore", chatBefore);
            result.addProperty("chatEffectsAfter", chatAfter);
            result.addProperty("hudTitle", visibleTitle);
            result.addProperty("hudSubtitle", visibleSubtitle);
            result.addProperty("screenshot", screenshot.getFileName().toString());
            result.addProperty("stableScreenshot", stable.getFileName().toString());
            observations.add("legacyGrassFinish", result);
        });
    }

    private static void runEra(ClientGameTestContext context, GameEvidence evidence, LocalLibriumBackend api,
                               LibriumService service, OfficialVanillaServer legacyServer, String address,
                               JsonObject observations, List<String> screenshots) {
        final String version = catalogVersion();
        final String targetId = System.getProperty("speedruns.test.targetId", "minecraft:diamond");
        final String targetName = System.getProperty("speedruns.test.targetName", "Алмаз");
        final String unrelatedItem = System.getProperty("speedruns.test.unrelatedItemId", "minecraft:dirt");
        final String suite = System.getProperty("speedruns.test.suite", "compatEra");
        AtomicReference<LocalLibriumBackend.Run> runRef = new AtomicReference<>();
        evidence.check("COMPAT-ERA-CARD", "Vanilla " + version + " card shows exact " + targetId + " id and icon", () -> {
            LocalLibriumBackend.Run run = api.issueModRun(new LocalLibriumBackend.Scenario(
                    address, targetId, targetName, "Test Survival", version));
            runRef.set(run);
            clickLabel(context, "Ваше задание");
            context.waitForScreen(RunScreen.class);
            context.waitFor(client -> run.id.equals(service.runId()) && targetId.equals(service.targetId()) && !service.busy, 400);
            context.waitTicks(5);
            Item resolved = TargetItem.resolve(targetId, version);
            require(resolved != Items.AIR && targetId.equals(BuiltInRegistries.ITEM.getKey(resolved).toString()),
                    "target " + targetId + " on " + version + " resolved to " + BuiltInRegistries.ITEM.getKey(resolved));
            String displayName = TargetItem.name(targetId, targetName, version).getString();
            require(!displayName.isBlank(), "target display name is empty for " + targetId);
            Path screenshot = context.takeScreenshot(suite + "-card");
            screenshots.add(screenshot.getFileName().toString());
            context.waitTicks(1);
            IconPixels pixels = context.computeOnClient(client -> classifyIcon(client, screenshot));
            require(pixels.teal >= ICON_PIXEL_THRESHOLD,
                    "target " + targetId + " rendered no teal icon signature: " + pixels);
            JsonObject card = new JsonObject();
            card.addProperty("runId", run.id);
            card.addProperty("serverVersion", version);
            card.addProperty("targetId", run.targetId);
            card.addProperty("targetName", run.targetName);
            card.addProperty("resolvedItemId", BuiltInRegistries.ITEM.getKey(resolved).toString());
            card.addProperty("displayName", displayName);
            card.addProperty("screenshot", screenshot.getFileName().toString());
            card.addProperty("tealPixels", pixels.teal);
            observations.add("card", card);
        });
        evidence.check("COMPAT-ERA-JOIN-START", "Real click joins vanilla " + version
                + ", server log confirms Player0 and one accepted start", () -> {
            LocalLibriumBackend.Run run = runRef.get();
            require(run != null, "era run is missing");
            clickLabel(context, "Начать и подключиться");
            context.waitFor(client -> client.player != null && client.level != null, 1_200);
            context.waitFor(client -> legacyServer.hasLineContaining("Player0 joined the game"), 200);
            context.waitFor(client -> service.running() && "running".equals(service.runStatus()) && !service.busy, 600);
            LocalLibriumBackend.Run backendRun = api.currentRun();
            require(backendRun != null && run.id.equals(backendRun.id) && "running".equals(backendRun.status),
                    "backend run is not running after real join on " + version);
            assertEqualsCount(1, eventCalls(api, run.id, "start").size(), "accepted start events");
            boolean loopbackServer = context.computeOnClient(client -> client.getCurrentServer() != null
                    && ("127.0.0.1:" + System.getProperty("speedruns.test.legacyPort", "")).equals(client.getCurrentServer().ip));
            require(loopbackServer, "client is not connected to the isolated " + version + " loopback address");
            long first = service.elapsedNowMilliseconds();
            context.waitFor(client -> service.elapsedNowMilliseconds() >= first + 100, 100);
            require(service.elapsedNowMilliseconds() > first, "timer did not advance after confirmed start");
            Path screenshot = context.takeScreenshot(suite + "-world-hud");
            screenshots.add(screenshot.getFileName().toString());
            JsonObject joined = new JsonObject();
            joined.addProperty("runId", run.id);
            joined.addProperty("serverVersion", version);
            String serverAddress = context.computeOnClient(client -> client.getCurrentServer().ip);
            joined.addProperty("serverJoinedLine", legacyServer.firstLineContaining("Player0 joined the game"));
            joined.addProperty("startEvents", eventCalls(api, run.id, "start").size());
            joined.addProperty("serverAddress", serverAddress);
            joined.addProperty("screenshot", screenshot.getFileName().toString());
            observations.add("connectStart", joined);
        });
        evidence.check("COMPAT-ERA-UNRELATED", "Unrelated " + unrelatedItem + " does not finish " + targetId + " on " + version, () -> {
            LocalLibriumBackend.Run run = runRef.get();
            require(run != null, "era run is missing");
            legacyServer.send("clear @a");
            context.waitFor(client -> itemCount(client, targetId) == 0 && itemCount(client, unrelatedItem) == 0, 200);
            legacyServer.send("give @a " + unrelatedItem + " 1");
            context.waitFor(client -> itemCount(client, unrelatedItem) >= 1, 300);
            context.waitTicks(20);
            JsonObject inventory = context.computeOnClient(Compat1888GameTest::inventorySnapshot);
            require(inventory.has(unrelatedItem) && inventory.get(unrelatedItem).getAsInt() >= 1,
                    "unrelated item did not arrive on " + version + ": " + inventory);
            require(!inventory.has(targetId), "target arrived during unrelated check: " + inventory);
            assertEqualsCount(0, eventCalls(api, run.id, "finish").size(), "finish requests after unrelated " + unrelatedItem);
            require(service.running() && "running".equals(api.currentRun().status),
                    "unrelated item changed active run state on " + version);
            Path screenshot = context.takeScreenshot(suite + "-negative-unrelated");
            screenshots.add(screenshot.getFileName().toString());
            JsonObject negative = new JsonObject();
            negative.addProperty("serverVersion", version);
            negative.addProperty("serverCommand", "give @a " + unrelatedItem + " 1");
            negative.addProperty("unrelatedItemId", unrelatedItem);
            negative.addProperty("observedUnrelatedInventory", inventory.toString());
            negative.addProperty("finishEvents", eventCalls(api, run.id, "finish").size());
            negative.addProperty("runStillRunning", true);
            negative.addProperty("screenshot", screenshot.getFileName().toString());
            negative.add("inventory", inventory);
            observations.add("unrelatedItem", negative);
        });
        evidence.check("COMPAT-ERA-FINISH", "Vanilla " + version + " " + targetId
                + " finishes exactly once with unchanged targetId and visible result", () -> {
            LocalLibriumBackend.Run run = runRef.get();
            require(run != null, "era run is missing");
            long revisionBefore = api.currentRun().revision;
            int chatBefore = finishChatCount(context);
            legacyServer.send("give @a " + targetId + " 1");
            context.waitFor(client -> itemCount(client, targetId) >= 1, 300);
            context.waitFor(client -> "finished".equals(api.currentRun().status) && service.runId().isEmpty()
                    && !service.running() && !service.busy, 600);
            context.waitFor(client -> {
                String title = hudTitle(client);
                return title.contains("Предмет получен") || title.contains("Получено");
            }, 100);
            List<LocalLibriumBackend.RecordedRequest> finishRequests = eventRequests(api, run.id, "finish");
            assertEqualsCount(1, eventCalls(api, run.id, "finish").size(), "accepted finish events");
            require(finishRequests.size() == 1 && finishRequests.get(0).status() == 200,
                    "expected one successful finish request, got " + finishRequests.size());
            JsonObject finishBody = JsonParser.parseString(finishRequests.get(0).body()).getAsJsonObject();
            require(targetId.equals(finishBody.get("targetId").getAsString()),
                    "finish targetId changed for " + version + ": " + finishBody);
            LocalLibriumBackend.Run finishedRun = api.currentRun();
            require(finishedRun != null && run.id.equals(finishedRun.id) && "finished".equals(finishedRun.status),
                    "backend did not finish exactly this run on " + version);
            require(finishedRun.revision == revisionBefore + 1, "finish changed revision by wrong amount: "
                    + revisionBefore + " -> " + finishedRun.revision);
            int chatAfter = finishChatCount(context);
            assertEqualsCount(chatBefore + 1, chatAfter, "visible finish chat notification");
            require(service.runId().isEmpty() && !service.running(), "finished run was not cleared from client state");
            Path screenshot = context.takeScreenshot(suite + "-finish");
            screenshots.add(screenshot.getFileName().toString());
            String visibleTitle = context.computeOnClient(client -> hudTitle(client));
            String visibleSubtitle = context.computeOnClient(client -> hudSubtitle(client));
            require(!visibleSubtitle.isBlank(), "finish subtitle is missing for " + targetId);
            context.waitTicks(30);
            try { Thread.sleep(150L); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            context.waitTicks(10);
            assertEqualsCount(1, eventCalls(api, run.id, "finish").size(), "finish events after waiting");
            assertEqualsCount(revisionBefore + 1, api.currentRun().revision, "run revision after waiting");
            Path stable = context.takeScreenshot(suite + "-finish-stable");
            screenshots.add(stable.getFileName().toString());
            JsonObject result = new JsonObject();
            result.addProperty("runId", run.id);
            result.addProperty("serverVersion", version);
            result.addProperty("targetId", finishBody.get("targetId").getAsString());
            result.addProperty("acceptedFinishEvents", eventCalls(api, run.id, "finish").size());
            result.addProperty("revisionBefore", revisionBefore);
            result.addProperty("revisionAfter", api.currentRun().revision);
            result.addProperty("chatEffectsBefore", chatBefore);
            result.addProperty("chatEffectsAfter", chatAfter);
            result.addProperty("hudTitle", visibleTitle);
            result.addProperty("hudSubtitle", visibleSubtitle);
            result.addProperty("screenshot", screenshot.getFileName().toString());
            result.addProperty("stableScreenshot", stable.getFileName().toString());
            observations.add("eraFinish", result);
        });
    }

    private static Path defaultJavaExecutable() {
        return Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name", "").toLowerCase().contains("win") ? "java.exe" : "java");
    }

    private static JsonObject selectVfpProtocol(String fieldName) throws Exception {
        JsonObject out = new JsonObject();
        Class<?> vfp = Class.forName("com.viaversion.viafabricplus.ViaFabricPlus");
        Object api = vfp.getMethod("api").invoke(null);
        Class<?> apiIface = Class.forName("com.viaversion.viafabricplus.api.ViaFabricPlusAPI");
        Class<?> protocolVersion = Class.forName("com.viaversion.viaversion.api.protocol.version.ProtocolVersion");
        Object selectedField = protocolVersion.getField(fieldName).get(null);
        // Public API: ViaFabricPlus.api().setTargetVersion(ProtocolVersion.<fieldName>)
        apiIface.getMethod("setTargetVersion", protocolVersion).invoke(api, selectedField);
        Object selected = apiIface.getMethod("targetVersion").invoke(api);
        out.addProperty("apiClass", apiIface.getName());
        out.addProperty("method", "setTargetVersion(ProtocolVersion)");
        out.addProperty("field", fieldName);
        out.addProperty("constant", "ProtocolVersion." + fieldName);
        out.addProperty("protocol", (Integer) protocolVersion.getMethod("getVersion").invoke(selected));
        out.addProperty("name", String.valueOf(protocolVersion.getMethod("getName").invoke(selected)));
        @SuppressWarnings("unchecked")
        java.util.Set<String> included = (java.util.Set<String>) protocolVersion.getMethod("getIncludedVersions").invoke(selected);
        JsonArray versions = new JsonArray();
        included.stream().sorted().forEach(versions::add);
        out.add("includedVersions", versions);
        return out;
    }

    private static JsonObject inventorySnapshot(Minecraft client) {
        JsonObject out = new JsonObject();
        if (client.player == null) return out;
        for (var stack : client.player.getInventory().getNonEquipmentItems()) {
            if (stack.isEmpty()) continue;
            String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            int current = out.has(id) ? out.get(id).getAsInt() : 0;
            out.addProperty(id, current + stack.getCount());
        }
        return out;
    }

    private static JsonObject screenState(Minecraft client) {
        JsonObject state = new JsonObject();
        var screen = client.gui.screen();
        state.addProperty("screen", screen == null ? "null" : screen.getClass().getName());
        state.addProperty("playerJoined", client.player != null && client.level != null);
        if (screen != null) {
            JsonObject fields = new JsonObject();
            for (Class<?> type = screen.getClass(); type != null && type != Object.class; type = type.getSuperclass()) {
                for (Field field : type.getDeclaredFields()) {
                    if (Modifier.isStatic(field.getModifiers())) continue;
                    try {
                        field.setAccessible(true);
                        Object value = field.get(screen);
                        String key = type.getSimpleName() + "." + field.getName();
                        if (value instanceof Component component) fields.addProperty(key, component.getString());
                        else if (value instanceof String text && text.length() < 1000) fields.addProperty(key, text);
                    } catch (Throwable ignored) { }
                }
            }
            state.add("fields", fields);
            JsonObject methods = new JsonObject();
            for (String name : List.of("getMessage", "getTitle")) {
                try {
                    Method method = screen.getClass().getMethod(name);
                    if (method.getParameterCount() == 0 && method.getReturnType() == Component.class) {
                        methods.addProperty(name, ((Component) method.invoke(screen)).getString());
                    }
                } catch (Throwable ignored) { }
            }
            if (methods.size() > 0) state.add("methods", methods);
        }
        return state;
    }

    private static List<LocalLibriumBackend.RecordedRequest> eventRequests(LocalLibriumBackend api, String runId, String type) {
        return api.requests("/mod/runs/" + runId + "/events").stream()
                .filter(request -> type.equals(JsonParser.parseString(request.body()).getAsJsonObject().get("type").getAsString()))
                .toList();
    }

    private static String catalogVersion() {
        return System.getProperty("speedruns.test.legacyServerVersion", "1.8.8");
    }

    private static String hudSubtitle(Minecraft client) {
        try {
            Field field = net.minecraft.client.gui.Hud.class.getDeclaredField("subtitle");
            field.setAccessible(true);
            Object value = field.get(client.gui.hud);
            return value instanceof Component component ? component.getString() : "";
        } catch (ReflectiveOperationException | RuntimeException error) {
            return "";
        }
    }

    private static int finishChatCount(ClientGameTestContext context) {
        return context.computeOnClient(client -> {
            try {
                Object chat = client.gui.hud.getChat();
                Field field = chat.getClass().getDeclaredField("allMessages");
                field.setAccessible(true);
                Object value = field.get(chat);
                if (!(value instanceof List<?> messages)) return 0;
                int count = 0;
                for (Object message : messages) {
                    try {
                        Object content = message.getClass().getMethod("content").invoke(message);
                        if (content instanceof Component component && component.getString().contains("Забег завершён за")) count++;
                    } catch (ReflectiveOperationException ignored) { }
                }
                return count;
            } catch (ReflectiveOperationException failure) {
                throw new RuntimeException(failure);
            }
        });
    }

    private static final int ICON_PIXEL_THRESHOLD = 40;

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
                int lightNeutral = 0, teal = 0, red = 0, green = 0, brown = 0;
                for (int py = y0; py <= y1; py++) {
                    for (int px = x0; px <= x1; px++) {
                        int pixel = image.getPixel(px, py);
                        int r = (pixel >>> 16) & 0xFF, g = (pixel >>> 8) & 0xFF, b = pixel & 0xFF;
                        int max = Math.max(r, Math.max(g, b));
                        int min = Math.min(r, Math.min(g, b));
                        if (g > 110 && b > 110 && r < g * 0.7 && r < b * 0.7) teal++;
                        else if (r > 140 && g < 100 && b < 100 && r > g * 1.7 && r > b * 1.7) red++;
                        else if (g > 70 && g > r * 1.05 && g > b * 1.25) green++;
                        else if (r > 70 && r > g * 1.1 && g > b * 1.1 && b < 110) brown++;
                        else if (max - min < 24 && r >= 120 && r <= 235) lightNeutral++;
                    }
                }
                return new IconPixels(lightNeutral, teal, red, green, brown);
            } finally {
                image.close();
            }
        } catch (IOException failure) {
            throw new RuntimeException(failure);
        }
    }

    private record IconPixels(int lightNeutral, int teal, int red, int green, int brown) {
        @Override public String toString() {
            return "lightNeutral=" + lightNeutral + " teal=" + teal + " red=" + red
                    + " green=" + green + " brown=" + brown;
        }
    }

    private static JsonArray toJsonArray(List<String> values) {
        JsonArray array = new JsonArray();
        for (String value : values) array.add(value);
        return array;
    }

    private static final class OfficialVanillaServer {
        private final Path jar;
        private final int port;
        private final Path runDir;
        private final String serverVersion;
        private final Path java;
        private final Path logFile;
        private final List<String> lines = new CopyOnWriteArrayList<>();
        private final AtomicBoolean stopped = new AtomicBoolean(false);
        private Process process;
        private PrintWriter stdin;
        private Thread reader;
        private volatile boolean done;
        private volatile Integer exitCode;

        OfficialVanillaServer(Path jar, int port, Path runDir, String serverVersion, Path java) {
            this.jar = jar;
            this.port = port;
            this.runDir = runDir;
            this.serverVersion = serverVersion;
            this.java = java;
            this.logFile = runDir.resolve("server-console.log");
        }

        void start() throws Exception {
            Files.createDirectories(runDir);
            Files.writeString(runDir.resolve("eula.txt"), "eula=true\n", StandardCharsets.US_ASCII);
            List<String> properties = new ArrayList<>(List.of(
                    "server-ip=127.0.0.1",
                    "server-port=" + port,
                    "online-mode=false",
                    "white-list=false",
                    "max-players=4",
                    "level-name=compat-world",
                    "spawn-protection=0",
                    "enable-rcon=false",
                    "enable-query=false",
                    "enforce-secure-profile=false",
                    "motd=Librium compat official " + serverVersion
            ));
            if (serverVersion.startsWith("1.8")) {
                properties.add("level-type=FLAT");
                properties.add("gamemode=0");
                properties.add("difficulty=0");
            } else {
                properties.add("gamemode=survival");
                properties.add("difficulty=peaceful");
            }
            Files.writeString(runDir.resolve("server.properties"), String.join("\n", properties) + "\n", StandardCharsets.US_ASCII);
            require(Files.isRegularFile(java), "server java executable is missing: " + java);
            require(Files.isRegularFile(jar), "official " + serverVersion + " server jar is missing: " + jar);
            ProcessBuilder builder = new ProcessBuilder(java.toString(), "-Xms256M", "-Xmx512M",
                    "-Djava.net.preferIPv4Stack=true", "-jar", jar.toString(), "nogui");
            builder.directory(runDir.toFile());
            builder.redirectErrorStream(true);
            process = builder.start();
            stdin = new PrintWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.US_ASCII), true);
            reader = new Thread(() -> {
                try (BufferedReader in = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
                     PrintWriter log = new PrintWriter(Files.newBufferedWriter(logFile, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = in.readLine()) != null) {
                        lines.add(line);
                        log.println(line);
                        log.flush();
                        if (line.contains("Done (")) done = true;
                    }
                } catch (IOException failure) {
                    lines.add("SERVER READER ERROR: " + failure);
                }
            }, "compat1888-server-reader");
            reader.setDaemon(true);
            reader.start();
            Runtime.getRuntime().addShutdownHook(new Thread(this::stopQuietly, "compat1888-server-shutdown"));
            long deadline = System.currentTimeMillis() + 45_000L;
            while (!done && System.currentTimeMillis() < deadline) {
                if (!process.isAlive()) break;
                Thread.sleep(100L);
            }
            if (!done) {
                throw new IllegalStateException("Official " + serverVersion + " server did not reach Done on loopback port " + port + ". Log: " + logFile);
            }
            if (!lines.stream().anyMatch(line -> line.contains("Starting minecraft server version " + serverVersion))) {
                throw new IllegalStateException("Server startup log did not report vanilla " + serverVersion);
            }
        }

        synchronized void send(String command) {
            if (stdin == null) throw new IllegalStateException("Server stdin is not available");
            stdin.println(command);
            stdin.flush();
        }

        boolean hasLineContaining(String text) {
            return lines.stream().anyMatch(line -> line.contains(text));
        }

        String firstLineContaining(String text) {
            return lines.stream().filter(line -> line.contains(text)).findFirst().orElse("");
        }

        JsonArray startupLines() {
            JsonArray out = new JsonArray();
            for (String line : lines) {
                if (line.contains("Starting minecraft server version") || line.contains("Starting Minecraft server on")
                        || line.contains("Done (") || line.contains("OFFLINE/INSECURE")) out.add(line);
            }
            return out;
        }

        JsonArray observedLines() {
            JsonArray out = new JsonArray();
            for (String line : lines) {
                if (line.contains("Player0") || line.contains("logged in") || line.contains("joined the game")
                        || line.contains("Given ") || line.contains("Gave ")
                        || line.contains("Cleared ") || line.contains("Disconnecting")) {
                    out.add(line);
                }
            }
            return out;
        }

        void stop() {
            if (!stopped.compareAndSet(false, true)) return;
            Process active = process;
            if (active != null) {
                try {
                    if (active.isAlive()) {
                        try { send("stop"); } catch (Throwable ignored) { }
                        if (!active.waitFor(10, TimeUnit.SECONDS)) {
                            active.destroy();
                            if (!active.waitFor(5, TimeUnit.SECONDS)) active.destroyForcibly();
                        }
                    }
                    if (active.isAlive()) active.destroyForcibly();
                    exitCode = active.isAlive() ? -1 : active.exitValue();
                } catch (Throwable failure) {
                    lines.add("SERVER STOP ERROR: " + failure);
                    try { active.destroyForcibly(); } catch (Throwable ignored) { }
                }
            }
            try { if (reader != null) reader.join(5_000L); } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        private void stopQuietly() {
            try { stop(); } catch (Throwable ignored) { }
        }

        Integer exitCode() { return exitCode; }
    }
}
