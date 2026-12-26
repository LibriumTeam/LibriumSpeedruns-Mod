package com.libriumteam.speedruns_mod;

import java.util.Set;
import java.util.regex.Pattern;

/**
 * Client-side presentation identity for a backend targetId on the modern client.
 *
 * <p>The backend targetId stays untouched in the run model and finish JSON. Only the stable
 * pre-flattening catalog versions 1.8 through 1.12 remap the legacy grass block id
 * {@code minecraft:grass} to the modern item id {@code minecraft:grass_block}. Unknown, empty,
 * malformed and 1.13+ versions, as well as all other target ids, pass through unchanged.</p>
 */
public final class TargetIdentity {
    private static final String LEGACY_GRASS = "minecraft:grass";
    private static final String MODERN_GRASS_BLOCK = "minecraft:grass_block";
    private static final Pattern ITEM_ID = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    private static final Set<String> PRE_FLATTENING_STABLE = Set.of(
            "1.8", "1.8.1", "1.8.2", "1.8.3", "1.8.4", "1.8.5", "1.8.6", "1.8.7", "1.8.8", "1.8.9",
            "1.9", "1.9.1", "1.9.2", "1.9.3", "1.9.4",
            "1.10", "1.10.1", "1.10.2",
            "1.11", "1.11.1", "1.11.2",
            "1.12", "1.12.1", "1.12.2"
    );

    private TargetIdentity() { }

    public static boolean isPreFlatteningStable(String catalogVersion) {
        return catalogVersion != null && PRE_FLATTENING_STABLE.contains(catalogVersion);
    }

    /** Resolves the item id used only for client baseline/inventory/icon/name/finish presentation. */
    public static String clientItemId(String targetId, String catalogVersion) {
        if (targetId == null || targetId.isBlank()) return "";
        if (LEGACY_GRASS.equals(targetId) && isPreFlatteningStable(catalogVersion)) {
            return MODERN_GRASS_BLOCK;
        }
        return targetId;
    }

    /** Inventory matching rejects malformed/unknown ids and air instead of falling back to anything. */
    public static boolean isUsableInventoryTarget(String clientItemId) {
        return clientItemId != null && ITEM_ID.matcher(clientItemId).matches()
                && !"minecraft:air".equals(clientItemId);
    }
}
