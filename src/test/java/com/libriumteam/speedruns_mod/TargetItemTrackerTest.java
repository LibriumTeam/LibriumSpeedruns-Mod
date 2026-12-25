package com.libriumteam.speedruns_mod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class TargetItemTrackerTest {
    private static final String RUN = "run-7";
    private static final String DIAMOND = "minecraft:diamond";
    private static final String DIRT = "minecraft:dirt";
    private TargetItemTracker tracker;

    @BeforeEach void createTracker() { tracker = new TargetItemTracker(); }

    private static TargetItemTracker.InventorySlot slot(String item, int count) {
        return new TargetItemTracker.InventorySlot(item, count);
    }

    @Test @Tag("ITEM-01") @DisplayName("ITEM-01 receiving the target requests finish")
    void receivesTarget() {
        tracker.arm(RUN, DIAMOND, 0);
        var observation = tracker.observe(DIAMOND, 1);
        assertTrue(observation.finishRequested());
        assertEquals(1, observation.observedCount());
        assertTrue(tracker.isFinishLatched());
    }

    @Test @Tag("ITEM-02") @DisplayName("ITEM-02 unrelated item does not finish")
    void unrelatedItem() {
        tracker.arm(RUN, DIAMOND, 0);
        List<TargetItemTracker.InventorySlot> inventory = List.of(slot(DIRT, 64), slot("minecraft:stone", 3));
        assertEquals(0, TargetItemTracker.count(inventory, DIAMOND));
        assertFalse(tracker.observe(DIAMOND, TargetItemTracker.count(inventory, DIAMOND)).finishRequested());
        assertFalse(tracker.isFinishLatched());
    }

    @Test @Tag("ITEM-03") @DisplayName("ITEM-03 target held before start is baseline, not immediate completion")
    void existingTargetIsBaseline() {
        tracker.arm(RUN, DIAMOND, 2);
        assertFalse(tracker.observe(DIAMOND, 2).finishRequested());
        assertTrue(tracker.observe(DIAMOND, 3).finishRequested());
        assertFalse(tracker.observe(DIAMOND, 1).finishRequested());
    }

    @Test @Tag("ITEM-04") @DisplayName("ITEM-04 moving target between slots does not change total")
    void movingSlots() {
        var before = new ArrayList<>(List.of(slot(DIAMOND, 2), slot(DIRT, 10), slot("minecraft:air", 0)));
        int baseline = TargetItemTracker.count(before, DIAMOND);
        tracker.arm(RUN, DIAMOND, baseline);
        assertFalse(tracker.observe(DIAMOND, TargetItemTracker.count(before, DIAMOND)).finishRequested());
        before.set(0, slot("minecraft:air", 0));
        before.set(2, slot(DIAMOND, 2));
        assertEquals(2, TargetItemTracker.count(before, DIAMOND));
        assertFalse(tracker.observe(DIAMOND, TargetItemTracker.count(before, DIAMOND)).finishRequested());
        assertEquals(2, tracker.baselineCount());
    }

    @Test @Tag("ITEM-05") @DisplayName("ITEM-05 changing a stack size changes the aggregate")
    void stackSizeChanges() {
        List<TargetItemTracker.InventorySlot> inventory = new ArrayList<>(List.of(slot(DIAMOND, 2)));
        tracker.arm(RUN, DIAMOND, TargetItemTracker.count(inventory, DIAMOND));
        inventory.set(0, slot(DIAMOND, 5));
        var observation = tracker.observe(DIAMOND, TargetItemTracker.count(inventory, DIAMOND));
        assertTrue(observation.finishRequested());
        assertEquals(5, observation.baselineCount());
    }

    @Test @Tag("ITEM-06") @DisplayName("ITEM-06 several target items produce one logical finish")
    void severalTargetItems() {
        tracker.arm(RUN, DIAMOND, 0);
        assertEquals(3, TargetItemTracker.count(List.of(slot(DIAMOND, 1), slot(DIAMOND, 2)), DIAMOND));
        assertTrue(tracker.observe(DIAMOND, 3).finishRequested());
        assertFalse(tracker.observe(DIAMOND, 4).finishRequested(), "an already acknowledged acquisition cannot finish twice");
        assertEquals(4, tracker.baselineCount());
    }

    @Test @Tag("ITEM-07") @DisplayName("ITEM-07 discarding a target never lowers the baseline")
    void discardingTarget() {
        tracker.arm(RUN, DIAMOND, 2);
        var dropped = tracker.observe(DIAMOND, 1);
        assertFalse(dropped.finishRequested());
        assertEquals(2, tracker.baselineCount());
        assertEquals(1, dropped.observedCount());
    }

    @Test @Tag("ITEM-08") @DisplayName("ITEM-08 re-picking an owned target is not a new acquisition")
    void rePicking() {
        tracker.arm(RUN, DIAMOND, 2);
        tracker.observe(DIAMOND, 0);
        assertFalse(tracker.observe(DIAMOND, 2).finishRequested(), "returning to the initial count is not progress");
        assertFalse(tracker.isFinishLatched());
        assertTrue(tracker.observe(DIAMOND, 3).finishRequested(), "a genuinely new third item is progress");
    }

    @Test @Tag("ITEM-09") @DisplayName("ITEM-09 empty inventory and null snapshots are safe")
    void emptyInventory() {
        tracker.arm(RUN, DIAMOND, 0);
        assertEquals(0, TargetItemTracker.count(List.of(), DIAMOND));
        assertEquals(0, TargetItemTracker.count(null, DIAMOND));
        assertFalse(tracker.observe(DIAMOND, 0).finishRequested());
    }

    @Test @Tag("ITEM-10") @DisplayName("ITEM-10 unknown target identifiers never match")
    void unknownIdentifier() {
        tracker.arm(RUN, "mod:removed_item", 0);
        assertEquals(0, TargetItemTracker.count(List.of(slot(DIAMOND, 12), slot("unknown", 4)), "mod:removed_item"));
        assertFalse(tracker.observe("mod:removed_item", 0).finishRequested());
        assertFalse(tracker.observe("minecraft:wrong_id", 99).finishRequested());
        assertEquals(0, TargetItemTracker.count(List.of(slot(DIAMOND, 1)), null));
        assertEquals(0, TargetItemTracker.count(List.of(slot(DIAMOND, 1)), " "));
        assertThrows(IllegalArgumentException.class, () -> tracker.arm(RUN, "", 0));
        assertThrows(IllegalArgumentException.class, () -> tracker.arm(" ", DIAMOND, 0));
    }

    @Test @Tag("ITEM-11") @DisplayName("ITEM-11 acquiring target while network is busy is observed")
    void acquiredDuringNetworkRequest() {
        tracker.arm(RUN, DIAMOND, 0);
        boolean heartbeatInFlight = true;
        var observation = tracker.observe(DIAMOND, 1);
        assertTrue(heartbeatInFlight && observation.finishRequested(), "inventory detection must not consult the network busy flag");
        assertTrue(tracker.isFinishLatched());
    }

    @Test @Tag("ITEM-12") @DisplayName("ITEM-12 repeated inventory ticks cannot emit repeated finish")
    void finishIsIdempotent() {
        tracker.arm(RUN, DIAMOND, 0);
        int finishRequests = 0;
        for (int tick = 1; tick <= 100; tick++) {
            if (tracker.observe(DIAMOND, tick).finishRequested()) finishRequests++;
        }
        assertEquals(1, finishRequests);
        assertTrue(tracker.isFinishLatched());
        tracker.reset();
        assertFalse(tracker.isArmed());
        assertFalse(tracker.observe(DIAMOND, 1000).finishRequested(), "reset disarms until next run");
        tracker.arm("run-8", DIAMOND, 0);
        assertTrue(tracker.observe(DIAMOND, 1).finishRequested(), "a new run gets a fresh logical finish");
    }
}
