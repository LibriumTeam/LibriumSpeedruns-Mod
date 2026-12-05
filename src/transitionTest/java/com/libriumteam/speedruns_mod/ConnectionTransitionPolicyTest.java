package com.libriumteam.speedruns_mod;

/** Standalone regression test; runs without starting Minecraft or a server. */
public final class ConnectionTransitionPolicyTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        var policy = new ConnectionTransitionPolicy();
        check(!policy.shouldPause(false, false, false, 1000), "A world transfer must not pause");
        check(!policy.shouldPause(false, false, true, 2000), "A disconnect can be a transfer");
        check(!policy.shouldPause(false, false, true, 4500), "The grace period must be respected");
        check(!policy.shouldPause(true, false, false, 4600), "A loaded world keeps the run active");
        check(!policy.shouldPause(false, false, true, 5000), "A later disconnect starts a new grace period");
        check(policy.shouldPause(false, false, true, 8000), "A persistent disconnect must pause");
        check(policy.shouldPause(false, true, false, 8100), "Leaving to a multiplayer menu must pause");
    }
}
