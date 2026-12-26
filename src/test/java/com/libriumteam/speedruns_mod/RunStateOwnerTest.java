package com.libriumteam.speedruns_mod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.libriumteam.speedruns_mod.JsonCompat;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RunStateOwnerTest {
    private static final long SESSION = 7L;
    private static final String RUN_A = "run-a";
    private static final String PAUSED_AT = "2026-12-26T00:00:00Z";

    private final AtomicLong nanos = new AtomicLong(1_000_000_000L);
    private final AtomicInteger ids = new AtomicInteger();
    private IdempotentEventLedger ledger;
    private RunStateOwner owner;

    @BeforeEach void setUp() {
        ledger = new IdempotentEventLedger(() -> "id-" + ids.incrementAndGet());
        owner = new RunStateOwner(new SpeedrunRun(), new RunTimer(nanos::get), new TargetItemTracker(), ledger);
    }

    private void advanceMillis(long millis) { nanos.addAndGet(millis * 1_000_000L); }

    private static RunData projection(String runId, long revision, RunData.Status status, long elapsedMillis, String pausedAt) {
        return new RunData(runId, "127.0.0.1:25575", "minecraft:diamond", "Алмаз", "Test Survival", "test-version",
                status, elapsedMillis, revision, pausedAt);
    }

    private void loadIssued(String runId, long revision) {
        assertEquals(RunStateOwner.ApplyResult.APPLIED,
                owner.applyFetchSnapshot(owner.context(SESSION), SESSION, projection(runId, revision, RunData.Status.ISSUED, 0, null)));
    }

    private RunStateOwner.Operation confirmRunning(String runId, long revision, long elapsedMillis) {
        RunStateOwner.Operation start = owner.beginStart(SESSION);
        assertNotNull(start);
        assertEquals(RunStateOwner.ApplyResult.CONFIRMED_START,
                owner.applyEventResponse(start, SESSION, projection(runId, revision, RunData.Status.RUNNING, elapsedMillis, null)));
        return start;
    }

    @Test @DisplayName("RUN-OWNER late start response cannot overwrite a newer run")
    void lateStartAfterNewRunIsIgnored() {
        loadIssued(RUN_A, 1);
        RunStateOwner.Operation lateStart = owner.beginStart(SESSION);
        assertNotNull(lateStart);
        assertEquals(RunStateOwner.ApplyResult.APPLIED,
                owner.applyRealtimeSnapshot(owner.context(SESSION), SESSION,
                        projection("run-b", 2, RunData.Status.ISSUED, 0, null)));

        assertEquals(RunStateOwner.ApplyResult.STALE_TASK,
                owner.applyEventResponse(lateStart, SESSION,
                        projection(RUN_A, 2, RunData.Status.RUNNING, 500, null)));
        RunStateOwner.Snapshot snapshot = owner.snapshot();
        assertEquals("run-b", snapshot.runId());
        assertEquals("issued", snapshot.status());
        assertEquals(0, snapshot.elapsedMilliseconds());
        assertFalse(snapshot.startPending());
        assertFalse(snapshot.locallyActive());
    }

    @Test @DisplayName("RUN-OWNER late current and empty REST responses cannot overwrite a newer transition")
    void lateCurrentAndEmptyAreRejected() {
        loadIssued(RUN_A, 1);
        RunStateOwner.Context oldFetch = owner.context(SESSION);
        confirmRunning(RUN_A, 2, 100);
        advanceMillis(1_000);
        assertEquals(1_100, owner.snapshot().elapsedMilliseconds());

        assertEquals(RunStateOwner.ApplyResult.STALE_TASK,
                owner.applyFetchSnapshot(oldFetch, SESSION, projection(RUN_A, 1, RunData.Status.ISSUED, 0, null)));
        assertEquals(RunStateOwner.ApplyResult.STALE_TASK, owner.applyEmptySnapshot(oldFetch, SESSION));
        RunStateOwner.Snapshot snapshot = owner.snapshot();
        assertEquals(RUN_A, snapshot.runId());
        assertEquals("running", snapshot.status());
        assertEquals(2, snapshot.revision());
        assertTrue(snapshot.locallyActive());

        RunStateOwner.Context newerFetch = owner.context(SESSION);
        assertEquals(RunStateOwner.ApplyResult.APPLIED,
                owner.applyFetchSnapshot(newerFetch, SESSION, projection(RUN_A, 3, RunData.Status.RUNNING, 200, null)));
        assertEquals(RunStateOwner.ApplyResult.STALE_REVISION,
                owner.applyFetchSnapshot(owner.context(SESSION), SESSION, projection(RUN_A, 2, RunData.Status.RUNNING, 100, null)));
        assertEquals(3, owner.snapshot().revision());
    }

    @Test @DisplayName("RUN-OWNER late finish and reset responses are rejected after a newer run transition")
    void lateFinishAndResetAreRejected() {
        loadIssued(RUN_A, 1);
        confirmRunning(RUN_A, 2, 400);
        RunStateOwner.Operation lateFinish = owner.beginEvent(SESSION, IdempotentEventLedger.EventType.FINISH);
        assertNotNull(lateFinish);
        assertTrue(owner.snapshot().finishPending());
        assertEquals("running", owner.snapshot().status());

        assertEquals(RunStateOwner.ApplyResult.APPLIED,
                owner.applyRealtimeSnapshot(owner.context(SESSION), SESSION,
                        projection("run-b", 1, RunData.Status.ISSUED, 0, null)));
        assertEquals(RunStateOwner.ApplyResult.STALE_TASK,
                owner.applyEventResponse(lateFinish, SESSION,
                        projection(RUN_A, 3, RunData.Status.FINISHED, 500, null)));
        assertEquals("run-b", owner.snapshot().runId());
        assertEquals("issued", owner.snapshot().status());
        assertFalse(owner.snapshot().finishPending());

        RunStateOwner.ResetOperation firstReset = owner.beginReset(SESSION, "death");
        assertNotNull(firstReset);
        assertTrue(owner.failReset(firstReset, SESSION));
        assertEquals(RunStateOwner.ApplyResult.APPLIED,
                owner.applyFetchSnapshot(owner.context(SESSION), SESSION,
                        projection("run-c", 1, RunData.Status.ISSUED, 0, null)));
        assertEquals(RunStateOwner.ApplyResult.STALE_TASK,
                owner.applyResetResponse(firstReset, SESSION, projection("stale-reset", 1, RunData.Status.ISSUED, 0, null)));
        assertEquals("run-c", owner.snapshot().runId());

        RunStateOwner.ResetOperation secondReset = owner.beginReset(SESSION, "cancel");
        assertNotNull(secondReset);
        assertEquals(RunStateOwner.ApplyResult.APPLIED,
                owner.applyResetResponse(secondReset, SESSION, projection("run-d", 1, RunData.Status.ISSUED, 0, null)));
        assertEquals(RunStateOwner.ApplyResult.STALE_TASK,
                owner.applyResetResponse(secondReset, SESSION, projection("run-e", 1, RunData.Status.ISSUED, 0, null)));
        assertEquals("run-d", owner.snapshot().runId());
    }

    @Test @DisplayName("RUN-OWNER confirmed start requires successful response and starts monotonic timer")
    void confirmedStartIsNotOptimistic() {
        loadIssued(RUN_A, 1);
        advanceMillis(5_000);
        assertEquals(0, owner.snapshot().elapsedMilliseconds());
        RunStateOwner.Operation start = owner.beginStart(SESSION);
        assertNotNull(start);
        RunStateOwner.Snapshot pending = owner.snapshot();
        assertEquals("issued", pending.status());
        assertTrue(pending.startPending());
        assertFalse(pending.locallyActive());
        assertFalse(pending.serverRunning());
        advanceMillis(1_000);
        assertEquals(0, pending.elapsedMilliseconds());
        assertEquals(0, owner.snapshot().elapsedMilliseconds());

        assertEquals(RunStateOwner.ApplyResult.CONFIRMED_START,
                owner.applyEventResponse(start, SESSION, projection(RUN_A, 2, RunData.Status.RUNNING, 125, null)));
        RunStateOwner.Snapshot running = owner.snapshot();
        assertEquals("running", running.status());
        assertTrue(running.serverRunning());
        assertTrue(running.locallyActive());
        assertFalse(running.startPending());
        assertFalse(running.paused());
        assertEquals(125, running.elapsedMilliseconds());
        advanceMillis(1_000);
        assertEquals(1_125, owner.snapshot().elapsedMilliseconds());
    }

    @Test @DisplayName("RUN-OWNER server RUNNING without local confirms is distinct from locally active start")
    void serverRunningIsNotLocallyActive() {
        assertEquals(RunStateOwner.ApplyResult.APPLIED,
                owner.applyFetchSnapshot(owner.context(SESSION), SESSION,
                        projection(RUN_A, 5, RunData.Status.RUNNING, 2_500, null)));
        RunStateOwner.Snapshot running = owner.snapshot();
        assertEquals("running", running.status());
        assertTrue(running.serverRunning());
        assertFalse(running.serverPaused());
        assertFalse(running.locallyActive());
        assertEquals(2_500, running.elapsedMilliseconds());
        advanceMillis(500);
        assertEquals(2_500, owner.snapshot().elapsedMilliseconds(), "server RUNNING alone must not run the local timer");
    }

    @Test @DisplayName("RUN-OWNER confirmed pause freezes timer and confirmed resume continues monotonically")
    void confirmedPauseAndResume() {
        loadIssued(RUN_A, 1);
        confirmRunning(RUN_A, 2, 0);
        advanceMillis(5_000);
        assertEquals(5_000, owner.snapshot().elapsedMilliseconds());

        RunStateOwner.Operation disconnect = owner.beginEvent(SESSION, IdempotentEventLedger.EventType.DISCONNECT);
        assertNotNull(disconnect);
        assertTrue(owner.snapshot().locallyActive(), "pause is not applied before the successful response");
        assertFalse(owner.snapshot().paused());
        advanceMillis(1_000);
        assertEquals(6_000, owner.snapshot().elapsedMilliseconds());

        assertEquals(RunStateOwner.ApplyResult.APPLIED,
                owner.applyEventResponse(disconnect, SESSION,
                        projection(RUN_A, 3, RunData.Status.RUNNING, 6_000, PAUSED_AT)));
        RunStateOwner.Snapshot paused = owner.snapshot();
        assertEquals("running", paused.status());
        assertTrue(paused.serverRunning());
        assertTrue(paused.serverPaused());
        assertTrue(paused.paused());
        assertFalse(paused.locallyActive());
        assertEquals(6_000, paused.elapsedMilliseconds());
        advanceMillis(60_000);
        assertEquals(6_000, owner.snapshot().elapsedMilliseconds());

        RunStateOwner.Operation resume = owner.beginStart(SESSION);
        assertNotNull(resume);
        RunStateOwner.Snapshot resumePending = owner.snapshot();
        assertEquals("running", resumePending.status());
        assertTrue(resumePending.startPending());
        assertFalse(resumePending.locallyActive());
        assertEquals(6_000, resumePending.elapsedMilliseconds());
        advanceMillis(1_000);
        assertEquals(6_000, owner.snapshot().elapsedMilliseconds());

        assertEquals(RunStateOwner.ApplyResult.CONFIRMED_START,
                owner.applyEventResponse(resume, SESSION,
                        projection(RUN_A, 4, RunData.Status.RUNNING, 6_000, null)));
        RunStateOwner.Snapshot resumed = owner.snapshot();
        assertTrue(resumed.locallyActive());
        assertFalse(resumed.paused());
        assertFalse(resumed.serverPaused());
        assertFalse(resumed.startPending());
        advanceMillis(1_500);
        assertEquals(7_500, owner.snapshot().elapsedMilliseconds());
    }

    @Test @DisplayName("RUN-OWNER stale revision for the same runId is rejected")
    void staleRevisionIsRejected() {
        assertEquals(RunStateOwner.ApplyResult.APPLIED,
                owner.applyFetchSnapshot(owner.context(SESSION), SESSION,
                        projection(RUN_A, 5, RunData.Status.RUNNING, 100, null)));
        assertEquals(RunStateOwner.ApplyResult.STALE_REVISION,
                owner.applyFetchSnapshot(owner.context(SESSION), SESSION,
                        projection(RUN_A, 4, RunData.Status.RUNNING, 50, null)));
        assertEquals(5, owner.snapshot().revision());
        assertEquals(100, owner.snapshot().elapsedMilliseconds());
    }

    @Test @DisplayName("RUN-OWNER revoked session or stale authorization generation cannot apply run results")
    void staleSessionIsRejected() {
        loadIssued(RUN_A, 1);
        RunStateOwner.Context oldContext = owner.context(SESSION);
        RunStateOwner.Operation oldStart = owner.beginStart(SESSION);
        assertNotNull(oldStart);
        owner.clearAll();
        assertEquals(RunStateOwner.ApplyResult.STALE_SESSION,
                owner.applyFetchSnapshot(oldContext, SESSION + 1,
                        projection(RUN_A, 2, RunData.Status.RUNNING, 100, null)));
        assertEquals(RunStateOwner.ApplyResult.STALE_SESSION,
                owner.applyEventResponse(oldStart, SESSION + 1,
                        projection(RUN_A, 2, RunData.Status.RUNNING, 100, null)));
        assertFalse(owner.snapshot().hasRun());
        assertFalse(owner.snapshot().locallyActive());

        assertEquals(RunStateOwner.ApplyResult.APPLIED,
                owner.applyFetchSnapshot(owner.context(SESSION + 1), SESSION + 1,
                        projection("run-new", 1, RunData.Status.ISSUED, 0, null)));
        assertEquals("run-new", owner.snapshot().runId());
    }

    @Test @DisplayName("RUN-OWNER event and reset IDs stay stable until confirmed")
    void stableEventAndResetIds() {
        loadIssued(RUN_A, 1);
        RunStateOwner.Operation firstStart = owner.beginStart(SESSION);
        assertNotNull(firstStart);
        String eventId = firstStart.eventId();
        assertEquals(1, owner.beginEventAttempt(firstStart));
        assertEquals(2, owner.beginEventAttempt(firstStart));
        assertTrue(owner.failEvent(firstStart, SESSION, false, true));
        assertFalse(owner.snapshot().startPending());
        RunStateOwner.Operation retriedStart = owner.beginStart(SESSION);
        assertNotNull(retriedStart);
        assertEquals(eventId, retriedStart.eventId(), "uncertain start retry keeps the same eventId");
        owner.resolveEvent(retriedStart);
        assertTrue(owner.failEvent(retriedStart, SESSION, false, true));

        RunStateOwner.ResetOperation firstReset = owner.beginReset(SESSION, "death");
        assertNotNull(firstReset);
        String requestId = firstReset.requestId();
        assertEquals(1, owner.beginResetAttempt(firstReset));
        assertEquals(2, owner.beginResetAttempt(firstReset));
        assertTrue(owner.failReset(firstReset, SESSION));
        RunStateOwner.ResetOperation retriedReset = owner.beginReset(SESSION, "death");
        assertNotNull(retriedReset);
        assertEquals(requestId, retriedReset.requestId(), "uncertain reset retry keeps the same requestId");
        assertEquals(RunStateOwner.ApplyResult.APPLIED,
                owner.applyResetResponse(retriedReset, SESSION, projection("run-fresh", 1, RunData.Status.ISSUED, 0, null)));
        RunStateOwner.ResetOperation anotherReset = owner.beginReset(SESSION, "cancel");
        assertNotNull(anotherReset);
        assertNotEquals(requestId, anotherReset.requestId(), "a confirmed reset releases its id");

        String oldEventId = ledger.eventId(IdempotentEventLedger.EventType.START, "run-isolated");
        ledger.resolveEvent(IdempotentEventLedger.EventType.START, "run-isolated", oldEventId);
        String newEventId = ledger.eventId(IdempotentEventLedger.EventType.START, "run-isolated");
        assertNotEquals(oldEventId, newEventId);
        ledger.resolveEvent(IdempotentEventLedger.EventType.START, "run-isolated", oldEventId);
        assertTrue(ledger.hasPendingEvent(IdempotentEventLedger.EventType.START, "run-isolated"));
        ledger.resolveEvent(IdempotentEventLedger.EventType.START, "run-isolated", newEventId);
        assertFalse(ledger.hasPendingEvent(IdempotentEventLedger.EventType.START, "run-isolated"));
    }

    @Test @DisplayName("RUN-OWNER stale finish completion does not clear a newly assigned run")
    void staleFinishCompletionDoesNotClearNewRun() {
        loadIssued(RUN_A, 1);
        confirmRunning(RUN_A, 2, 100);
        RunStateOwner.Operation finish = owner.beginEvent(SESSION, IdempotentEventLedger.EventType.FINISH);
        assertNotNull(finish);
        assertEquals(RunStateOwner.ApplyResult.APPLIED,
                owner.applyRealtimeSnapshot(owner.context(SESSION), SESSION,
                        projection("run-b", 1, RunData.Status.ISSUED, 0, null)));
        RunStateOwner.EventSettlement settlement = owner.applyEventResponseAndSettle(finish, SESSION,
                projection(RUN_A, 3, RunData.Status.FINISHED, 200, null));
        assertEquals(RunStateOwner.ApplyResult.STALE_TASK, settlement.result());
        assertFalse(settlement.accepted());
        assertFalse(settlement.finishCompleted());
        assertFalse(settlement.cleared());
        RunStateOwner.Snapshot snapshot = owner.snapshot();
        assertEquals("run-b", snapshot.runId());
        assertEquals("issued", snapshot.status());
        assertEquals(1, snapshot.revision());
    }

    @Test @DisplayName("RUN-OWNER resolves legacy grass for tracking but preserves backend targetId in finish data")
    void legacyGrassTrackingKeepsBackendTargetId() {
        RunData issued = new RunData(RUN_A, "127.0.0.1:25575", "minecraft:grass", "Блок травы",
                "Test Survival", "1.8.8", RunData.Status.ISSUED, 0, 1, null);
        assertEquals(RunStateOwner.ApplyResult.APPLIED,
                owner.applyFetchSnapshot(owner.context(SESSION), SESSION, issued));
        owner.armTargetTracking(0);
        assertFalse(owner.observeTarget(0).finishRequested());
        assertTrue(owner.observeTarget(1).finishRequested(), "resolved minecraft:grass_block baseline counts");
        RunStateOwner.Operation start = owner.beginStart(SESSION);
        assertNotNull(start);
        RunData running = new RunData(RUN_A, "127.0.0.1:25575", "minecraft:grass", "Блок травы",
                "Test Survival", "1.8.8", RunData.Status.RUNNING, 100, 2, null);
        assertEquals(RunStateOwner.ApplyResult.CONFIRMED_START, owner.applyEventResponse(start, SESSION, running));
        RunStateOwner.Operation finish = owner.beginEvent(SESSION, IdempotentEventLedger.EventType.FINISH);
        assertNotNull(finish);
        assertEquals("minecraft:grass", finish.targetId());
        assertEquals("minecraft:grass", owner.snapshot().targetId());
        assertEquals("1.8.8", owner.snapshot().version());
    }

    @Test @DisplayName("RUN-OWNER resolves client target id inside the assignment lock")
    void targetResolverIsAtomicWithAssignment() throws Exception {
        CountDownLatch resolverEntered = new CountDownLatch(1);
        CountDownLatch releaseResolver = new CountDownLatch(1);
        AtomicReference<String> resolvedInput = new AtomicReference<>();
        RunStateOwner atomic = new RunStateOwner(new SpeedrunRun(), new RunTimer(nanos::get),
                new TargetItemTracker(), ledger, (targetId, version) -> {
                    resolvedInput.set(targetId + "@" + version);
                    resolverEntered.countDown();
                    try {
                        assertTrue(releaseResolver.await(5, TimeUnit.SECONDS));
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                    return targetId;
                });
        assertEquals(RunStateOwner.ApplyResult.APPLIED,
                atomic.applyFetchSnapshot(atomic.context(SESSION), SESSION,
                        new RunData(RUN_A, "127.0.0.1:25575", "minecraft:grass", "Grass", "Test Survival", "1.12.2",
                                RunData.Status.ISSUED, 0, 1, null)));
        RunStateOwner.Context oldContext = atomic.context(SESSION);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<TargetItemTracker.Observation> observing = executor.submit(() -> atomic.observeTarget(1));
            assertTrue(resolverEntered.await(5, TimeUnit.SECONDS));
            assertEquals("minecraft:grass@1.12.2", resolvedInput.get());
            Future<RunStateOwner.ApplyResult> replacing = executor.submit(() -> atomic.applyRealtimeSnapshot(oldContext, SESSION,
                    new RunData("run-b", "127.0.0.1:25575", "minecraft:diamond", "Diamond", "Test Survival", "1.12.2",
                            RunData.Status.ISSUED, 0, 2, null)));
            Thread.sleep(100);
            assertFalse(replacing.isDone(), "assignment update must wait for the synchronized target resolution");
            releaseResolver.countDown();
            observing.get(5, TimeUnit.SECONDS);
            assertEquals(RunStateOwner.ApplyResult.APPLIED, replacing.get(5, TimeUnit.SECONDS));
            assertEquals("run-b", atomic.snapshot().runId());
        } finally {
            releaseResolver.countDown();
            executor.shutdownNow();
        }
    }

    @Test @DisplayName("RUN-OWNER rejects stale snapshot counts before arming or latching finish")
    void staleSnapshotCountIsRejected() {
        loadIssued(RUN_A, 1);
        RunStateOwner.Snapshot issued = owner.snapshot();
        assertTrue(owner.armTargetTracking(issued.runId(), issued.targetId(), issued.version(), 0));
        assertEquals(RunStateOwner.ApplyResult.APPLIED,
                owner.applyFetchSnapshot(owner.context(SESSION), SESSION,
                        new RunData("run-b", "127.0.0.1:25575", "minecraft:grass", "Grass", "Test Survival", "1.12.2",
                                RunData.Status.ISSUED, 0, 2, null)));
        assertFalse(owner.armTargetTracking(issued.runId(), issued.targetId(), issued.version(), 0));
        assertNull(owner.beginTrackedStart(SESSION, issued, 0), "stale snapshot must not start the new run");
        assertFalse(owner.snapshot().startPending());
        assertFalse(owner.observeTarget(issued.runId(), issued.targetId(), issued.version(), 1).finishRequested());
        assertFalse(owner.observeTarget(1).finishRequested(), "stale snapshot arm must not arm the new run");
        RunStateOwner.Snapshot fresh = owner.snapshot();
        RunStateOwner.Operation start = owner.beginTrackedStart(SESSION, fresh, 0);
        assertNotNull(start);
        assertEquals(fresh.runId(), start.runId());
        assertTrue(owner.observeTarget(fresh.runId(), fresh.targetId(), fresh.version(), 1).finishRequested());
        assertFalse(owner.observeTarget(fresh.runId(), fresh.targetId(), "other-version", 2).finishRequested());
    }

    @Test @DisplayName("RUN-OWNER custom raw target resolver preserves legacy grass in finish data")
    void customResolverKeepsRawFinishTarget() {
        RunStateOwner forge = new RunStateOwner(new SpeedrunRun(), new RunTimer(nanos::get),
                new TargetItemTracker(), ledger, (targetId, version) -> targetId);
        RunData issued = new RunData(RUN_A, "127.0.0.1:25575", "minecraft:grass", "Grass Block",
                "Test Survival", "1.12.2", RunData.Status.ISSUED, 0, 1, null);
        assertEquals(RunStateOwner.ApplyResult.APPLIED,
                forge.applyFetchSnapshot(forge.context(SESSION), SESSION, issued));
        assertTrue(forge.armTargetTracking(0));
        assertTrue(forge.observeTarget(1).finishRequested());
        RunStateOwner.Operation start = forge.beginStart(SESSION);
        assertNotNull(start);
        assertEquals(RunStateOwner.ApplyResult.CONFIRMED_START, forge.applyEventResponse(start, SESSION,
                new RunData(RUN_A, "127.0.0.1:25575", "minecraft:grass", "Grass Block",
                        "Test Survival", "1.12.2", RunData.Status.RUNNING, 100, 2, null)));
        RunStateOwner.Operation finish = forge.beginEvent(SESSION, IdempotentEventLedger.EventType.FINISH);
        assertNotNull(finish);
        assertEquals("minecraft:grass", finish.targetId());
    }

    @Test @DisplayName("RUN-OWNER parses nullable pausedAt and idempotent event metadata")
    void parsesProjectionContract() {
        JsonObject json = JsonCompat.parse("{\"runId\":\"r1\",\"address\":\"127.0.0.1:25575\",\"targetId\":\"minecraft:diamond\",\"status\":\"running\",\"elapsedMilliseconds\":42,\"revision\":3,\"pausedAt\":\"" + PAUSED_AT + "\",\"eventStatus\":\"running\",\"replayed\":true}").getAsJsonObject();
        RunData.EventProjection event = RunData.parseEvent(json);
        assertEquals(RunData.Status.RUNNING, event.run().status());
        assertEquals(PAUSED_AT, event.run().pausedAt());
        assertTrue(event.run().paused());
        assertEquals("running", event.eventStatus());
        assertTrue(event.replayed());
        json.add("pausedAt", com.google.gson.JsonNull.INSTANCE);
        assertFalse(RunData.parse(json).paused());
        json.addProperty("pausedAt", 123);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> RunData.parse(json));
    }
}
