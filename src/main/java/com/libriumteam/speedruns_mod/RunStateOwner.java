package com.libriumteam.speedruns_mod;

import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.LongSupplier;

/**
 * Production owner of one run's authoritative state and network-operation guards.
 * REST/WebSocket results are accepted only while their session generation, task generation,
 * runId and revision still match the current state. All UI/game reads use {@link #snapshot()}.
 */
public final class RunStateOwner {
    public enum ApplyResult {
        APPLIED, CONFIRMED_START, UNCHANGED, CLEARED,
        STALE_SESSION, STALE_TASK, STALE_RUN, STALE_REVISION, IGNORED
    }

    public record Context(long sessionGeneration, long taskGeneration, String runId) {}
    public record Operation(Context context, IdempotentEventLedger.EventType type, String runId, String eventId, String targetId) {}
    public record ResetOperation(Context context, String runId, String reason, String requestId) {}
    public record EventSettlement(ApplyResult result, Snapshot applied, Snapshot current,
                                  boolean finishCompleted, boolean cleared, String runId) {
        public boolean accepted() {
            return result == ApplyResult.APPLIED || result == ApplyResult.CONFIRMED_START || result == ApplyResult.UNCHANGED;
        }
    }
    public record Snapshot(String runId, String address, String targetId, String targetName,
                           String projectName, String version, String status,
                           long elapsedMilliseconds, long revision, String pausedAt,
                           boolean serverRunning, boolean serverPaused, boolean locallyActive,
                           boolean paused, boolean startPending, boolean deliveryUncertain,
                           boolean resetPending, boolean finishPending) {
        public boolean hasRun() { return !runId.isEmpty(); }
    }

    private final SpeedrunRun run;
    private final RunTimer timer;
    private final TargetItemTracker tracker;
    private final IdempotentEventLedger ledger;
    private final BiFunction<String, String, String> targetIdResolver;
    private long taskGeneration;
    private boolean resetPending;
    private boolean finishPending;
    private String resetRunId = "";

    public RunStateOwner() {
        this(new SpeedrunRun(), new RunTimer(), new TargetItemTracker(), new IdempotentEventLedger());
    }

    public RunStateOwner(SpeedrunRun run, RunTimer timer, TargetItemTracker tracker, IdempotentEventLedger ledger) {
        this(run, timer, tracker, ledger, TargetIdentity::clientItemId);
    }

    public RunStateOwner(SpeedrunRun run, RunTimer timer, TargetItemTracker tracker, IdempotentEventLedger ledger,
                         BiFunction<String, String, String> targetIdResolver) {
        this.run = Objects.requireNonNull(run, "run");
        this.timer = Objects.requireNonNull(timer, "timer");
        this.tracker = Objects.requireNonNull(tracker, "tracker");
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.targetIdResolver = Objects.requireNonNull(targetIdResolver, "targetIdResolver");
    }

    public RunStateOwner(LongSupplier nanoTime) {
        this(new SpeedrunRun(), new RunTimer(nanoTime), new TargetItemTracker(), new IdempotentEventLedger());
    }

    public RunStateOwner(LongSupplier nanoTime, BiFunction<String, String, String> targetIdResolver) {
        this(new SpeedrunRun(), new RunTimer(nanoTime), new TargetItemTracker(), new IdempotentEventLedger(), targetIdResolver);
    }

    public RunStateOwner(BiFunction<String, String, String> targetIdResolver) {
        this(new SpeedrunRun(), new RunTimer(), new TargetItemTracker(), new IdempotentEventLedger(), targetIdResolver);
    }

    public synchronized Snapshot snapshot() {
        SpeedrunRun.Assignment a = run.assignment();
        boolean serverRunning = a.status() == SpeedrunRun.Status.RUNNING;
        boolean serverPaused = serverRunning && a.pausedAt() != null;
        return new Snapshot(a.runId(), a.address(), a.targetId(), a.targetName(), a.projectName(), a.version(),
                wire(a.status()), timer.elapsedMillis(), a.revision(), a.pausedAt(),
                serverRunning, serverPaused, run.locallyActive() && serverRunning && !serverPaused,
                run.paused() || serverPaused, run.startPending(), run.deliveryUncertain(), resetPending, finishPending);
    }

    public synchronized long elapsedMillis() { return timer.elapsedMillis(); }
    public synchronized long taskGeneration() { return taskGeneration; }
    public synchronized boolean isCurrent(Context context) {
        return context != null && context.taskGeneration() == taskGeneration && context.runId().equals(run.assignment().runId());
    }

    public synchronized boolean isCurrentReset(ResetOperation operation) {
        return operation != null && resetPending && operation.context().taskGeneration() == taskGeneration
                && operation.runId().equals(run.assignment().runId()) && operation.runId().equals(resetRunId);
    }

    public synchronized Context context(long sessionGeneration) {
        return new Context(sessionGeneration, taskGeneration, run.assignment().runId());
    }

    public synchronized Operation beginStart(long sessionGeneration) {
        if (resetPending || finishPending || run.status() == SpeedrunRun.Status.NONE) return null;
        String runId = run.assignment().runId();
        SpeedrunRun.Status previousStatus = run.status();
        if (!run.beginStart()) return null;
        taskGeneration++;
        if (previousStatus == SpeedrunRun.Status.ISSUED) timer.beginPending();
        return new Operation(new Context(sessionGeneration, taskGeneration, runId),
                IdempotentEventLedger.EventType.START, runId, ledger.eventId(IdempotentEventLedger.EventType.START, runId), "");
    }

    public synchronized Operation beginTrackedStart(long sessionGeneration, Snapshot expected, int initialInventoryCount) {
        if (expected == null || initialInventoryCount < 0
                || !matchesAssignment(expected.runId(), expected.targetId(), expected.version())) return null;
        String clientTargetId = resolveClientTargetId(run.assignment());
        if (clientTargetId.isEmpty()) return null;
        Operation operation = beginStart(sessionGeneration);
        if (operation != null) tracker.arm(operation.runId(), clientTargetId, initialInventoryCount);
        return operation;
    }

    public synchronized Operation beginEvent(long sessionGeneration, IdempotentEventLedger.EventType type) {
        if (type == null) return null;
        if (type == IdempotentEventLedger.EventType.START) return beginStart(sessionGeneration);
        SpeedrunRun.Assignment a = run.assignment();
        if (a.status() == SpeedrunRun.Status.NONE || resetPending) return null;
        if (type == IdempotentEventLedger.EventType.FINISH) {
            if (a.status() != SpeedrunRun.Status.RUNNING) return null;
            if (finishPending) {
                return new Operation(new Context(sessionGeneration, taskGeneration, a.runId()), type, a.runId(),
                        ledger.eventId(type, a.runId()), a.targetId());
            }
            finishPending = true;
            timer.finish();
            taskGeneration++;
            return new Operation(new Context(sessionGeneration, taskGeneration, a.runId()), type, a.runId(),
                    ledger.eventId(type, a.runId()), a.targetId());
        }
        if (type == IdempotentEventLedger.EventType.HEARTBEAT) {
            if (finishPending || a.status() != SpeedrunRun.Status.RUNNING || run.startPending() || run.paused()) return null;
        } else if (type == IdempotentEventLedger.EventType.DISCONNECT) {
            if (finishPending || run.startPending()) return null;
            if (a.status() != SpeedrunRun.Status.ISSUED && a.status() != SpeedrunRun.Status.RUNNING) return null;
        }
        return new Operation(new Context(sessionGeneration, taskGeneration, a.runId()), type, a.runId(),
                ledger.eventId(type, a.runId()), a.targetId());
    }

    public synchronized int beginEventAttempt(Operation operation) {
        Objects.requireNonNull(operation, "operation");
        return ledger.beginEventAttempt(operation.type(), operation.runId());
    }

    public synchronized int eventAttempts(Operation operation) {
        Objects.requireNonNull(operation, "operation");
        return ledger.eventAttempts(operation.type(), operation.runId());
    }

    public synchronized void resolveEvent(Operation operation) {
        if (operation == null) return;
        ledger.resolveEvent(operation.type(), operation.runId(), operation.eventId());
    }

    public synchronized ApplyResult applyFetchSnapshot(Context context, long currentSessionGeneration, RunData data) {
        return applyProjection(context, currentSessionGeneration, data);
    }

    public synchronized ApplyResult applyRealtimeSnapshot(Context context, long currentSessionGeneration, RunData data) {
        return applyProjection(context, currentSessionGeneration, data);
    }

    public synchronized ApplyResult applyEmptySnapshot(Context context, long currentSessionGeneration) {
        if (!validContext(context, currentSessionGeneration)) return rejection(context, currentSessionGeneration);
        if (resetPending || finishPending) return ApplyResult.IGNORED;
        if (run.status() == SpeedrunRun.Status.NONE) return ApplyResult.UNCHANGED;
        clearRunState(false);
        taskGeneration++;
        return ApplyResult.CLEARED;
    }

    public synchronized ResetOperation beginReset(long sessionGeneration, String reason) {
        if (reason == null || reason.isBlank()) return null;
        SpeedrunRun.Assignment a = run.assignment();
        if (resetPending || finishPending || run.startPending()) return null;
        if (a.status() == SpeedrunRun.Status.NONE || a.status() == SpeedrunRun.Status.FINISHED) return null;
        resetPending = true;
        resetRunId = a.runId();
        taskGeneration++;
        String requestId = ledger.resetRequestId(a.runId(), reason);
        return new ResetOperation(new Context(sessionGeneration, taskGeneration, a.runId()), a.runId(), reason, requestId);
    }

    public synchronized int beginResetAttempt(ResetOperation operation) {
        Objects.requireNonNull(operation, "operation");
        return ledger.beginResetAttempt(operation.runId(), operation.reason());
    }

    public synchronized ApplyResult applyResetResponse(ResetOperation operation, long currentSessionGeneration, RunData data) {
        if (operation == null || data == null) return ApplyResult.STALE_RUN;
        if (operation.context().sessionGeneration() != currentSessionGeneration) return ApplyResult.STALE_SESSION;
        if (!resetPending || operation.context().taskGeneration() != taskGeneration) return ApplyResult.STALE_TASK;
        if (!operation.runId().equals(run.assignment().runId()) || !operation.runId().equals(operation.context().runId()) || !operation.runId().equals(resetRunId)) return ApplyResult.STALE_RUN;
        if (data.runId().equals(operation.runId())) return ApplyResult.STALE_RUN;
        if (!run.applySnapshot(data.toAssignment())) return ApplyResult.STALE_REVISION;
        timer.reset();
        tracker.reset();
        resetPending = false;
        resetRunId = "";
        finishPending = false;
        ledger.resolveReset(operation.reason());
        ledger.clear();
        taskGeneration++;
        return ApplyResult.APPLIED;
    }

    public synchronized boolean failReset(ResetOperation operation, long currentSessionGeneration) {
        if (operation == null) return false;
        if (operation.context().sessionGeneration() != currentSessionGeneration) return false;
        if (!resetPending || operation.context().taskGeneration() != taskGeneration) return false;
        if (!operation.runId().equals(run.assignment().runId()) || !operation.runId().equals(resetRunId)) return false;
        resetPending = false;
        resetRunId = "";
        taskGeneration++;
        return true;
    }

    public synchronized EventSettlement applyEventResponseAndSettle(Operation operation, long currentSessionGeneration, RunData data) {
        ApplyResult result = applyEventResponse(operation, currentSessionGeneration, data);
        Snapshot applied = snapshot();
        if (!(result == ApplyResult.APPLIED || result == ApplyResult.CONFIRMED_START || result == ApplyResult.UNCHANGED)) {
            return new EventSettlement(result, applied, applied, false, false, "");
        }
        String acceptedRunId = operation.runId();
        boolean cleared = false;
        boolean finishCompleted = false;
        if (operation.type() == IdempotentEventLedger.EventType.FINISH) {
            if (applied.status().equals("finished")) {
                if (acceptedRunId.equals(applied.runId())) { clearAll(); cleared = true; finishCompleted = true; }
            } else if (!applied.status().equals("running") && acceptedRunId.equals(applied.runId())) {
                clearAll();
                cleared = true;
            }
        } else if ((operation.type() == IdempotentEventLedger.EventType.DISCONNECT
                || operation.type() == IdempotentEventLedger.EventType.HEARTBEAT)
                && !applied.status().equals("running") && acceptedRunId.equals(applied.runId())) {
            clearAll();
            cleared = true;
        }
        Snapshot current = snapshot();
        return new EventSettlement(result, applied, current, finishCompleted, cleared, acceptedRunId);
    }

    public synchronized ApplyResult applyEventResponse(Operation operation, long currentSessionGeneration, RunData data) {
        if (operation == null || data == null) return ApplyResult.STALE_RUN;
        if (operation.context().sessionGeneration() != currentSessionGeneration) return ApplyResult.STALE_SESSION;
        if (operation.context().taskGeneration() != taskGeneration) return ApplyResult.STALE_TASK;
        String currentRunId = run.assignment().runId();
        if (!operation.runId().equals(currentRunId) || !operation.context().runId().equals(currentRunId)) return ApplyResult.STALE_RUN;
        if (!data.runId().equals(operation.runId())) return ApplyResult.STALE_RUN;

        if (operation.type() == IdempotentEventLedger.EventType.START) {
            if (!run.startPending()) return ApplyResult.STALE_TASK;
            if (data.status() == RunData.Status.RUNNING && data.pausedAt() == null) {
                if (!run.confirmStart(data.toAssignment())) {
                    run.rejectStart();
                    taskGeneration++;
                    return ApplyResult.STALE_REVISION;
                }
                timer.confirmStart(data.elapsedMilliseconds());
                taskGeneration++;
                return ApplyResult.CONFIRMED_START;
            }
            ApplyResult result = applyAuthoritative(data.toAssignment());
            if (result == ApplyResult.STALE_REVISION) {
                run.rejectStart();
                taskGeneration++;
            }
            return result;
        }
        if (operation.type() == IdempotentEventLedger.EventType.FINISH) {
            if (!finishPending) return ApplyResult.STALE_TASK;
            SpeedrunRun.Assignment previous = run.assignment();
            if (!run.applySnapshot(data.toAssignment())) {
                finishPending = false;
                taskGeneration++;
                return ApplyResult.STALE_REVISION;
            }
            finishPending = false;
            reconcileTimer(previous, run.assignment());
            taskGeneration++;
            return ApplyResult.APPLIED;
        }
        if (finishPending || resetPending) return ApplyResult.IGNORED;
        return applyAuthoritative(data.toAssignment());
    }

    public synchronized boolean failEvent(Operation operation, long currentSessionGeneration, boolean keepFinishPending, boolean uncertain) {
        if (operation == null) return false;
        if (operation.context().sessionGeneration() != currentSessionGeneration) return false;
        if (operation.context().taskGeneration() != taskGeneration) return false;
        if (!operation.runId().equals(run.assignment().runId())) return false;
        if (operation.type() == IdempotentEventLedger.EventType.START) {
            if (!run.startPending()) return false;
            run.rejectStart();
            taskGeneration++;
            return true;
        }
        if (operation.type() == IdempotentEventLedger.EventType.FINISH) {
            if (!finishPending) return false;
            if (!keepFinishPending) {
                finishPending = false;
                run.markLocallyInactive();
                taskGeneration++;
            }
            return true;
        }
        if (uncertain) run.markDeliveryUncertain();
        return true;
    }

    /**
     * Arms tracking from the current assignment while holding the state lock. The platform mapping
     * runs inside the same synchronized section, so a concurrent REST/WS assignment change can
     * never pair an old client item id with a new run id.
     */
    public synchronized boolean armTargetTracking(int initialInventoryCount) {
        return armCurrentTarget(initialInventoryCount);
    }

    /**
     * Arms only if the assignment still matches the snapshot the inventory count was taken from.
     * A stale UI snapshot is ignored instead of arming a newer run with an old count/target.
     */
    public synchronized boolean armTargetTracking(String expectedRunId, String expectedTargetId,
                                                   String expectedVersion, int initialInventoryCount) {
        if (!matchesAssignment(expectedRunId, expectedTargetId, expectedVersion)) return false;
        return armCurrentTarget(initialInventoryCount);
    }

    private boolean armCurrentTarget(int initialInventoryCount) {
        SpeedrunRun.Assignment a = run.assignment();
        String clientTargetId = resolveClientTargetId(a);
        if (a.runId().isEmpty() || clientTargetId.isEmpty() || initialInventoryCount < 0) return false;
        tracker.arm(a.runId(), clientTargetId, initialInventoryCount);
        return true;
    }

    public synchronized TargetItemTracker.Observation observeTarget(int targetInventoryCount) {
        SpeedrunRun.Assignment a = run.assignment();
        return tracker.observe(resolveClientTargetId(a), targetInventoryCount);
    }

    /**
     * Inventory observations include a count produced from a UI snapshot. Reject observations
     * whose snapshot no longer belongs to the current assignment before latching a finish.
     */
    public synchronized TargetItemTracker.Observation observeTarget(String expectedRunId, String expectedTargetId,
                                                                     String expectedVersion, int targetInventoryCount) {
        if (!matchesAssignment(expectedRunId, expectedTargetId, expectedVersion)) {
            return TargetItemTracker.Observation.NONE;
        }
        SpeedrunRun.Assignment a = run.assignment();
        return tracker.observe(resolveClientTargetId(a), targetInventoryCount);
    }

    private boolean matchesAssignment(String expectedRunId, String expectedTargetId, String expectedVersion) {
        SpeedrunRun.Assignment a = run.assignment();
        return Objects.equals(expectedRunId, a.runId())
                && Objects.equals(expectedTargetId, a.targetId())
                && Objects.equals(expectedVersion, a.version());
    }

    private String resolveClientTargetId(SpeedrunRun.Assignment assignment) {
        String resolved = targetIdResolver.apply(assignment.targetId(), assignment.version());
        return resolved == null ? "" : resolved;
    }

    public synchronized void clearAll() {
        clearRunState(true);
        resetPending = false;
        finishPending = false;
        resetRunId = "";
        taskGeneration++;
    }

    private void clearRunState(boolean clearLedger) {
        run.clear();
        timer.reset();
        tracker.reset();
        if (clearLedger) ledger.clear();
    }

    private ApplyResult applyProjection(Context context, long currentSessionGeneration, RunData data) {
        if (context == null || data == null) return ApplyResult.STALE_RUN;
        if (context.sessionGeneration() != currentSessionGeneration) return ApplyResult.STALE_SESSION;
        if (!validContext(context, currentSessionGeneration)) return rejection(context, currentSessionGeneration);
        SpeedrunRun.Assignment previous = run.assignment();
        boolean sameRun = !previous.runId().isEmpty() && previous.runId().equals(data.runId());
        if (resetPending) return ApplyResult.IGNORED;
        if (finishPending) {
            if (sameRun || data.runId().isEmpty()) return ApplyResult.IGNORED;
            finishPending = false;
        }
        if (run.startPending() && sameRun) {
            if (data.status() == RunData.Status.RUNNING && data.pausedAt() == null && data.revision() > previous.revision()) {
                if (!run.confirmStart(data.toAssignment())) return ApplyResult.STALE_REVISION;
                timer.confirmStart(data.elapsedMilliseconds());
                taskGeneration++;
                return ApplyResult.CONFIRMED_START;
            }
            if (data.revision() <= previous.revision() || data.status() == RunData.Status.ISSUED) return ApplyResult.IGNORED;
        }
        return applyAuthoritative(data.toAssignment());
    }

    private ApplyResult applyAuthoritative(SpeedrunRun.Assignment incoming) {
        SpeedrunRun.Assignment previous = run.assignment();
        boolean prevActive = run.locallyActive();
        boolean prevPaused = run.paused();
        boolean prevPending = run.startPending();
        boolean prevUncertain = run.deliveryUncertain();
        if (!run.applySnapshot(incoming)) return ApplyResult.STALE_REVISION;
        SpeedrunRun.Assignment applied = run.assignment();
        boolean runChanged = !previous.runId().equals(applied.runId());
        if (runChanged && (!previous.runId().isEmpty() || !applied.runId().isEmpty())) ledger.clear();
        reconcileTimer(previous, applied);
        boolean material = !previous.runId().equals(applied.runId()) || previous.status() != applied.status()
                || previous.revision() != applied.revision() || !Objects.equals(previous.pausedAt(), applied.pausedAt());
        boolean localChanged = prevActive != run.locallyActive() || prevPaused != run.paused()
                || prevPending != run.startPending() || prevUncertain != run.deliveryUncertain();
        if (material || localChanged) taskGeneration++;
        return material || localChanged ? ApplyResult.APPLIED : ApplyResult.UNCHANGED;
    }

    private void reconcileTimer(SpeedrunRun.Assignment previous, SpeedrunRun.Assignment applied) {
        boolean runChanged = !previous.runId().equals(applied.runId());
        if (runChanged) tracker.reset();
        switch (applied.status()) {
            case NONE, ISSUED, INTERRUPTED -> timer.reset();
            case RUNNING -> {
                if (applied.pausedAt() != null || !run.locallyActive()) {
                    timer.restorePaused(applied.elapsedMillis());
                } else if (timer.isConfirmed() && !timer.isFinished()) {
                    timer.synchronize(applied.elapsedMillis());
                } else if (!timer.isFinished()) {
                    timer.confirmStart(applied.elapsedMillis());
                } else {
                    timer.restorePaused(applied.elapsedMillis());
                }
            }
            case FINISHED -> {
                timer.restoreFinished(applied.elapsedMillis());
                tracker.reset();
            }
        }
    }

    private boolean validContext(Context context, long currentSessionGeneration) {
        return context != null && context.sessionGeneration() == currentSessionGeneration
                && context.taskGeneration() == taskGeneration && context.runId().equals(run.assignment().runId());
    }

    private ApplyResult rejection(Context context, long currentSessionGeneration) {
        if (context == null) return ApplyResult.STALE_RUN;
        if (context.sessionGeneration() != currentSessionGeneration) return ApplyResult.STALE_SESSION;
        if (context.taskGeneration() != taskGeneration) return ApplyResult.STALE_TASK;
        if (!context.runId().equals(run.assignment().runId())) return ApplyResult.STALE_RUN;
        return ApplyResult.STALE_REVISION;
    }

    private static String wire(SpeedrunRun.Status status) {
        return switch (status) {
            case NONE -> "";
            case ISSUED -> "issued";
            case RUNNING -> "running";
            case FINISHED -> "finished";
            case INTERRUPTED -> "interrupted";
        };
    }
}
