package com.libriumteam.speedruns_mod;

import java.util.Locale;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * Monotonic run clock. A run is shown as pending until the backend confirms its start;
 * only then does elapsed time advance. Every server-provided value is treated as untrusted input.
 */
public final class RunTimer {
    private final LongSupplier nanoTime;
    private boolean confirmed;
    private boolean running;
    private boolean finished;
    private long anchorNanos;
    private long baseElapsedNanos;

    public RunTimer() { this(System::nanoTime); }

    public RunTimer(LongSupplier nanoTime) {
        this.nanoTime = Objects.requireNonNull(nanoTime, "nanoTime");
    }

    /** Resets the clock and marks a newly requested start as not yet confirmed. */
    public synchronized void beginPending() {
        confirmed = false;
        running = false;
        finished = false;
        baseElapsedNanos = 0;
        anchorNanos = 0;
    }

    /** Applies the backend's authoritative elapsed time for a fresh start or a resumed run. */
    public synchronized long confirmStart(long serverElapsedMillis) {
        baseElapsedNanos = millisToNanos(serverElapsedMillis);
        anchorNanos = nanoTime.getAsLong();
        confirmed = true;
        running = true;
        finished = false;
        return baseElapsedNanos / 1_000_000L;
    }

    /** Reconciles wall progress with a trusted backend response without restarting the attempt. */
    public synchronized long synchronize(long serverElapsedMillis) {
        if (!confirmed || finished) return elapsedMillis();
        long synchronizedAt = nanoTime.getAsLong();
        baseElapsedNanos = millisToNanos(serverElapsedMillis);
        anchorNanos = synchronizedAt;
        return baseElapsedNanos / 1_000_000L;
    }

    /** Restores an authoritative paused/frozen value without marking the run locally active. */
    public synchronized long restorePaused(long serverElapsedMillis) {
        baseElapsedNanos = millisToNanos(serverElapsedMillis);
        anchorNanos = nanoTime.getAsLong();
        confirmed = true;
        running = false;
        finished = false;
        return baseElapsedNanos / 1_000_000L;
    }

    /** Restores the final authoritative value after a confirmed finish. */
    public synchronized long restoreFinished(long serverElapsedMillis) {
        baseElapsedNanos = millisToNanos(serverElapsedMillis);
        anchorNanos = nanoTime.getAsLong();
        confirmed = true;
        running = false;
        finished = true;
        return baseElapsedNanos / 1_000_000L;
    }

    /** Freezes elapsed time while disconnected or while a finish request is being settled. */
    public synchronized long pause() {
        if (!confirmed || !running) return elapsedMillis();
        long now = nanoTime.getAsLong();
        baseElapsedNanos = addClamped(baseElapsedNanos, nonNegative(now - anchorNanos));
        anchorNanos = now;
        running = false;
        return baseElapsedNanos / 1_000_000L;
    }

    /** Permanently freezes the final value; later ticks cannot increase it. */
    public synchronized long finish() {
        long value = pause();
        finished = confirmed;
        return value;
    }

    /** A death or explicit cancellation resets the attempt to zero. */
    public synchronized void reset() {
        beginPending();
    }

    public synchronized boolean isConfirmed() { return confirmed; }
    public synchronized boolean isRunning() { return confirmed && running && !finished; }
    public synchronized boolean isFinished() { return finished; }

    public synchronized long elapsedMillis() {
        if (!confirmed) return 0;
        if (!running || finished) return baseElapsedNanos / 1_000_000L;
        long now = nanoTime.getAsLong();
        long total = addClamped(baseElapsedNanos, nonNegative(now - anchorNanos));
        return total / 1_000_000L;
    }

    public String formattedElapsed() { return format(elapsedMillis()); }

    public static String format(long elapsedMillis) {
        long totalSeconds = Math.max(0, elapsedMillis) / 1000L;
        long hours = totalSeconds / 3600L;
        long minutes = (totalSeconds / 60L) % 60L;
        long seconds = totalSeconds % 60L;
        return String.format(Locale.ROOT, "%02d:%02d:%02d", hours, minutes, seconds);
    }

    private static long millisToNanos(long millis) {
        long clamped = Math.max(0, millis);
        return clamped > Long.MAX_VALUE / 1_000_000L ? Long.MAX_VALUE : clamped * 1_000_000L;
    }

    private static long nonNegative(long value) { return Math.max(0, value); }

    private static long addClamped(long left, long right) {
        return Long.MAX_VALUE - left < right ? Long.MAX_VALUE : left + right;
    }
}
