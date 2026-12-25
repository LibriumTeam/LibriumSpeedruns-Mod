package com.libriumteam.speedruns_mod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class SpeedrunRunTest {
    private static final String RUN = "run-1";
    private static SpeedrunRun.Assignment assignment(String id, SpeedrunRun.Status status, long elapsed, long revision) {
        return new SpeedrunRun.Assignment(id, "play.example.test:25565", "minecraft:diamond", "Алмаз", status, elapsed, revision);
    }
    private static SpeedrunRun running() {
        SpeedrunRun run = new SpeedrunRun(assignment(RUN, SpeedrunRun.Status.ISSUED, 0, 1));
        run.beginStart();
        assertTrue(run.confirmStart(0));
        return run;
    }

    @Test @Tag("RUN-01") @DisplayName("RUN-01 no active assignment")
    void noAssignment() {
        SpeedrunRun run = new SpeedrunRun();
        assertEquals(SpeedrunRun.Status.NONE, run.status());
        var transition = run.send(SpeedrunRun.Event.START);
        assertFalse(transition.accepted());
        assertEquals("NO_ACTIVE_RUN", transition.error());
    }

    @Test @Tag("RUN-02") @DisplayName("RUN-02 valid assignment is accepted")
    void validAssignment() {
        var issued = assignment(RUN, SpeedrunRun.Status.ISSUED, 0, 3);
        var run = new SpeedrunRun(issued);
        assertEquals(issued, run.assignment());
        assertFalse(run.paused());
        assertFalse(run.startPending());
    }

    @Test @Tag("RUN-03") @DisplayName("RUN-03 incomplete or invalid assignment is rejected")
    void incompleteAssignment() {
        assertThrows(IllegalArgumentException.class, () -> new SpeedrunRun.Assignment("", "host", "item", "", SpeedrunRun.Status.ISSUED, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> new SpeedrunRun.Assignment("run", " ", "item", "", SpeedrunRun.Status.ISSUED, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> new SpeedrunRun.Assignment("run", "host", "", "", SpeedrunRun.Status.ISSUED, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> new SpeedrunRun.Assignment("run", "host", "item", "", SpeedrunRun.Status.ISSUED, -1, 1));
        assertThrows(IllegalArgumentException.class, () -> new SpeedrunRun.Assignment("run", "host", "item", "", SpeedrunRun.Status.ISSUED, 0, -1));
        assertThrows(NullPointerException.class, () -> new SpeedrunRun.Assignment("run", "host", "item", "", null, 0, 1));
    }

    @Test @Tag("RUN-04") @DisplayName("RUN-04 connection preparation starts a pending confirmation")
    void preparesConnection() {
        var run = new SpeedrunRun(assignment(RUN, SpeedrunRun.Status.ISSUED, 0, 1));
        assertTrue(run.beginStart());
        assertTrue(run.startPending());
        assertEquals(SpeedrunRun.Status.ISSUED, run.status());
        assertFalse(run.beginStart(), "duplicate connection preparation is ignored");
    }

    @Test @Tag("RUN-05") @DisplayName("RUN-05 game server address is checked exactly")
    void validatesServerAddress() {
        assertTrue(SpeedrunRun.isExpectedServer("play.example.test", 25565, "PLAY.EXAMPLE.TEST", 25565));
        assertTrue(SpeedrunRun.isExpectedServer("127.0.0.1", 25575, "127.0.0.1", 25575));
        assertFalse(SpeedrunRun.isExpectedServer("127.0.0.1", 25575, "127.0.0.1", 25576));
        assertFalse(SpeedrunRun.isExpectedServer(null, 25565, "host", 25565));
    }

    @Test @Tag("RUN-06") @DisplayName("RUN-06 connection to another server is rejected without start event")
    void rejectsOtherServer() {
        var run = new SpeedrunRun(assignment(RUN, SpeedrunRun.Status.ISSUED, 0, 1));
        run.beginStart();
        boolean joinedExpected = SpeedrunRun.isExpectedServer("play.example.test", 25565, "eu.example.test", 25565);
        assertFalse(joinedExpected);
        run.rejectStart();
        assertEquals(SpeedrunRun.Status.ISSUED, run.status());
        assertFalse(run.startPending());
        assertEquals(0, run.assignment().elapsedMillis());
    }

    @Test @Tag("RUN-07") @DisplayName("RUN-07 start remains unconfirmed until backend acknowledgement")
    void waitsForStartConfirmation() {
        var run = new SpeedrunRun(assignment(RUN, SpeedrunRun.Status.ISSUED, 0, 1));
        run.beginStart();
        assertEquals(SpeedrunRun.Status.ISSUED, run.status());
        var conflict = run.send(SpeedrunRun.Event.HEARTBEAT);
        assertFalse(conflict.accepted());
        assertEquals("START_PENDING", conflict.error());
        assertEquals(SpeedrunRun.Status.ISSUED, run.status());
    }

    @Test @Tag("RUN-08") @DisplayName("RUN-08 successful backend start confirms running state")
    void successfulStart() {
        var run = new SpeedrunRun(assignment(RUN, SpeedrunRun.Status.ISSUED, 0, 1));
        run.beginStart();
        assertTrue(run.confirmStart(125));
        assertEquals(SpeedrunRun.Status.RUNNING, run.status());
        assertEquals(125, run.assignment().elapsedMillis());
        assertFalse(run.startPending());
    }

    @Test @Tag("RUN-09") @DisplayName("RUN-09 backend start rejection leaves a retryable issued run")
    void rejectedStart() {
        var run = new SpeedrunRun(assignment(RUN, SpeedrunRun.Status.ISSUED, 0, 1));
        run.beginStart();
        run.rejectStart();
        assertEquals(SpeedrunRun.Status.ISSUED, run.status());
        assertFalse(run.confirmStart(10), "late confirmation after rejection is ignored");
        assertTrue(run.beginStart(), "the player can retry a definitively rejected start");
    }

    @Test @Tag("RUN-10") @DisplayName("RUN-10 exit pauses an active run")
    void pausesOnExit() {
        var run = running();
        var transition = run.send(SpeedrunRun.Event.DISCONNECT);
        assertTrue(transition.accepted());
        assertEquals(SpeedrunRun.Status.RUNNING, run.status(), "mod runs stay active on backend");
        assertTrue(run.paused());
        assertEquals("RUN_PAUSED", run.send(SpeedrunRun.Event.HEARTBEAT).error());
    }

    @Test @Tag("RUN-11") @DisplayName("RUN-11 returning to server resumes paused run")
    void resumes() {
        var run = running();
        run.send(SpeedrunRun.Event.DISCONNECT);
        var resumed = run.send(SpeedrunRun.Event.START);
        assertTrue(resumed.accepted());
        assertEquals(SpeedrunRun.Status.RUNNING, run.status());
        assertFalse(run.paused());
        assertTrue(run.send(SpeedrunRun.Event.HEARTBEAT).accepted());
    }

    @Test @Tag("RUN-12") @DisplayName("RUN-12 death resets attempt to a fresh issued run at zero")
    void deathReset() {
        var run = running();
        var fresh = run.reset(SpeedrunRun.ResetReason.DEATH, "run-2");
        assertTrue(fresh.isPresent());
        assertEquals("run-2", run.assignment().runId());
        assertEquals(SpeedrunRun.Status.ISSUED, run.status());
        assertEquals(0, run.assignment().elapsedMillis());
        assertFalse(run.paused());
        assertFalse(run.startPending());
    }

    @Test @Tag("RUN-13") @DisplayName("RUN-13 manual cancellation resets attempt to a fresh issued run")
    void manualCancel() {
        var run = new SpeedrunRun(assignment(RUN, SpeedrunRun.Status.ISSUED, 0, 1));
        var fresh = run.reset(SpeedrunRun.ResetReason.CANCEL, "run-cancelled");
        assertTrue(fresh.isPresent());
        assertEquals(SpeedrunRun.Status.ISSUED, run.status());
        assertEquals("run-cancelled", run.assignment().runId());
        assertEquals(0, run.assignment().elapsedMillis());
    }

    @Test @Tag("RUN-14") @DisplayName("RUN-14 fresh attempt can be started after reset")
    void restart() {
        var run = running();
        run.reset(SpeedrunRun.ResetReason.CANCEL, "run-2");
        assertTrue(run.beginStart());
        assertTrue(run.confirmStart(0));
        assertEquals(SpeedrunRun.Status.RUNNING, run.status());
        assertEquals("run-2", run.assignment().runId());
        assertTrue(run.reset(SpeedrunRun.ResetReason.DEATH, "run-3").isPresent());
        assertTrue(run.beginStart());
        assertTrue(run.confirmStart(0));
        assertEquals("run-3", run.assignment().runId());
    }

    @Test @Tag("RUN-15") @DisplayName("RUN-15 successful finish freezes final elapsed time")
    void successfulFinish() {
        var run = running();
        var transition = run.send(SpeedrunRun.Event.FINISH);
        assertTrue(transition.accepted());
        assertEquals(SpeedrunRun.Status.FINISHED, run.status());
        run.confirmFinished(12_345);
        assertEquals(12_345, run.assignment().elapsedMillis());
    }

    @Test @Tag("RUN-16") @DisplayName("RUN-16 repeated finish is rejected")
    void duplicateFinish() {
        var run = running();
        assertTrue(run.send(SpeedrunRun.Event.FINISH).accepted());
        run.confirmFinished(9_000);
        for (int i = 0; i < 5; i++) {
            var duplicate = run.send(SpeedrunRun.Event.FINISH);
            assertFalse(duplicate.accepted());
            assertEquals("INVALID_RUN_TRANSITION", duplicate.error());
        }
        assertEquals(9_000, run.assignment().elapsedMillis());
        assertTrue(run.reset(SpeedrunRun.ResetReason.CANCEL, "finished-reset").isEmpty(), "finished run cannot be reset");
    }

    @Test @Tag("RUN-17") @DisplayName("RUN-17 backend assignment changes win only when revision is newer")
    void assignmentChanged() {
        var run = new SpeedrunRun(assignment(RUN, SpeedrunRun.Status.RUNNING, 50, 5));
        var stale = assignment(RUN, SpeedrunRun.Status.ISSUED, 0, 4);
        assertFalse(run.applySnapshot(stale));
        assertEquals(SpeedrunRun.Status.RUNNING, run.status());
        var interrupted = assignment(RUN, SpeedrunRun.Status.INTERRUPTED, 50, 6);
        assertTrue(run.applySnapshot(interrupted));
        assertEquals(SpeedrunRun.Status.INTERRUPTED, run.status());
        var next = assignment("run-2", SpeedrunRun.Status.ISSUED, 0, 7);
        assertTrue(run.applySnapshot(next));
        assertEquals("run-2", run.assignment().runId());
    }

    @Test @Tag("RUN-18") @DisplayName("RUN-18 uncertain network outcome does not invent a transition and recovers from snapshot")
    void recoversAfterNetworkError() {
        var run = running();
        run.markDeliveryUncertain();
        assertTrue(run.deliveryUncertain());
        assertEquals(SpeedrunRun.Status.RUNNING, run.status(), "local state stays at last confirmed state");
        var recovered = assignment(RUN, SpeedrunRun.Status.FINISHED, 8_000, 9);
        assertTrue(run.recover(recovered));
        assertFalse(run.deliveryUncertain());
        assertEquals(SpeedrunRun.Status.FINISHED, run.status());
        assertEquals(8_000, run.assignment().elapsedMillis());
        assertEquals("INVALID_RUN_TRANSITION", run.send(SpeedrunRun.Event.FINISH).error());
    }
}
