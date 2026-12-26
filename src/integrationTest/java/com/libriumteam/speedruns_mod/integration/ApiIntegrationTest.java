package com.libriumteam.speedruns_mod.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.libriumteam.speedruns_mod.IdempotentEventLedger;
import com.libriumteam.speedruns_mod.JdkHttpTransport;
import com.libriumteam.speedruns_mod.LibriumApiClient;
import com.libriumteam.speedruns_mod.LibriumApiClient.ApiException;
import com.libriumteam.speedruns_mod.LibriumApiClient.NoActiveRunException;
import com.libriumteam.speedruns_mod.RunData;
import com.libriumteam.speedruns_mod.RunStateOwner;
import com.libriumteam.speedruns_mod.RunTimer;
import com.libriumteam.speedruns_mod.SpeedrunRun;
import com.libriumteam.speedruns_mod.TargetItemTracker;
import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ApiIntegrationTest {
    private static final String TOKEN_FORMAT = "^ls[ar]_[A-Za-z0-9_-]{43}$";
    private LocalLibriumBackend backend;

    @BeforeEach void startBackend() { backend = new LocalLibriumBackend(); }
    @AfterEach void stopBackend() { if (backend != null) backend.close(); }

    private final class Fixture {
        final AtomicReference<String> access = new AtomicReference<>("");
        final LibriumApiClient client;
        String refresh;
        Fixture(Duration timeout) { client = new LibriumApiClient(backend::baseUrl, access::get, new JdkHttpTransport(), timeout); }
        Fixture() { this(Duration.ofSeconds(3)); }
        JsonObject pair() throws Exception {
            JsonObject device = client.post("/mod/auth/device", null, false);
            backend.approve(device.get("userCode").getAsString(), true);
            JsonObject tokenBody = new JsonObject(); tokenBody.addProperty("deviceCode", device.get("deviceCode").getAsString());
            JsonObject tokens = client.post("/mod/auth/token", tokenBody, false);
            access.set(tokens.get("accessToken").getAsString()); refresh = tokens.get("refreshToken").getAsString();
            return tokens;
        }
        JsonObject event(String runId, String id, String type, String targetId) throws Exception {
            JsonObject body = new JsonObject(); body.addProperty("eventId", id); body.addProperty("type", type); if (targetId != null) body.addProperty("targetId", targetId);
            return client.post("/mod/runs/" + runId + "/events", body, true);
        }
    }
    private static JsonObject body(String key, String value) { JsonObject object = new JsonObject(); object.addProperty(key, value); return object; }

    @Test @Tag("API-AUTH") @DisplayName("API pairing validates method path headers body auth and request count")
    void pairingContract() throws Exception {
        Fixture f = new Fixture();
        JsonObject device = f.client.post("/mod/auth/device", null, false);
        String deviceCode = device.get("deviceCode").getAsString(), userCode = device.get("userCode").getAsString();
        assertTrue(deviceCode.matches("^lsd_[A-Za-z0-9_-]{43}$"));
        assertTrue(userCode.matches("^[A-F0-9]{8}$"));
        assertEquals("/speedruns/connect", device.get("verificationPath").getAsString());
        assertEquals(600, device.get("expiresIn").getAsLong());
        assertEquals(5, device.get("interval").getAsLong());

        var initial = backend.requests("/mod/auth/device");
        assertEquals(1, initial.size());
        assertEquals("POST", initial.get(0).method());
        assertEquals("application/json", initial.get(0).headers().get("content-type"));
        assertEquals("application/json", initial.get(0).headers().get("accept"));
        assertFalse(initial.get(0).headers().containsKey("authorization"), "device code request is unauthenticated");
        assertEquals("{}", initial.get(0).body());

        JsonObject pending = f.client.post("/mod/auth/token", body("deviceCode", deviceCode), false);
        assertEquals("pending", pending.get("status").getAsString());
        assertEquals(1, backend.requests("/mod/auth/token").size());
        backend.approve(userCode, true);
        JsonObject approved = f.client.post("/mod/auth/token", body("deviceCode", deviceCode), false);
        assertEquals("approved", approved.get("status").getAsString());
        String access = approved.get("accessToken").getAsString(), refresh = approved.get("refreshToken").getAsString();
        assertTrue(access.matches(TOKEN_FORMAT)); assertTrue(refresh.matches(TOKEN_FORMAT)); assertFalse(access.equals(refresh));
        f.access.set(access);
        assertEquals("TestRunner", f.client.get("/mod/auth/me", true).get("nickname").getAsString());
        var me = backend.requests("/mod/auth/me");
        assertEquals("GET", me.get(0).method()); assertEquals("Bearer " + access, me.get(0).headers().get("authorization")); assertEquals("application/json", me.get(0).headers().get("accept")); assertEquals("", me.get(0).body());
        var tokenCalls = backend.requests("/mod/auth/token"); assertEquals(2, tokenCalls.size());
        for (var call : tokenCalls) { assertEquals("application/json", call.headers().get("content-type")); assertEquals(deviceCode, com.google.gson.JsonParser.parseString(call.body()).getAsJsonObject().get("deviceCode").getAsString()); assertFalse(call.headers().containsKey("authorization")); }
        assertTrue(backend.baseUrl().startsWith("http://127.0.0.1:"), "fixture is loopback only");
    }

    @Test @DisplayName("API denied pairing never issues tokens")
    void deniedPairing() throws Exception {
        Fixture f = new Fixture();
        JsonObject device = f.client.post("/mod/auth/device", null, false);
        backend.approve(device.get("userCode").getAsString(), false);
        JsonObject result = f.client.post("/mod/auth/token", body("deviceCode", device.get("deviceCode").getAsString()), false);
        assertEquals("denied", result.get("status").getAsString()); assertFalse(result.has("accessToken")); assertEquals(0, backend.requests("/mod/auth/me").size());
    }

    @Test @DisplayName("API refresh rotates both tokens and reuse revokes the session")
    void refreshRotation() throws Exception {
        Fixture f = new Fixture(); JsonObject first = f.pair(); String oldAccess = first.get("accessToken").getAsString(), oldRefresh = first.get("refreshToken").getAsString();
        JsonObject rotated = f.client.post("/mod/auth/refresh", body("refreshToken", oldRefresh), false);
        String newAccess = rotated.get("accessToken").getAsString(), newRefresh = rotated.get("refreshToken").getAsString();
        assertNotEquals(oldAccess, newAccess); assertNotEquals(oldRefresh, newRefresh);
        f.access.set(newAccess); assertEquals("TestRunner", f.client.get("/mod/auth/me", true).get("nickname").getAsString());
        ApiException reuse = assertThrows(ApiException.class, () -> f.client.post("/mod/auth/refresh", body("refreshToken", oldRefresh), false));
        assertEquals(401, reuse.status()); assertEquals("REAUTH_REQUIRED", reuse.code()); assertTrue(reuse.sessionExpired());
        ApiException revoked = assertThrows(ApiException.class, () -> f.client.get("/mod/auth/me", true));
        assertEquals(401, revoked.status()); assertEquals("REVOKED", revoked.code());
        assertEquals(2, backend.requests("/mod/auth/refresh").size());
    }

    @Test @DisplayName("API logout revokes access and refresh")
    void logout() throws Exception {
        Fixture f = new Fixture(); JsonObject tokens = f.pair();
        assertTrue(f.client.post("/mod/auth/logout", null, true).get("revoked").getAsBoolean());
        ApiException me = assertThrows(ApiException.class, () -> f.client.get("/mod/auth/me", true)); assertEquals("REVOKED", me.code());
        ApiException refresh = assertThrows(ApiException.class, () -> f.client.post("/mod/auth/refresh", body("refreshToken", tokens.get("refreshToken").getAsString()), false)); assertEquals(401, refresh.status());
        var logoutCall = backend.requests("/mod/auth/logout").get(0); assertEquals("Bearer " + tokens.get("accessToken").getAsString(), logoutCall.headers().get("authorization")); assertEquals("POST", logoutCall.method());
    }

    @Test @DisplayName("API device limit is enforced atomically and frees after logout")
    void deviceLimit() throws Exception {
        backend.close(); backend = new LocalLibriumBackend(1);
        Fixture first = new Fixture(); first.pair();
        Fixture second = new Fixture(); JsonObject device = second.client.post("/mod/auth/device", null, false); backend.approve(device.get("userCode").getAsString(), true);
        ApiException limited = assertThrows(ApiException.class, () -> second.client.post("/mod/auth/token", body("deviceCode", device.get("deviceCode").getAsString()), false));
        assertEquals(409, limited.status()); assertEquals("DEVICE_LIMIT_REACHED", limited.code()); assertFalse(second.access.get().startsWith("lsa_"));
        first.client.post("/mod/auth/logout", null, true);
        JsonObject retried = second.client.post("/mod/auth/token", body("deviceCode", device.get("deviceCode").getAsString()), false);
        assertEquals("approved", retried.get("status").getAsString());
    }

    @Test @DisplayName("API auth is required for current run and wrong bearer is rejected")
    void currentRequiresAuth() throws Exception {
        backend.issueModRun(); Fixture anonymous = new Fixture();
        ApiException denied = assertThrows(ApiException.class, () -> anonymous.client.get("/mod/runs/current", false));
        assertEquals(401, denied.status()); assertEquals("UNAUTHORIZED", denied.code()); assertTrue(denied.sessionExpired());
        anonymous.access.set("lsa_invalid"); ApiException wrong = assertThrows(ApiException.class, () -> anonymous.client.get("/mod/runs/current", true)); assertEquals(401, wrong.status());
        assertTrue(backend.requests("/mod/runs/current").stream().allMatch(r -> r.method().equals("GET")));
    }

    @Test @Tag("API-RUNS") @DisplayName("API run lifecycle start pause resume reject wrong target finish")
    void runLifecycle() throws Exception {
        var run = backend.issueModRun(); Fixture f = new Fixture(); f.pair();
        JsonObject current = f.client.get("/mod/runs/current", true);
        RunData snapshot = RunData.parse(current);
        assertEquals(run.id, snapshot.runId()); assertEquals(RunData.Status.ISSUED, snapshot.status()); assertEquals("minecraft:diamond", snapshot.targetId());
        String startId = UUID.randomUUID().toString(); String wrongId = UUID.randomUUID().toString(), finishId = UUID.randomUUID().toString(), hbId = UUID.randomUUID().toString(), disconnectId = UUID.randomUUID().toString();
        JsonObject started = f.event(run.id, startId, "start", null);
        assertEquals("running", started.get("status").getAsString()); assertEquals("running", started.get("eventStatus").getAsString()); assertFalse(started.get("replayed").getAsBoolean());
        long revisionAfterStart = started.get("revision").getAsLong();
        Thread.sleep(25);
        JsonObject hb = f.event(run.id, hbId, "heartbeat", null); assertEquals("running", hb.get("status").getAsString()); assertEquals(revisionAfterStart, hb.get("revision").getAsLong(), "heartbeat is not a state transition");
        JsonObject paused = f.event(run.id, disconnectId, "disconnect", null); assertEquals("running", paused.get("status").getAsString()); long frozen = paused.get("elapsedMilliseconds").getAsLong(); assertTrue(paused.get("revision").getAsLong() > revisionAfterStart);
        Thread.sleep(30);
        ApiException pausedHeartbeat = assertThrows(ApiException.class, () -> f.event(run.id, UUID.randomUUID().toString(), "heartbeat", null)); assertEquals("RUN_PAUSED", pausedHeartbeat.code()); assertEquals(409, pausedHeartbeat.status());
        ApiException pausedFinish = assertThrows(ApiException.class, () -> f.event(run.id, UUID.randomUUID().toString(), "finish", run.targetId)); assertEquals("RUN_PAUSED", pausedFinish.code());
        JsonObject resumed = f.event(run.id, UUID.randomUUID().toString(), "start", null); assertEquals("running", resumed.get("status").getAsString());
        ApiException wrongTarget = assertThrows(ApiException.class, () -> f.event(run.id, wrongId, "finish", "minecraft:dirt")); assertEquals(400, wrongTarget.status()); assertEquals("WRONG_TARGET", wrongTarget.code());
        Thread.sleep(15);
        JsonObject finished = f.event(run.id, finishId, "finish", run.targetId); assertEquals("finished", finished.get("status").getAsString()); assertTrue(finished.has("seconds")); assertEquals("finished", finished.get("eventStatus").getAsString());
        assertTrue(finished.get("elapsedMilliseconds").getAsLong() < 5_000L, "real waiting is bounded and pause time is excluded");
        ApiException invalid = assertThrows(ApiException.class, () -> f.event(run.id, UUID.randomUUID().toString(), "finish", run.targetId)); assertEquals(409, invalid.status()); assertEquals("INVALID_RUN_TRANSITION", invalid.code());
        assertThrows(NoActiveRunException.class, () -> f.client.get("/mod/runs/current", true));
        for (String type : new String[] {"start", "heartbeat", "disconnect", "finish"}) {
            var calls = backend.requests("/mod/runs/" + run.id + "/events").stream().filter(r -> com.google.gson.JsonParser.parseString(r.body()).getAsJsonObject().get("type").getAsString().equals(type)).toList();
            assertFalse(calls.isEmpty()); for (var call : calls) { assertEquals("POST", call.method()); assertEquals("Bearer " + f.access.get(), call.headers().get("authorization")); assertEquals("application/json", call.headers().get("content-type")); }
        }
        assertTrue(backend.requests("/mod/runs/" + run.id + "/events").stream().allMatch(r -> com.google.gson.JsonParser.parseString(r.body()).getAsJsonObject().has("eventId")), "every event has an operation id");
    }

    @Test @Tag("API-RUNS") @DisplayName("API full projection drives production owner through confirmed start pause resume and stale replay")
    void productionOwnerUsesFullProjectionContract() throws Exception {
        var run = backend.issueModRun(); Fixture f = new Fixture(); f.pair();
        AtomicLong nanos = new AtomicLong(1_000_000_000L);
        RunStateOwner owner = new RunStateOwner(new SpeedrunRun(), new RunTimer(nanos::get), new TargetItemTracker(), new IdempotentEventLedger());
        long session = 1L;
        RunData initial = RunData.parse(f.client.get("/mod/runs/current", true));
        assertEquals(RunStateOwner.ApplyResult.APPLIED, owner.applyFetchSnapshot(owner.context(session), session, initial));
        assertEquals(RunData.Status.ISSUED, initial.status()); assertNull(initial.pausedAt());

        RunStateOwner.Operation start = owner.beginStart(session);
        assertNotNull(start);
        String startEventId = start.eventId();
        RunData.EventProjection started = RunData.parseEvent(f.event(run.id, startEventId, "start", null));
        assertEquals("running", started.eventStatus()); assertFalse(started.replayed()); assertEquals(RunData.Status.RUNNING, started.run().status()); assertNull(started.run().pausedAt());
        assertEquals(RunStateOwner.ApplyResult.CONFIRMED_START, owner.applyEventResponse(start, session, started.run()));
        owner.resolveEvent(start);
        assertTrue(owner.snapshot().locallyActive());
        nanos.addAndGet(1_500_000_000L);

        RunStateOwner.Operation disconnect = owner.beginEvent(session, IdempotentEventLedger.EventType.DISCONNECT);
        assertNotNull(disconnect);
        RunData.EventProjection paused = RunData.parseEvent(f.event(run.id, disconnect.eventId(), "disconnect", null));
        assertEquals("running", paused.eventStatus()); assertEquals(RunData.Status.RUNNING, paused.run().status()); assertTrue(paused.run().paused()); assertNotNull(paused.run().pausedAt());
        assertEquals(RunStateOwner.ApplyResult.APPLIED, owner.applyEventResponse(disconnect, session, paused.run()));
        owner.resolveEvent(disconnect);
        long frozen = owner.snapshot().elapsedMilliseconds();
        assertTrue(owner.snapshot().serverPaused()); assertFalse(owner.snapshot().locallyActive());
        nanos.addAndGet(60_000_000_000L);
        assertEquals(frozen, owner.snapshot().elapsedMilliseconds());

        RunStateOwner.Operation resume = owner.beginStart(session);
        assertNotNull(resume);
        RunData.EventProjection resumed = RunData.parseEvent(f.event(run.id, resume.eventId(), "start", null));
        assertEquals("running", resumed.eventStatus()); assertNull(resumed.run().pausedAt()); assertEquals(RunData.Status.RUNNING, resumed.run().status());
        assertEquals(RunStateOwner.ApplyResult.CONFIRMED_START, owner.applyEventResponse(resume, session, resumed.run()));
        owner.resolveEvent(resume);
        assertTrue(owner.snapshot().locallyActive());
        long resumedBase = resumed.run().elapsedMilliseconds();
        assertEquals(resumedBase, owner.snapshot().elapsedMilliseconds());
        nanos.addAndGet(500_000_000L);
        assertEquals(resumedBase + 500, owner.snapshot().elapsedMilliseconds());

        RunData.EventProjection replay = RunData.parseEvent(f.event(run.id, startEventId, "start", null));
        assertTrue(replay.replayed()); assertEquals("running", replay.eventStatus()); assertEquals(resumed.run().revision(), replay.run().revision());
        assertEquals(RunStateOwner.ApplyResult.STALE_TASK, owner.applyEventResponse(start, session, replay.run()));
        assertTrue(owner.snapshot().locallyActive());

        RunStateOwner.Operation finish = owner.beginEvent(session, IdempotentEventLedger.EventType.FINISH);
        assertNotNull(finish);
        RunData.EventProjection finished = RunData.parseEvent(f.event(run.id, finish.eventId(), "finish", run.targetId));
        assertEquals("finished", finished.eventStatus()); assertFalse(finished.replayed()); assertEquals(RunData.Status.FINISHED, finished.run().status()); assertNull(finished.run().pausedAt());
        assertEquals(RunStateOwner.ApplyResult.APPLIED, owner.applyEventResponse(finish, session, finished.run()));
        owner.resolveEvent(finish);
        assertEquals("finished", owner.snapshot().status()); assertFalse(owner.snapshot().locallyActive());
    }

    @Test @Tag("API-IDEMPOTENCY") @DisplayName("API event replay is idempotent and conflicting payload is rejected")
    void eventReplay() throws Exception {
        var run = backend.issueModRun(); Fixture f = new Fixture(); f.pair(); String id = UUID.randomUUID().toString();
        JsonObject first = f.event(run.id, id, "start", null); long revision = first.get("revision").getAsLong();
        JsonObject replay = f.event(run.id, id, "start", null); assertTrue(replay.get("replayed").getAsBoolean()); assertEquals("running", replay.get("eventStatus").getAsString()); assertEquals(revision, replay.get("revision").getAsLong());
        ApiException conflict = assertThrows(ApiException.class, () -> f.event(run.id, id, "heartbeat", null)); assertEquals(409, conflict.status()); assertEquals("EVENT_ID_CONFLICT", conflict.code());
        var calls = backend.requests("/mod/runs/" + run.id + "/events"); assertEquals(2, calls.stream().filter(r -> r.status() == 200).count()); assertEquals(revision, backend.currentRun().revision); assertEquals("running", backend.currentRun().status);
    }

    @Test @Tag("API-IDEMPOTENCY") @DisplayName("API reset is idempotent and issues one fresh attempt at zero")
    void resetReplay() throws Exception {
        var original = backend.issueModRun(); Fixture f = new Fixture(); f.pair(); f.event(original.id, UUID.randomUUID().toString(), "start", null); Thread.sleep(15);
        String requestId = UUID.randomUUID().toString(); JsonObject reset = new JsonObject(); reset.addProperty("requestId", requestId); reset.addProperty("reason", "death");
        JsonObject first = f.client.post("/mod/runs/" + original.id + "/reset", reset, true); String freshId = first.get("runId").getAsString();
        assertNotEquals(original.id, freshId); assertEquals("issued", first.get("status").getAsString()); assertEquals(0, first.get("elapsedMilliseconds").getAsLong()); assertFalse(first.get("replayed").getAsBoolean());
        JsonObject replay = f.client.post("/mod/runs/" + original.id + "/reset", reset, true); assertTrue(replay.get("replayed").getAsBoolean()); assertEquals(freshId, replay.get("runId").getAsString()); assertEquals(0, replay.get("elapsedMilliseconds").getAsLong());
        reset.addProperty("reason", "cancel"); ApiException conflict = assertThrows(ApiException.class, () -> f.client.post("/mod/runs/" + original.id + "/reset", reset, true)); assertEquals("ISSUE_REQUEST_CONFLICT", conflict.code()); reset.addProperty("reason", "death");
        ApiException oldRun = assertThrows(ApiException.class, () -> f.event(original.id, UUID.randomUUID().toString(), "heartbeat", null)); assertEquals("RUN_NOT_FOUND", oldRun.code());
        var resetCalls = backend.requests("/mod/runs/" + original.id + "/reset");
        assertEquals(3, resetCalls.size(), "create, exact replay and conflicting replay"); assertEquals(2, resetCalls.stream().filter(r -> r.status() == 200).count()); assertEquals(1, resetCalls.stream().filter(r -> r.status() == 409).count());
        assertEquals(freshId, backend.currentRun().id);
        JsonObject restart = f.event(freshId, UUID.randomUUID().toString(), "start", null); assertEquals("running", restart.get("status").getAsString());
        String cancelId = UUID.randomUUID().toString(); reset.addProperty("requestId", cancelId); reset.addProperty("reason", "cancel"); JsonObject cancelled = f.client.post("/mod/runs/" + freshId + "/reset", reset, true); assertEquals("issued", cancelled.get("status").getAsString()); assertNotEquals(freshId, cancelled.get("runId").getAsString());
    }

    @Test @Tag("API-IDEMPOTENCY") @DisplayName("API lost responses are retried with the same ids without duplicate logical operations")
    void lostResponsesAndIdempotentRetries() throws Exception {
        var run = backend.issueModRun(); Fixture f = new Fixture(); f.pair(); var ledger = new IdempotentEventLedger();
        String startId = ledger.eventId(IdempotentEventLedger.EventType.START, run.id);
        backend.dropNext("/events", true);
        assertEquals(1, ledger.beginEventAttempt(IdempotentEventLedger.EventType.START, run.id));
        assertThrows(IOException.class, () -> f.event(run.id, startId, "start", null));
        assertEquals("running", backend.currentRun().status, "server committed before the response was lost");
        assertEquals(2, ledger.beginEventAttempt(IdempotentEventLedger.EventType.START, run.id));
        JsonObject replayedStart = f.event(run.id, startId, "start", null); assertTrue(replayedStart.get("replayed").getAsBoolean()); assertEquals("running", replayedStart.get("eventStatus").getAsString()); ledger.resolveEvent(IdempotentEventLedger.EventType.START, run.id);
        long startedRevision = backend.currentRun().revision;

        String finishId = ledger.eventId(IdempotentEventLedger.EventType.FINISH, run.id); backend.dropNext("/events", true);
        ledger.beginEventAttempt(IdempotentEventLedger.EventType.FINISH, run.id);
        assertThrows(IOException.class, () -> f.event(run.id, finishId, "finish", run.targetId));
        assertEquals("finished", backend.currentRun().status); assertEquals(startedRevision + 1, backend.currentRun().revision);
        ledger.beginEventAttempt(IdempotentEventLedger.EventType.FINISH, run.id);
        JsonObject replayedFinish = f.event(run.id, finishId, "finish", run.targetId); assertTrue(replayedFinish.get("replayed").getAsBoolean()); assertEquals("finished", replayedFinish.get("eventStatus").getAsString()); assertEquals(startedRevision + 1, backend.currentRun().revision, "no second logical finish");
        assertEquals(2, ledger.eventAttempts(IdempotentEventLedger.EventType.FINISH, run.id)); ledger.resolveEvent(IdempotentEventLedger.EventType.FINISH, run.id);

        var fresh = backend.issueModRun(); f.event(fresh.id, UUID.randomUUID().toString(), "start", null); String requestId = ledger.resetRequestId(fresh.id, "cancel"); backend.dropNext("/reset", true); ledger.beginResetAttempt(fresh.id, "cancel");
        JsonObject reset = new JsonObject(); reset.addProperty("requestId", requestId); reset.addProperty("reason", "cancel");
        assertThrows(IOException.class, () -> f.client.post("/mod/runs/" + fresh.id + "/reset", reset, true));
        String committedRunId = backend.currentRun().id; assertNotEquals(fresh.id, committedRunId);
        ledger.beginResetAttempt(fresh.id, "cancel"); JsonObject replayedReset = f.client.post("/mod/runs/" + fresh.id + "/reset", reset, true); assertTrue(replayedReset.get("replayed").getAsBoolean()); assertEquals(committedRunId, replayedReset.get("runId").getAsString());
        assertEquals(2, ledger.resetAttempts("cancel")); ledger.resolveReset("cancel"); assertFalse(ledger.hasPendingEvent(IdempotentEventLedger.EventType.FINISH, run.id));
        var eventCalls = backend.requests("/mod/runs/" + run.id + "/events");
        assertEquals(4, eventCalls.size(), "two lost responses and exactly two idempotent retries reached the backend");
        assertEquals(2, eventCalls.stream().filter(r -> r.status() == 0).count()); assertEquals(2, eventCalls.stream().filter(r -> r.status() == 200).count());
        assertEquals(startId, com.google.gson.JsonParser.parseString(eventCalls.get(0).body()).getAsJsonObject().get("eventId").getAsString());
        assertEquals(startId, com.google.gson.JsonParser.parseString(eventCalls.get(1).body()).getAsJsonObject().get("eventId").getAsString());
        var finishBodies = backend.requests("/mod/runs/" + run.id + "/events").stream().map(r -> com.google.gson.JsonParser.parseString(r.body()).getAsJsonObject()).filter(b -> b.get("type").getAsString().equals("finish")).toList();
        assertEquals(2, finishBodies.size()); assertEquals(finishId, finishBodies.get(0).get("eventId").getAsString()); assertEquals(finishBodies.get(0).get("eventId").getAsString(), finishBodies.get(1).get("eventId").getAsString());
    }

    @ParameterizedTest(name = "HTTP {0} is classified without hanging") @ValueSource(ints = {400, 401, 403, 404, 429, 500, 503}) @Tag("API-ERRORS")
    @DisplayName("API maps HTTP failures to typed errors")
    void mapsHttpErrors(int status) throws Exception {
        Fixture f = new Fixture(); f.access.set("lsa_synthetic");
        backend.failNext("/mod/auth/me", status, "FAULT_" + status);
        ApiException error = assertThrows(ApiException.class, () -> f.client.get("/mod/auth/me", true));
        assertEquals(status, error.status()); assertEquals("FAULT_" + status, error.code()); assertEquals(status == 401, error.sessionExpired());
    }

    @Test @Tag("API-ERRORS") @DisplayName("API rejects malformed empty and incomplete successful responses then recovers")
    void malformedResponsesRecover() throws Exception {
        Fixture f = new Fixture(); f.pair();
        for (String raw : new String[] {"{broken", "", "{\"success\":true}", "[]", "null"}) {
            backend.rawNext("/mod/auth/me", 200, raw);
            assertThrows(LibriumApiClient.InvalidResponseException.class, () -> f.client.get("/mod/auth/me", true), "payload: " + raw);
        }
        assertEquals("TestRunner", f.client.get("/mod/auth/me", true).get("nickname").getAsString(), "client remains usable after every bad response");
        JsonObject base = com.google.gson.JsonParser.parseString("{\"runId\":\"r\",\"address\":\"127.0.0.1:25565\",\"targetId\":\"minecraft:diamond\",\"status\":\"issued\"}").getAsJsonObject();
        assertEquals(RunData.Status.ISSUED, RunData.parse(base).status());
        for (String required : new String[] {"runId", "address", "targetId", "status"}) { JsonObject broken = base.deepCopy(); broken.remove(required); assertThrows(IllegalArgumentException.class, () -> RunData.parse(broken), required); }
        JsonObject unknown = base.deepCopy(); unknown.addProperty("status", "teleported"); assertThrows(IllegalArgumentException.class, () -> RunData.parse(unknown));
        JsonObject negative = base.deepCopy(); negative.addProperty("elapsedMilliseconds", -1); assertThrows(IllegalArgumentException.class, () -> RunData.parse(negative));
        JsonObject wrongType = base.deepCopy(); wrongType.addProperty("revision", "many"); assertThrows(IllegalArgumentException.class, () -> RunData.parse(wrongType));
        assertThrows(IllegalArgumentException.class, () -> RunData.parse(null));
    }

    @Test @Tag("API-ERRORS") @DisplayName("API slow response times out, disconnect is recoverable, stopped backend restarts")
    void timeoutDisconnectRecovery() throws Exception {
        Fixture f = new Fixture(Duration.ofMillis(160)); f.pair();
        backend.delayNext("/mod/auth/me", 550);
        long before = System.nanoTime();
        assertThrows(HttpTimeoutException.class, () -> f.client.get("/mod/auth/me", true));
        long elapsedMillis = Duration.ofNanos(System.nanoTime() - before).toMillis(); assertTrue(elapsedMillis < 2_000, "timeout must not hang the caller");
        assertEquals("TestRunner", f.client.get("/mod/auth/me", true).get("nickname").getAsString(), "slow response does not invalidate the session");
        var run = backend.issueModRun(); backend.dropNext("/events", false);
        JsonObject heartbeat = new JsonObject(); heartbeat.addProperty("eventId", UUID.randomUUID().toString()); heartbeat.addProperty("type", "heartbeat");
        assertThrows(IOException.class, () -> f.client.post("/mod/runs/" + run.id + "/events", heartbeat, true), "a non-idempotent POST is not silently retried after connection loss");
        assertEquals("TestRunner", f.client.get("/mod/auth/me", true).get("nickname").getAsString(), "connection drop does not invalidate the session");
        backend.stop();
        assertThrows(IOException.class, () -> f.client.get("/mod/auth/me", true));
        backend.restart();
        assertEquals("TestRunner", f.client.get("/mod/auth/me", true).get("nickname").getAsString(), "service recovers when the backend returns");
        assertTrue(backend.requests("/mod/auth/me").size() >= 3);
    }
}
