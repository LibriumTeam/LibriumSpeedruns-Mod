package com.libriumteam.speedruns_mod.gametest;

import static com.libriumteam.speedruns_mod.gametest.SpeedrunsClientGameTest.availableButton;
import static com.libriumteam.speedruns_mod.gametest.SpeedrunsClientGameTest.assertEqualsCount;
import static com.libriumteam.speedruns_mod.gametest.SpeedrunsClientGameTest.clickLabel;
import static com.libriumteam.speedruns_mod.gametest.SpeedrunsClientGameTest.clickLocalizedButton;
import static com.libriumteam.speedruns_mod.gametest.SpeedrunsClientGameTest.eventCalls;
import static com.libriumteam.speedruns_mod.gametest.SpeedrunsClientGameTest.findButton;
import static com.libriumteam.speedruns_mod.gametest.SpeedrunsClientGameTest.hudTitle;
import static com.libriumteam.speedruns_mod.gametest.SpeedrunsClientGameTest.itemCount;
import static com.libriumteam.speedruns_mod.gametest.SpeedrunsClientGameTest.labels;
import static com.libriumteam.speedruns_mod.gametest.SpeedrunsClientGameTest.require;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.libriumteam.speedruns_mod.client.LibriumScreen;
import com.libriumteam.speedruns_mod.client.LibriumService;
import com.libriumteam.speedruns_mod.client.RunScreen;
import com.libriumteam.speedruns_mod.integration.ClientRuntime;
import com.libriumteam.speedruns_mod.integration.LocalLibriumBackend;
import com.mojang.blaze3d.platform.InputConstants;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.network.chat.Component;

/** Real-world Minecraft scenarios E2E-07..15 on the existing dedicated loopback server. */
final class RealWorldE2E {
    private RealWorldE2E() { }

    private static final String SERVER_ADDRESS = "127.0.0.1:25575";

    static void runBeforeFinalFlow(ClientGameTestContext context, GameEvidence evidence,
                                   LocalLibriumBackend api, TestDedicatedServerContext server,
                                   LibriumService service) {
        JsonObject observations = new JsonObject();
        observations.addProperty("suite", System.getProperty("speedruns.test.suite", "smoke"));
        observations.addProperty("generatedAt", Instant.now().toString());
        observations.addProperty("apiLoopback", api.baseUrl());
        boolean completed = false;
        try {
            AtomicReference<String> deathRunId = new AtomicReference<>("");
            AtomicReference<String> pausedRunId = new AtomicReference<>("");
            AtomicLong frozenElapsed = new AtomicLong();
            AtomicLong outsideWorldMillis = new AtomicLong();

            evidence.check("E2E-07", "Server death shows DeathScreen and performs exactly one death reset to a fresh zero-time run", () -> {
                String oldRunId = service.runId();
                require(!oldRunId.isEmpty() && service.running() && !service.busy, "E2E-07 requires an active run before death");
                assertEqualsCount(0, api.requests("/mod/runs/" + oldRunId + "/reset").size(), "reset calls before death");
                server.runCommand("kill @a");
                context.waitForScreen(DeathScreen.class);
                context.waitFor(client -> !service.busy && service.runSnapshot().hasRun()
                        && !oldRunId.equals(service.runId()) && !service.runSnapshot().resetPending(), 400);
                String freshRunId = service.runId();
                require(!freshRunId.isEmpty() && !freshRunId.equals(oldRunId), "death reset did not issue a new runId");
                require(service.runStatus().equals("issued"), "death reset status must be issued: " + service.runStatus());
                require(service.elapsedNowMilliseconds() == 0, "death reset elapsed must be zero: " + service.elapsedNowMilliseconds());
                LocalLibriumBackend.Run backendRun = api.currentRun();
                require(backendRun != null && freshRunId.equals(backendRun.id), "backend current run differs from death reset run");
                require("issued".equals(backendRun.status), "backend death reset status must be issued: " + backendRun.status);
                require(backendRun.startedAtMillis == 0 && backendRun.accumulatedPausedMillis == 0 && backendRun.pausedAtMillis == -1,
                        "backend fresh death run must be at zero and never started");

                List<LocalLibriumBackend.RecordedRequest> resets = api.requests("/mod/runs/" + oldRunId + "/reset");
                assertEqualsCount(1, resets.size(), "death reset request count");
                LocalLibriumBackend.RecordedRequest reset = resets.get(0);
                require(reset.method().equals("POST") && reset.status() == 200, "death reset request failed: " + reset.status());
                JsonObject resetBody = json(reset);
                require("death".equals(resetBody.get("reason").getAsString()), "death reset reason mismatch: " + resetBody);
                String requestId = resetBody.get("requestId").getAsString();
                UUID.fromString(requestId);

                context.waitFor(client -> {
                    SpeedrunsClientGameTest.ButtonInfo button = findButton(client.gui.screen(), "Возродиться и начать заново", client);
                    return button != null && button.visible() && button.active();
                }, 200);
                context.waitTicks(2);
                require(context.computeOnClient(client -> client.gui.screen() instanceof DeathScreen && client.player != null && client.player.isDeadOrDying()),
                        "real DeathScreen is not showing the dead player");
                context.takeScreenshot("e2e-07-death-screen");
                VisualMatrix.recordBaseline(context, "e2e-07-death-screen");
                deathRunId.set(freshRunId);
                JsonObject item = new JsonObject();
                item.addProperty("oldRunId", oldRunId);
                item.addProperty("newRunId", freshRunId);
                item.addProperty("resetRequests", resets.size());
                item.addProperty("requestId", requestId);
                item.addProperty("elapsedMilliseconds", service.elapsedNowMilliseconds());
                observations.add("E2E-07", item);
            });

            evidence.check("E2E-08", "DeathScreen respawn/restart button respawns and confirms one start on the fresh run", () -> {
                String freshRunId = deathRunId.get();
                require(!freshRunId.isEmpty(), "E2E-08 requires the run created by E2E-07");
                clickLabel(context, "Возродиться и начать заново");
                context.waitFor(client -> client.player != null && client.player.isAlive()
                        && !(client.gui.screen() instanceof DeathScreen), 600);
                context.waitFor(client -> service.running() && freshRunId.equals(service.runId())
                        && service.runStatus().equals("running") && !service.busy, 600);
                LocalLibriumBackend.Run backendRun = api.currentRun();
                require(backendRun != null && freshRunId.equals(backendRun.id) && "running".equals(backendRun.status),
                        "backend did not confirm the restarted run");
                assertEqualsCount(1, eventCalls(api, freshRunId, "start").size(), "confirmed restart start events");
                assertEqualsCount(1, api.requests("/reset").size(), "total reset calls after death restart");
                long first = service.elapsedNowMilliseconds();
                context.waitFor(client -> service.elapsedNowMilliseconds() >= first + 100, 100);
                require(service.elapsedNowMilliseconds() > first, "timer did not advance after confirmed restart");
                context.waitTicks(5);
                context.takeScreenshot("e2e-08-respawn-restarted");
                JsonObject item = new JsonObject();
                item.addProperty("runId", freshRunId);
                item.addProperty("startRequests", eventCalls(api, freshRunId, "start").size());
                boolean alive = context.computeOnClient(client -> Boolean.valueOf(client.player != null && client.player.isAlive()));
                item.addProperty("alive", alive);
                observations.add("E2E-08", item);
            });

            evidence.check("E2E-09", "RunScreen cancel confirmation resets to a new zero-time run and retries with the same requestId", () -> {
                String oldRunId = service.runId();
                require(!oldRunId.isEmpty() && service.running() && !service.busy, "E2E-09 requires an active run");
                require(context.computeOnClient(client -> client.gui.screen() == null), "E2E-09 expects gameplay screen");
                context.getInput().pressKey(InputConstants.KEY_J);
                context.waitForScreen(RunScreen.class);
                clickLabel(context, "Сбросить");
                context.waitForScreen(ConfirmScreen.class);
                context.waitTicks(2);
                context.takeScreenshot("e2e-09-cancel-confirm");
                api.dropNext("/reset", true);
                clickLocalizedButton(context, "gui.yes");
                context.waitFor(client -> !service.busy && !oldRunId.equals(service.runId())
                        && !service.runId().isEmpty() && !service.runSnapshot().resetPending(), 400);
                String newRunId = service.runId();
                require("issued".equals(service.runStatus()), "cancel reset status must be issued: " + service.runStatus());
                require(service.elapsedNowMilliseconds() == 0, "cancel reset elapsed must be zero: " + service.elapsedNowMilliseconds());
                LocalLibriumBackend.Run backendRun = api.currentRun();
                require(backendRun != null && newRunId.equals(backendRun.id) && "issued".equals(backendRun.status),
                        "backend did not issue the cancelled attempt replacement");
                require(backendRun.startedAtMillis == 0 && backendRun.accumulatedPausedMillis == 0 && backendRun.pausedAtMillis == -1,
                        "backend cancelled run must be fresh at zero");

                List<LocalLibriumBackend.RecordedRequest> resets = api.requests("/mod/runs/" + oldRunId + "/reset");
                assertEqualsCount(2, resets.size(), "cancel reset attempts after lost committed response");
                LocalLibriumBackend.RecordedRequest first = resets.get(0);
                LocalLibriumBackend.RecordedRequest retry = resets.get(1);
                require(first.status() == 0, "first cancel reset response should be lost, status=" + first.status());
                require(retry.status() == 200 && retry.method().equals("POST"), "cancel reset retry failed: " + retry.status());
                String requestId = json(first).get("requestId").getAsString();
                UUID.fromString(requestId);
                require(requestId.equals(json(retry).get("requestId").getAsString()), "cancel reset requestId changed on retry");
                require("cancel".equals(json(first).get("reason").getAsString())
                        && "cancel".equals(json(retry).get("reason").getAsString()), "cancel reset reason mismatch");

                long zero = service.elapsedNowMilliseconds();
                context.waitTicks(10);
                require(service.elapsedNowMilliseconds() == zero && zero == 0, "cancelled attempt timer did not stay at zero");
                require(service.resetNotice.contains("Попытка отменена"), "cancel confirmation notice missing: " + service.resetNotice);
                require(context.computeOnClient(client -> client.gui.screen() instanceof RunScreen), "RunScreen closed after cancel confirmation");
                context.waitTicks(2);
                context.takeScreenshot("e2e-09-cancelled-issued");

                clickLabel(context, "Начать и подключиться");
                context.waitFor(client -> client.player != null && client.level != null && service.running()
                        && newRunId.equals(service.runId()) && service.runStatus().equals("running") && !service.busy, 1_200);
                backendRun = api.currentRun();
                require(backendRun != null && newRunId.equals(backendRun.id) && "running".equals(backendRun.status),
                        "restarted attempt after cancel was not confirmed");
                assertEqualsCount(1, eventCalls(api, newRunId, "start").size(), "start events on fresh cancelled attempt");
                long started = service.elapsedNowMilliseconds();
                context.waitFor(client -> service.elapsedNowMilliseconds() >= started + 100, 100);
                require(service.elapsedNowMilliseconds() > started, "timer did not advance after starting the fresh attempt");
                JsonObject item = new JsonObject();
                item.addProperty("oldRunId", oldRunId);
                item.addProperty("newRunId", newRunId);
                item.addProperty("resetAttempts", resets.size());
                JsonArray statuses = new JsonArray();
                statuses.add(first.status());
                statuses.add(retry.status());
                item.add("statuses", statuses);
                item.addProperty("requestId", requestId);
                item.addProperty("requestIdStable", true);
                item.addProperty("initialElapsedMilliseconds", zero);
                observations.add("E2E-09", item);
            });

            evidence.check("E2E-10", "Standard client exit emits one confirmed pause and freezes elapsed time outside the world", () -> {
                String runId = service.runId();
                require(!runId.isEmpty() && service.running() && !service.busy, "E2E-10 requires an active run");
                require(service.elapsedNowMilliseconds() > 0, "E2E-10 requires a non-zero running timer");
                context.runOnClient(client -> client.disconnectFromWorld(Component.literal("Librium GameTest E2E-10")));
                context.waitFor(client -> client.player == null && client.level == null
                        && client.gui.screen() instanceof JoinMultiplayerScreen, 400);
                context.waitFor(client -> !service.busy && api.currentRun() != null && api.currentRun().pausedAtMillis >= 0
                        && !service.running() && service.runSnapshot().serverPaused(), 400);
                require(runId.equals(service.runId()) && runId.equals(api.currentRun().id), "disconnect pause changed runId");
                assertEqualsCount(1, eventCalls(api, runId, "disconnect").size(), "confirmed disconnect/pause events");
                long frozen = service.elapsedNowMilliseconds();
                long backendFrozen = backendElapsed(api.currentRun());
                require(frozen == backendFrozen, "paused timer differs from backend: client=" + frozen + " backend=" + backendFrozen);
                long wallStart = System.nanoTime();
                context.waitTicks(40);
                long outside = (System.nanoTime() - wallStart) / 1_000_000L;
                require(outside >= 800, "out-of-world wait was too short: " + outside + " ms");
                require(service.elapsedNowMilliseconds() == frozen, "client timer moved while paused: " + frozen + " -> " + service.elapsedNowMilliseconds());
                require(backendElapsed(api.currentRun()) == backendFrozen, "backend timer moved while paused");
                require(!service.running() && service.runSnapshot().serverPaused(), "run resumed while outside the world");
                assertEqualsCount(1, eventCalls(api, runId, "disconnect").size(), "disconnect events after pause hold");
                context.takeScreenshot("e2e-10-disconnected-paused");
                pausedRunId.set(runId);
                frozenElapsed.set(frozen);
                outsideWorldMillis.set(outside);
                JsonObject item = new JsonObject();
                item.addProperty("runId", runId);
                item.addProperty("pauseEvents", eventCalls(api, runId, "disconnect").size());
                item.addProperty("frozenElapsedMilliseconds", frozen);
                item.addProperty("outsideWorldMillis", outside);
                observations.add("E2E-10", item);
            });

            evidence.check("E2E-11", "Reconnect through standard RunScreen resumes the same runId without adding out-of-world time", () -> {
                String runId = pausedRunId.get();
                long frozen = frozenElapsed.get();
                long outside = outsideWorldMillis.get();
                require(!runId.isEmpty() && frozen > 0, "E2E-11 requires the paused run from E2E-10");
                require(context.computeOnClient(client -> client.gui.screen() instanceof JoinMultiplayerScreen),
                        "E2E-11 expects the multiplayer server list after disconnect");
                clickLabel(context, "Librium Speedruns");
                context.waitForScreen(RunScreen.class);
                context.waitFor(client -> !service.busy && runId.equals(service.runId())
                        && service.runSnapshot().serverPaused(), 400);
                require(service.elapsedNowMilliseconds() == frozen, "reloaded paused timer changed: " + frozen + " -> " + service.elapsedNowMilliseconds());
                context.waitTicks(2);
                context.takeScreenshot("e2e-11-reconnect-paused-card");
                require(context.computeOnClient(client -> {
                    SpeedrunsClientGameTest.ButtonInfo button = findButton(client.gui.screen(), "Продолжить и подключиться", client);
                    return button != null && button.visible() && button.active();
                }), "resume action missing on paused RunScreen: screen=" + context.computeOnClient(client -> client.gui.screen() == null ? "null" : client.gui.screen().getClass().getSimpleName())
                        + " labels=" + context.computeOnClient(client -> labels(client.gui.screen()))
                        + " status=" + service.runStatus() + " paused=" + service.runSnapshot().serverPaused()
                        + " busy=" + service.busy + " locallyActive=" + service.running());
                clickLabel(context, "Продолжить и подключиться");
                context.waitFor(client -> client.player != null && client.level != null && service.running()
                        && runId.equals(service.runId()) && service.runStatus().equals("running")
                        && !service.runSnapshot().serverPaused() && !service.busy, 1_200);
                LocalLibriumBackend.Run backendRun = api.currentRun();
                require(backendRun != null && runId.equals(backendRun.id) && "running".equals(backendRun.status)
                        && backendRun.pausedAtMillis < 0, "backend did not resume the same runId");
                assertEqualsCount(2, eventCalls(api, runId, "start").size(), "start and resume events");
                assertEqualsCount(1, eventCalls(api, runId, "disconnect").size(), "pause events after resume");
                long resumed = service.elapsedNowMilliseconds();
                long added = resumed - frozen;
                require(added >= 0 && added < 1_000, "out-of-world time leaked into run timer: frozen=" + frozen
                        + " resumed=" + resumed + " added=" + added + " outside=" + outside);
                require(backendRun.accumulatedPausedMillis + 100 >= outside, "backend did not account the out-of-world pause: "
                        + backendRun.accumulatedPausedMillis + " < " + outside);
                context.waitFor(client -> service.elapsedNowMilliseconds() >= resumed + 100, 100);
                require(service.elapsedNowMilliseconds() > resumed, "timer did not continue after resume");
                context.waitTicks(2);
                context.takeScreenshot("e2e-11-resumed-same-run");
                JsonObject item = new JsonObject();
                item.addProperty("runId", runId);
                item.addProperty("frozenElapsedMilliseconds", frozen);
                item.addProperty("resumedElapsedMilliseconds", resumed);
                item.addProperty("addedMilliseconds", added);
                item.addProperty("outsideWorldMillis", outside);
                item.addProperty("backendAccumulatedPausedMillis", backendRun.accumulatedPausedMillis);
                observations.add("E2E-11", item);
            });

            evidence.check("E2E-12", "Server dimension change is observed by the real client without disconnect pause or reset", () -> {
                String runId = service.runId();
                require(!runId.isEmpty() && service.running() && !service.busy, "E2E-12 requires an active run");
                String beforeDimension = context.computeOnClient(client -> client.level == null ? ""
                        : client.level.dimension().identifier().toString());
                require("minecraft:overworld".equals(beforeDimension), "expected overworld before dimension change, was " + beforeDimension);
                int resetsBefore = api.requests("/mod/runs/" + runId + "/reset").size();
                int disconnectsBefore = eventCalls(api, runId, "disconnect").size();
                int startsBefore = eventCalls(api, runId, "start").size();
                int finishesBefore = eventCalls(api, runId, "finish").size();
                long elapsedBefore = service.elapsedNowMilliseconds();
                server.runCommand("execute in minecraft:the_nether run fill 0 110 0 2 110 2 minecraft:glass");
                server.runCommand("effect give @a minecraft:resistance infinite 255");
                server.runCommand("execute in minecraft:the_nether run tp @a 1 111 1");
                context.waitFor(client -> client.level != null && client.player != null
                        && "minecraft:the_nether".equals(client.level.dimension().identifier().toString()), 600);
                context.waitFor(client -> client.gui.screen() == null, 600);
                context.waitTicks(5);
                require(runId.equals(service.runId()) && service.running() && service.runStatus().equals("running")
                        && !service.runSnapshot().serverPaused(), "dimension change paused, reset or cleared the run");
                LocalLibriumBackend.Run backendRun = api.currentRun();
                require(backendRun != null && runId.equals(backendRun.id) && "running".equals(backendRun.status)
                        && backendRun.pausedAtMillis < 0, "backend run changed during dimension transfer");
                assertEqualsCount(resetsBefore, api.requests("/mod/runs/" + runId + "/reset").size(), "reset calls during dimension change");
                assertEqualsCount(disconnectsBefore, eventCalls(api, runId, "disconnect").size(), "disconnect events during dimension change");
                assertEqualsCount(startsBefore, eventCalls(api, runId, "start").size(), "start events during dimension change");
                assertEqualsCount(finishesBefore, eventCalls(api, runId, "finish").size(), "finish events during dimension change");
                require(service.elapsedNowMilliseconds() > elapsedBefore, "timer did not continue across dimension change");
                context.takeScreenshot("e2e-12-dimension-change");
                JsonObject item = new JsonObject();
                item.addProperty("runId", runId);
                item.addProperty("fromDimension", beforeDimension);
                item.addProperty("toDimension", "minecraft:the_nether");
                item.addProperty("disconnectEventsDelta", eventCalls(api, runId, "disconnect").size() - disconnectsBefore);
                item.addProperty("resetCallsDelta", api.requests("/mod/runs/" + runId + "/reset").size() - resetsBefore);
                item.addProperty("elapsedBeforeMilliseconds", elapsedBefore);
                item.addProperty("elapsedAfterMilliseconds", service.elapsedNowMilliseconds());
                observations.add("E2E-12", item);
            });

            evidence.check("E2E-13", "Controlled HTTP API outage is observed by a real production heartbeat failure during the run", () -> {
                String runId = service.runId();
                require(!runId.isEmpty() && service.running() && !service.busy, "E2E-13 requires an active run");
                require(context.computeOnClient(client -> client.gui.screen() == null), "E2E-13 expects gameplay screen");
                int journalBefore = api.requests().size();
                int resetsBefore = api.requests("/mod/runs/" + runId + "/reset").size();
                int startsBefore = eventCalls(api, runId, "start").size();
                int finishesBefore = eventCalls(api, runId, "finish").size();
                long elapsedBefore = service.elapsedNowMilliseconds();
                api.stop();
                context.waitFor(client -> service.runSnapshot().deliveryUncertain()
                        && (service.message.contains("Нет связи с сервером Librium") || service.message.contains("прервано")), 900);
                require(runId.equals(service.runId()) && service.running() && service.runStatus().equals("running")
                        && !service.runSnapshot().serverPaused(), "API outage must not pause, reset or clear the active run");
                require(service.elapsedNowMilliseconds() > elapsedBefore, "local timer stopped during API outage");
                require(api.requests().size() == journalBefore, "stopped loopback API must not receive any request");
                assertEqualsCount(resetsBefore, api.requests("/mod/runs/" + runId + "/reset").size(), "reset calls during API outage");
                assertEqualsCount(startsBefore, eventCalls(api, runId, "start").size(), "start events during API outage");
                assertEqualsCount(finishesBefore, eventCalls(api, runId, "finish").size(), "finish events during API outage");
                String errorMessage = service.message;
                require(errorMessage.contains("Librium"), "API failure message missing: " + errorMessage);

                context.runOnClient(client -> client.gui.setScreen(new LibriumScreen(null)));
                context.waitForScreen(LibriumScreen.class);
                context.waitTicks(2);
                require(service.runSnapshot().deliveryUncertain() && errorMessage.equals(service.message),
                        "client error state was not observable on the real Librium screen");
                context.takeScreenshot("e2e-13-api-heartbeat-error");
                context.getInput().pressKey(InputConstants.KEY_ESCAPE);
                context.waitFor(client -> client.gui.screen() == null, 200);
                require(service.running() && runId.equals(service.runId()), "opening the error screen changed run state");
                JsonObject item = new JsonObject();
                item.addProperty("runId", runId);
                item.addProperty("deliveryUncertain", true);
                item.addProperty("message", errorMessage);
                item.addProperty("backendRequestsWhileStopped", api.requests().size() - journalBefore);
                item.addProperty("runStillActive", service.running());
                observations.add("E2E-13", item);
            });

            evidence.check("E2E-14", "Returned REST API catches the client up through production GET without repeated logical actions", () -> {
                String runId = service.runId();
                require(!runId.isEmpty() && service.running() && !service.busy, "E2E-14 requires the running run from E2E-13");
                long revisionBefore = api.currentRun().revision;
                int resetsBefore = api.requests("/mod/runs/" + runId + "/reset").size();
                int startsBefore = eventCalls(api, runId, "start").size();
                int finishesBefore = eventCalls(api, runId, "finish").size();
                api.restart();
                context.getInput().pressKey(InputConstants.KEY_J);
                context.waitForScreen(RunScreen.class);
                context.waitFor(client -> !service.busy, 400);
                int currentGetsBefore = api.requests("/mod/runs/current").size();
                clickLabel(context, "Обновить задание");
                context.waitFor(client -> !service.busy && !service.runSnapshot().deliveryUncertain()
                        && api.requests("/mod/runs/current").size() == currentGetsBefore + 1, 400);
                List<LocalLibriumBackend.RecordedRequest> currentGets = api.requests("/mod/runs/current");
                LocalLibriumBackend.RecordedRequest get = currentGets.get(currentGets.size() - 1);
                require(get.method().equals("GET") && get.status() == 200, "REST catch-up GET failed: " + get.status());
                require(runId.equals(service.runId()) && service.running() && service.runStatus().equals("running")
                        && !service.runSnapshot().serverPaused(), "REST recovery changed the active run");
                LocalLibriumBackend.Run backendRun = api.currentRun();
                require(backendRun != null && runId.equals(backendRun.id) && "running".equals(backendRun.status), "backend run changed on recovery");
                require(backendRun.revision == revisionBefore, "REST GET changed backend revision: " + revisionBefore + " -> " + backendRun.revision);
                assertEqualsCount(resetsBefore, api.requests("/mod/runs/" + runId + "/reset").size(), "reset calls during recovery");
                assertEqualsCount(startsBefore, eventCalls(api, runId, "start").size(), "start events during recovery");
                assertEqualsCount(finishesBefore, eventCalls(api, runId, "finish").size(), "finish events during recovery");
                long clientElapsed = service.elapsedNowMilliseconds();
                long backendElapsedNow = backendElapsed(backendRun);
                require(Math.abs(clientElapsed - backendElapsedNow) <= 1_000, "REST recovery did not reconcile timer: client="
                        + clientElapsed + " backend=" + backendElapsedNow);
                context.waitTicks(2);
                context.takeScreenshot("e2e-14-rest-recovered");
                context.getInput().pressKey(InputConstants.KEY_ESCAPE);
                context.waitFor(client -> client.gui.screen() == null, 200);
                require(service.running() && runId.equals(service.runId()), "returning to gameplay changed active run");
                JsonObject item = new JsonObject();
                item.addProperty("runId", runId);
                item.addProperty("getStatus", get.status());
                item.addProperty("deliveryUncertain", false);
                item.addProperty("revision", backendRun.revision);
                item.addProperty("clientElapsedMilliseconds", clientElapsed);
                item.addProperty("backendElapsedMilliseconds", backendElapsedNow);
                item.addProperty("resetCallsDelta", api.requests("/mod/runs/" + runId + "/reset").size() - resetsBefore);
                item.addProperty("startEventsDelta", eventCalls(api, runId, "start").size() - startsBefore);
                item.addProperty("finishEventsDelta", eventCalls(api, runId, "finish").size() - finishesBefore);
                observations.add("E2E-14", item);
            });

            evidence.check("E2E-15", "Lost committed finish response retries the same eventId with one backend finish and one user effect", () -> {
                String runId = service.runId();
                require(!runId.isEmpty() && service.running() && !service.busy, "E2E-15 requires an active run");
                int diamondsBefore = context.computeOnClient(client -> itemCount(client, "minecraft:diamond"));
                int chatBefore = finishChatCount(context);
                long revisionBefore = api.currentRun().revision;
                api.dropNext("/events", true);
                server.runCommand("give @a minecraft:diamond 1");
                context.waitFor(client -> itemCount(client, "minecraft:diamond") > diamondsBefore, 200);
                context.waitFor(client -> "finished".equals(api.currentRun().status) && service.runId().isEmpty()
                        && !service.running() && !service.busy, 600);
                context.waitFor(client -> {
                    String title = hudTitle(client);
                    return title.contains("Предмет получен") || title.contains("Получено");
                }, 100);

                List<LocalLibriumBackend.RecordedRequest> finishRequests = eventRequests(api, runId, "finish");
                assertEqualsCount(2, finishRequests.size(), "finish attempts after committed response loss");
                LocalLibriumBackend.RecordedRequest first = finishRequests.get(0);
                LocalLibriumBackend.RecordedRequest retry = finishRequests.get(1);
                JsonObject firstBody = json(first);
                JsonObject retryBody = json(retry);
                String eventId = firstBody.get("eventId").getAsString();
                UUID.fromString(eventId);
                require(eventId.equals(retryBody.get("eventId").getAsString()), "finish retry changed eventId");
                require(firstBody.equals(retryBody), "finish retry changed request payload");
                require("minecraft:diamond".equals(firstBody.get("targetId").getAsString()), "finish targetId mismatch");
                require(first.status() == 0, "first finish response should be lost after commit, status=" + first.status());
                require(retry.status() == 200 && retry.method().equals("POST"), "finish replay failed: " + retry.status());
                LocalLibriumBackend.Run backendRun = api.currentRun();
                require(backendRun != null && runId.equals(backendRun.id) && "finished".equals(backendRun.status),
                        "backend did not finish exactly this run");
                require(backendRun.revision == revisionBefore + 1, "duplicate logical finish changed revision: "
                        + revisionBefore + " -> " + backendRun.revision);
                require(backendRun.finishedElapsedMillis > 0, "backend finish elapsed is missing");
                assertEqualsCount(1, eventCalls(api, runId, "finish").size(), "accepted finish events");
                int chatAfter = finishChatCount(context);
                assertEqualsCount(chatBefore + 1, chatAfter, "finish notification chat effects");
                require(service.runId().isEmpty() && !service.running(), "finished run was not cleared from client state");
                context.takeScreenshot("e2e-15-finish-retried-same-event-id");

                JsonObject item = new JsonObject();
                item.addProperty("runId", runId);
                item.addProperty("eventId", eventId);
                JsonArray finishStatuses = new JsonArray();
                finishStatuses.add(first.status());
                finishStatuses.add(retry.status());
                item.add("requestStatuses", finishStatuses);
                item.addProperty("revisionBefore", revisionBefore);
                item.addProperty("revisionAfter", backendRun.revision);
                item.addProperty("acceptedFinishEvents", eventCalls(api, runId, "finish").size());
                item.addProperty("chatEffectsBefore", chatBefore);
                item.addProperty("chatEffectsAfter", chatAfter);
                observations.add("E2E-15", item);
            });
            completed = true;
        } finally {
            observations.addProperty("completed", completed);
            writeObservations(observations);
        }
    }

    static LocalLibriumBackend.Run prepareFinalFlowRun(ClientGameTestContext context, LocalLibriumBackend api,
                                                        TestDedicatedServerContext server, LibriumService service) {
        server.runCommand("clear @a");
        context.waitFor(client -> itemCount(client, "minecraft:diamond") == 0 && itemCount(client, "minecraft:dirt") == 0, 200);
        LocalLibriumBackend.Run run = api.issueModRun(new LocalLibriumBackend.Scenario(
                SERVER_ADDRESS, "minecraft:diamond", "Алмаз", "Test Survival", ClientRuntime.minecraftVersion()));
        context.runOnClient(client -> service.fetch());
        context.waitFor(client -> !service.busy && run.id.equals(service.runId()) && service.runStatus().equals("issued"), 400);
        context.getInput().pressKey(InputConstants.KEY_J);
        context.waitForScreen(RunScreen.class);
        clickLabel(context, "Начать и подключиться");
        context.waitFor(client -> client.player != null && client.level != null && service.running()
                && run.id.equals(service.runId()) && service.runStatus().equals("running") && !service.busy, 1_200);
        require("running".equals(api.currentRun().status) && run.id.equals(api.currentRun().id),
                "final flow run did not start on the dedicated server");
        assertEqualsCount(1, eventCalls(api, run.id, "start").size(), "final flow start events");
        return run;
    }

    private static List<LocalLibriumBackend.RecordedRequest> eventRequests(LocalLibriumBackend api, String runId, String type) {
        return api.requests("/mod/runs/" + runId + "/events").stream().filter(request -> type.equals(json(request).get("type").getAsString())).toList();
    }

    private static JsonObject json(LocalLibriumBackend.RecordedRequest request) {
        return JsonParser.parseString(request.body()).getAsJsonObject();
    }

    private static long backendElapsed(LocalLibriumBackend.Run run) {
        if (run.status.equals("finished")) return Math.max(0, run.finishedElapsedMillis);
        if (run.startedAtMillis == 0) return 0;
        long end = run.pausedAtMillis >= 0 ? run.pausedAtMillis : System.currentTimeMillis();
        return Math.max(0, end - run.startedAtMillis - run.accumulatedPausedMillis);
    }

    private static int finishChatCount(ClientGameTestContext context) {
        return context.computeOnClient(client -> {
            try {
                Object chat = client.gui.hud.getChat();
                var field = chat.getClass().getDeclaredField("allMessages");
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

    private static void writeObservations(JsonObject observations) {
        try {
            String suite = System.getProperty("speedruns.test.suite", "smoke");
            Path artifact = Path.of(System.getProperty("speedruns.test.artifactDir", "build/ci/client-metadata"))
                    .resolve("game-world-observations-" + suite + ".json");
            Files.createDirectories(artifact.getParent());
            Files.writeString(artifact, new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(observations), StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException failure) {
            System.err.println("Failed to write game world observations: " + failure);
        }
    }
}
