package com.libriumteam.speedruns_mod;

/** Distinguishes temporary world changes from leaving multiplayer. */
public final class ConnectionTransitionPolicy {
    private static final long DISCONNECT_GRACE_MS = 3000;
    private long disconnectedSince = -1;

    public boolean shouldPause(boolean worldReady, boolean multiplayerMenu, boolean disconnectedScreen, long now) {
        if (worldReady) {
            disconnectedSince = -1;
            return false;
        }
        if (multiplayerMenu) return true;
        if (!disconnectedScreen) {
            disconnectedSince = -1;
            return false;
        }
        if (disconnectedSince < 0) disconnectedSince = now;
        return now - disconnectedSince >= DISCONNECT_GRACE_MS;
    }
}
