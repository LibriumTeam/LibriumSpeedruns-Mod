package com.libriumteam.speedruns_mod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TargetIdentityTest {
    private static final String LEGACY_GRASS = "minecraft:grass";
    private static final String GRASS_BLOCK = "minecraft:grass_block";

    @Test @DisplayName("TARGET-IDENTITY legacy grass maps only for stable 1.8 through 1.12 catalog versions")
    void legacyGrassBoundaries() {
        for (String version : List.of("1.8", "1.8.8", "1.8.9", "1.9.4", "1.10.2", "1.11.2", "1.12", "1.12.2")) {
            assertTrue(TargetIdentity.isPreFlatteningStable(version), version);
            assertEquals(GRASS_BLOCK, TargetIdentity.clientItemId(LEGACY_GRASS, version), version);
        }
        for (String version : List.of("1.7.10", "1.13", "1.13.2", "1.20.1", "1.20.5", "26.3", "26.4.1", "1.12.3")) {
            assertFalse(TargetIdentity.isPreFlatteningStable(version), version);
            assertEquals(LEGACY_GRASS, TargetIdentity.clientItemId(LEGACY_GRASS, version), version);
        }
    }

    @Test @DisplayName("TARGET-IDENTITY empty, null, malformed and snapshot versions never trigger legacy alias")
    void invalidAndEmptyVersions() {
        for (String version : new String[] {null, "", " ", " 1.8.8", "1.8.8 ", "1.8.8-pre1", "1.8.8-SNAPSHOT",
                "1.12.2-pre1", "abc", "1.8.x", "2.0"}) {
            assertEquals(LEGACY_GRASS, TargetIdentity.clientItemId(LEGACY_GRASS, version), String.valueOf(version));
            assertFalse(TargetIdentity.isPreFlatteningStable(version), String.valueOf(version));
        }
    }

    @Test @DisplayName("TARGET-IDENTITY only exact minecraft:grass is aliased; other ids pass through unchanged")
    void onlyExactLegacyGrassIsRewritten() {
        for (String target : List.of("minecraft:stone", "minecraft:diamond", "minecraft:grass_block",
                "minecraft:short_grass", "minecraft:diorite_slab", "minecraft:air", "mod:removed_item")) {
            assertEquals(target, TargetIdentity.clientItemId(target, "1.8.8"), target);
            assertEquals(target, TargetIdentity.clientItemId(target, "26.4.1"), target);
        }
        assertEquals("", TargetIdentity.clientItemId(null, "1.8.8"));
        assertEquals("", TargetIdentity.clientItemId("", "1.8.8"));
        assertEquals("", TargetIdentity.clientItemId("  ", "1.8.8"));
    }

    @Test @DisplayName("TARGET-IDENTITY inventory comparison rejects short grass, air, malformed and unknown ids")
    void inventoryComparisonRejectsSubstitutes() {
        String resolved = TargetIdentity.clientItemId(LEGACY_GRASS, "1.8.8");
        assertEquals(GRASS_BLOCK, resolved);
        assertTrue(TargetIdentity.isUsableInventoryTarget(resolved));
        assertFalse(TargetIdentity.isUsableInventoryTarget("minecraft:air"));
        assertFalse(TargetIdentity.isUsableInventoryTarget("unknown"));
        assertFalse(TargetIdentity.isUsableInventoryTarget(""));
        assertFalse(TargetIdentity.isUsableInventoryTarget(null));

        List<TargetItemTracker.InventorySlot> substitutes = List.of(
                new TargetItemTracker.InventorySlot("minecraft:short_grass", 1),
                new TargetItemTracker.InventorySlot("minecraft:air", 1),
                new TargetItemTracker.InventorySlot("unknown", 1),
                new TargetItemTracker.InventorySlot("minecraft:diorite", 1));
        assertEquals(0, TargetItemTracker.count(substitutes, resolved));
        assertEquals(0, TargetItemTracker.count(substitutes, "minecraft:air"));
        assertEquals(0, TargetItemTracker.count(List.of(new TargetItemTracker.InventorySlot("unknown", 1)), "unknown"));
        assertEquals(1, TargetItemTracker.count(List.of(
                new TargetItemTracker.InventorySlot("minecraft:short_grass", 1),
                new TargetItemTracker.InventorySlot(GRASS_BLOCK, 1)), resolved));
        assertEquals("minecraft:diorite_slab", TargetIdentity.clientItemId("minecraft:diorite_slab", "26.4.1"));
        assertEquals("minecraft:diamond", TargetIdentity.clientItemId("minecraft:diamond", "1.8.8"));
    }
}
