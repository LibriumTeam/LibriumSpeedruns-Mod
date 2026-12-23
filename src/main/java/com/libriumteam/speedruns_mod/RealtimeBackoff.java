package com.libriumteam.speedruns_mod;

/** Bounded exponential reconnect delay with jitter to avoid synchronized reconnects. */
public final class RealtimeBackoff {
    private static final long BASE_MILLIS = 1_000L;
    private static final long MAX_MILLIS = 30_000L;
    private static final int MAX_EXPONENT = 5;

    private RealtimeBackoff() {}

    public static long delayMillis(int attempt, double randomUnit) {
        int exponent = Math.min(Math.max(attempt, 0), MAX_EXPONENT);
        long ceiling = Math.min(MAX_MILLIS, BASE_MILLIS << exponent);
        double unit = Double.isFinite(randomUnit) ? Math.min(1.0, Math.max(0.0, randomUnit)) : 0.5;
        return Math.max(BASE_MILLIS / 2, Math.round(ceiling * (0.5 + unit * 0.5)));
    }
}
