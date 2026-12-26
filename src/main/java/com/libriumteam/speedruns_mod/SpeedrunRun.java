package com.libriumteam.speedruns_mod;

import java.util.Objects;
import java.util.Optional;

/**
 * Client-side reference model and production owner of a backend speedrun. Backend status values
 * and transitions mirror Librium-MonoRepo domain.ts; REST/WebSocket snapshots remain authoritative
 * and carry a monotonically increasing revision.
 */
public final class SpeedrunRun {
    public enum Status { NONE, ISSUED, RUNNING, FINISHED, INTERRUPTED }
    public enum Event { START, HEARTBEAT, DISCONNECT, FINISH }
    public enum ResetReason { DEATH, CANCEL }
    public record Assignment(String runId, String address, String targetId, String targetName,
                             String projectName, String version, Status status,
                             long elapsedMillis, long revision, String pausedAt) {
        public Assignment {
            Objects.requireNonNull(status, "status");
            if (status == Status.NONE) {
                if (runId == null || !runId.isEmpty() || address != null && !address.isEmpty()
                        || targetId != null && !targetId.isEmpty() || targetName != null && !targetName.isEmpty()
                        || elapsedMillis != 0 || revision != 0 || pausedAt != null)
                    throw new IllegalArgumentException("invalid empty assignment");
                runId = ""; address = ""; targetId = ""; targetName = "";
                projectName = projectName == null ? "" : projectName;
                version = version == null ? "" : version;
            } else {
                if (runId == null || runId.isBlank() || address == null || address.isBlank() || targetId == null || targetId.isBlank()) throw new IllegalArgumentException("incomplete assignment");
                targetName = targetName == null ? targetId : targetName;
                projectName = projectName == null ? "Сервер Minecraft" : projectName;
                version = version == null ? "" : version;
                if (elapsedMillis < 0 || revision < 0) throw new IllegalArgumentException("negative assignment value");
                if (pausedAt != null && pausedAt.isBlank()) pausedAt = null;
            }
        }
        public Assignment(String runId, String address, String targetId, String targetName, Status status, long elapsedMillis, long revision) {
            this(runId, address, targetId, targetName, "Сервер Minecraft", "", status, elapsedMillis, revision, null);
        }
        public static Assignment none() { return new Assignment("", "", "", "", "", "", Status.NONE, 0, 0, null); }
        public boolean serverPaused() { return status == Status.RUNNING && pausedAt != null; }
    }
    public record Transition(boolean accepted, Status previous, Status current, String error) {
        public static Transition rejected(Status status, String error) { return new Transition(false, status, status, error); }
    }

    private Assignment assignment = Assignment.none();
    private boolean paused;
    private boolean startPending;
    private boolean deliveryUncertain;
    /** True only after a successful local start/resume acknowledgement; server RUNNING alone is not enough. */
    private boolean locallyActive;

    public SpeedrunRun() {}
    public SpeedrunRun(Assignment initial) { applySnapshot(initial); }

    /** Mirrors nextModRunStatus from the backend domain model. */
    public static Status nextModStatus(Status status, Event event) {
        if (status == null || event == null) return null;
        if (status == Status.RUNNING && (event == Event.DISCONNECT || event == Event.START)) return Status.RUNNING;
        if (status == Status.ISSUED && event == Event.START) return Status.RUNNING;
        if ((status == Status.ISSUED || status == Status.RUNNING) && event == Event.DISCONNECT) return Status.INTERRUPTED;
        if (status == Status.RUNNING && event == Event.HEARTBEAT) return Status.RUNNING;
        if (status == Status.RUNNING && event == Event.FINISH) return Status.FINISHED;
        return null;
    }

    /** Exact host/port comparison used before emitting start; a proxy target is not accepted. */
    public static boolean isExpectedServer(String expectedHost, int expectedPort, String joinedHost, int joinedPort) {
        return expectedHost != null && joinedHost != null && expectedPort > 0 && expectedPort <= 65535 && expectedPort == joinedPort
                && expectedHost.equalsIgnoreCase(joinedHost);
    }

    public synchronized boolean applySnapshot(Assignment incoming) {
        Objects.requireNonNull(incoming, "incoming");
        boolean sameRun = !assignment.runId().isEmpty() && assignment.runId().equals(incoming.runId()) && incoming.status() != Status.NONE;
        if (assignment.status() != Status.NONE && incoming.status() != Status.NONE && assignment.runId().equals(incoming.runId()) && incoming.revision() < assignment.revision()) return false;
        boolean keepActive = sameRun && locallyActive && incoming.status() == Status.RUNNING && incoming.pausedAt() == null;
        assignment = incoming;
        paused = incoming.status() == Status.RUNNING && incoming.pausedAt() != null;
        locallyActive = keepActive;
        startPending = false;
        deliveryUncertain = false;
        return true;
    }

    public synchronized boolean beginStart() {
        if (assignment.status() != Status.ISSUED && assignment.status() != Status.RUNNING) return false;
        if (startPending) return false;
        startPending = true;
        return true;
    }

    /** Applies only the backend acknowledgement; before it the run remains unconfirmed. */
    public synchronized boolean confirmStart(long serverElapsedMillis) {
        if (!startPending || (assignment.status() != Status.ISSUED && assignment.status() != Status.RUNNING)) return false;
        assignment = new Assignment(assignment.runId(), assignment.address(), assignment.targetId(), assignment.targetName(),
                assignment.projectName(), assignment.version(), Status.RUNNING, Math.max(0, serverElapsedMillis), assignment.revision(), null);
        paused = false;
        startPending = false;
        deliveryUncertain = false;
        locallyActive = true;
        return true;
    }

    /** Confirms a start/resume from the full backend projection and marks the timer locally active. */
    public synchronized boolean confirmStart(Assignment confirmed) {
        Objects.requireNonNull(confirmed, "confirmed");
        if (!startPending || confirmed.status() != Status.RUNNING || confirmed.pausedAt() != null) return false;
        if (!confirmed.runId().equals(assignment.runId())) return false;
        if (confirmed.revision() < assignment.revision()) return false;
        assignment = confirmed;
        paused = false;
        startPending = false;
        deliveryUncertain = false;
        locallyActive = true;
        return true;
    }

    public synchronized void rejectStart() {
        startPending = false;
        deliveryUncertain = false;
    }

    public synchronized Transition send(Event event) {
        Objects.requireNonNull(event, "event");
        Status previous = assignment.status();
        if (previous == Status.NONE) return Transition.rejected(previous, "NO_ACTIVE_RUN");
        if (startPending) return Transition.rejected(previous, "START_PENDING");
        if (paused && (event == Event.HEARTBEAT || event == Event.FINISH)) return Transition.rejected(previous, "RUN_PAUSED");
        Status next = nextModStatus(previous, event);
        if (next == null) return Transition.rejected(previous, "INVALID_RUN_TRANSITION");
        if (previous == Status.RUNNING && event == Event.DISCONNECT) {
            paused = true;
            locallyActive = false;
            return new Transition(true, previous, Status.RUNNING, "");
        }
        if (previous == Status.RUNNING && event == Event.START) {
            paused = false;
            locallyActive = true;
            return new Transition(true, previous, Status.RUNNING, "");
        }
        assignment = new Assignment(assignment.runId(), assignment.address(), assignment.targetId(), assignment.targetName(),
                assignment.projectName(), assignment.version(), next, assignment.elapsedMillis(), assignment.revision(), null);
        paused = false;
        if (event == Event.DISCONNECT || event == Event.FINISH) locallyActive = false;
        else if (next == Status.RUNNING && event == Event.HEARTBEAT) { /* keep current local activity */ }
        else if (next == Status.RUNNING) locallyActive = true;
        return new Transition(true, previous, next, "");
    }

    public synchronized void markDeliveryUncertain() {
        if (assignment.status() == Status.RUNNING) deliveryUncertain = true;
    }

    public synchronized void markLocallyInactive() {
        locallyActive = false;
    }

    /** Recovery always replaces local guesses with a fresh server snapshot. */
    public synchronized boolean recover(Assignment snapshot) {
        return applySnapshot(snapshot);
    }

    public synchronized Optional<Assignment> reset(ResetReason reason, String newRunId) {
        Objects.requireNonNull(reason, "reason");
        if (assignment.status() == Status.NONE || assignment.status() == Status.FINISHED || newRunId == null || newRunId.isBlank() || newRunId.equals(assignment.runId())) return Optional.empty();
        assignment = new Assignment(newRunId, assignment.address(), assignment.targetId(), assignment.targetName(),
                assignment.projectName(), assignment.version(), Status.ISSUED, 0, assignment.revision() + 1, null);
        paused = false;
        startPending = false;
        deliveryUncertain = false;
        locallyActive = false;
        return Optional.of(assignment);
    }

    public synchronized void clear() {
        assignment = Assignment.none();
        paused = false;
        startPending = false;
        deliveryUncertain = false;
        locallyActive = false;
    }

    public synchronized void confirmFinished(long finalElapsedMillis) {
        if (assignment.status() != Status.FINISHED) return;
        assignment = new Assignment(assignment.runId(), assignment.address(), assignment.targetId(), assignment.targetName(),
                assignment.projectName(), assignment.version(), Status.FINISHED, Math.max(0, finalElapsedMillis), assignment.revision(), null);
        locallyActive = false;
    }

    public synchronized Assignment assignment() { return assignment; }
    public synchronized Status status() { return assignment.status(); }
    public synchronized boolean paused() { return paused; }
    public synchronized boolean startPending() { return startPending; }
    public synchronized boolean deliveryUncertain() { return deliveryUncertain; }
    public synchronized boolean locallyActive() { return locallyActive; }
}
