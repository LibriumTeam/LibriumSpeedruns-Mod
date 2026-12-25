package com.libriumteam.speedruns_mod;

/** Passive markers written by this mod's mixins; read by real-client GameTests. */
public final class MixinProbe {
    private static volatile boolean clientRun;
    private static volatile boolean serverLoad;
    private MixinProbe() {}
    public static void markClientRun() { clientRun = true; }
    public static void markServerLoad() { serverLoad = true; }
    public static boolean clientRunObserved() { return clientRun; }
    public static boolean serverLoadObserved() { return serverLoad; }
}
