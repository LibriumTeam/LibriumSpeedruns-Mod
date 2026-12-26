package com.libriumteam.speedruns_mod;

import java.util.List;
import java.util.Objects;

/**
 * Decides when an active run has gained its target. Counts are totals across all slots, and
 * the initial count is a high-water baseline: moving or dropping and picking up existing items
 * is not progress, while receiving another target item is one logical finish.
 */
public final class TargetItemTracker {
    public record InventorySlot(String itemId, int count) {
        public InventorySlot {
            Objects.requireNonNull(itemId, "itemId");
            if (count < 0) throw new IllegalArgumentException("count must not be negative");
        }
    }

    public record Observation(boolean finishRequested, int baselineCount, int observedCount) {
        public static final Observation NONE = new Observation(false, 0, 0);
    }

    private String runId = "";
    private String targetId = "";
    private int baseline;
    private boolean armed;
    private boolean finishLatched;

    public synchronized void arm(String runId, String targetId, int initialInventoryCount) {
        if (runId == null || runId.isBlank()) throw new IllegalArgumentException("runId is required");
        if (targetId == null || targetId.isBlank()) throw new IllegalArgumentException("targetId is required");
        if (initialInventoryCount < 0) throw new IllegalArgumentException("initialInventoryCount must not be negative");
        this.runId = runId;
        this.targetId = targetId;
        this.baseline = initialInventoryCount;
        this.armed = true;
        this.finishLatched = false;
    }

    public synchronized void reset() {
        runId = "";
        targetId = "";
        baseline = 0;
        armed = false;
        finishLatched = false;
    }

    /**
     * Observes a complete inventory snapshot. Negative counts are ignored. A second observation
     * cannot create another finish for the same armed run, even while a request is pending.
     */
    public synchronized Observation observe(String observedTargetId, int targetCount) {
        if (!armed || targetCount < 0 || !targetId.equals(observedTargetId)) {
            return new Observation(false, baseline, Math.max(0, targetCount));
        }
        if (targetCount <= baseline) {
            return new Observation(false, baseline, targetCount);
        }
        // Keep the high-water mark. Dropping a legitimately owned item must not lower the bar
        // so that picking it up again looks like a new acquisition.
        baseline = targetCount;
        if (finishLatched) return new Observation(false, baseline, targetCount);
        finishLatched = true;
        return new Observation(true, baseline, targetCount);
    }

    public synchronized boolean isArmed() { return armed; }
    public synchronized boolean isFinishLatched() { return finishLatched; }
    public synchronized String runId() { return runId; }
    public synchronized String targetId() { return targetId; }
    public synchronized int baselineCount() { return baseline; }

    /** Pure aggregation used by both the production adapter and inventory tests. */
    public static int count(List<InventorySlot> slots, String wantedItemId) {
        if (slots == null || !TargetIdentity.isUsableInventoryTarget(wantedItemId)) return 0;
        long total = 0;
        for (InventorySlot slot : slots) {
            if (slot == null || !TargetIdentity.isUsableInventoryTarget(slot.itemId())
                    || !wantedItemId.equals(slot.itemId())) continue;
            total += slot.count();
            if (total >= Integer.MAX_VALUE) return Integer.MAX_VALUE;
        }
        return (int) total;
    }
}
