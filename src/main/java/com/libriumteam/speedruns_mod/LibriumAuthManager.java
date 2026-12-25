package com.libriumteam.speedruns_mod;

import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * Framework-independent state machine for device pairing and the token session.
 * Every asynchronous response carries nothing by itself: it is accepted only when it belongs
 * to the current generation and, for polling, to the still-active device challenge.
 */
public final class LibriumAuthManager {
    public enum State {
        UNAUTHENTICATED, REQUESTING_CODE, AWAITING_APPROVAL, AUTHENTICATED,
        DENIED, EXPIRED, REVOKED, CANCELLED, DEVICE_LIMIT_REACHED, FAILED
    }

    public enum PollStatus { PENDING, APPROVED, DENIED, EXPIRED, DEVICE_LIMIT_REACHED, RATE_LIMITED, FAILED }

    public record DeviceCode(String deviceCode, String userCode, String verificationPath, long expiresInSeconds, long intervalSeconds) {
        public DeviceCode {
            if (deviceCode == null || deviceCode.isBlank()) throw new IllegalArgumentException("deviceCode is required");
            if (userCode == null || userCode.isBlank()) throw new IllegalArgumentException("userCode is required");
            verificationPath = verificationPath == null ? "" : verificationPath;
            if (expiresInSeconds <= 0) throw new IllegalArgumentException("expiresInSeconds must be positive");
            if (intervalSeconds <= 0) throw new IllegalArgumentException("intervalSeconds must be positive");
        }
    }

    public record Tokens(String accessToken, String refreshToken, long expiresInSeconds, long refreshExpiresInSeconds) {
        public Tokens {
            if (accessToken == null || accessToken.isBlank()) throw new IllegalArgumentException("accessToken is required");
            if (refreshToken == null || refreshToken.isBlank()) throw new IllegalArgumentException("refreshToken is required");
            if (expiresInSeconds <= 0) throw new IllegalArgumentException("expiresInSeconds must be positive");
            if (refreshExpiresInSeconds <= 0) throw new IllegalArgumentException("refreshExpiresInSeconds must be positive");
        }
    }

    public record PollResult(PollStatus status, Tokens tokens, long retryAfterMillis, String errorCode) {
        public static PollResult pending() { return new PollResult(PollStatus.PENDING, null, 0, ""); }
        public static PollResult approved(Tokens tokens) { return new PollResult(PollStatus.APPROVED, Objects.requireNonNull(tokens), 0, ""); }
        public static PollResult denied() { return new PollResult(PollStatus.DENIED, null, 0, "DENIED"); }
        public static PollResult expired() { return new PollResult(PollStatus.EXPIRED, null, 0, "EXPIRED"); }
        public static PollResult deviceLimit() { return new PollResult(PollStatus.DEVICE_LIMIT_REACHED, null, 0, "DEVICE_LIMIT_REACHED"); }
        public static PollResult rateLimited(long retryAfterMillis) { return new PollResult(PollStatus.RATE_LIMITED, null, Math.max(1, retryAfterMillis), "RATE_LIMITED"); }
        public static PollResult failed(String code) { return new PollResult(PollStatus.FAILED, null, 0, code == null ? "" : code); }
    }

    public record PollTicket(long generation, String deviceCode) {}
    public record Challenge(String deviceCode, String userCode, String verificationPath, long expiresAtMillis, long intervalMillis, long nextPollAtMillis) {}

    private final LongSupplier clock;
    private State state = State.UNAUTHENTICATED;
    private long generation;
    private boolean requestInFlight;
    private boolean pollInFlight;
    private Challenge challenge;
    private Tokens tokens;
    private long accessExpiresAtMillis;
    private long refreshExpiresAtMillis;
    private String lastError = "";

    public LibriumAuthManager() { this(System::currentTimeMillis); }
    public LibriumAuthManager(LongSupplier clock) { this.clock = Objects.requireNonNull(clock, "clock"); }

    public synchronized State state() { return state; }
    public synchronized String lastError() { return lastError; }
    public synchronized Challenge challenge() { return challenge; }
    public synchronized boolean hasStoredSession() { return tokens != null && !tokens.refreshToken().isEmpty(); }

    /** Returns a new generation, or -1 when another pairing/session action conflicts with it. */
    public synchronized long beginDeviceAuthorization() {
        if (requestInFlight || state == State.AWAITING_APPROVAL || state == State.AUTHENTICATED) return -1;
        generation++;
        requestInFlight = true;
        pollInFlight = false;
        challenge = null;
        tokens = null;
        accessExpiresAtMillis = 0;
        refreshExpiresAtMillis = 0;
        lastError = "";
        state = State.REQUESTING_CODE;
        return generation;
    }

    public synchronized boolean receiveDeviceCode(long requestGeneration, DeviceCode code) {
        Objects.requireNonNull(code, "code");
        if (!requestInFlight || requestGeneration != generation || state != State.REQUESTING_CODE) return false;
        long now = clock.getAsLong();
        long expiresAt = saturatedAdd(now, saturatedMultiply(code.expiresInSeconds(), 1_000L));
        long interval = saturatedMultiply(code.intervalSeconds(), 1_000L);
        challenge = new Challenge(code.deviceCode(), code.userCode(), code.verificationPath(), expiresAt, interval, saturatedAdd(now, interval));
        requestInFlight = false;
        state = State.AWAITING_APPROVAL;
        return true;
    }

    public synchronized boolean failDeviceCodeRequest(long requestGeneration, String errorCode) {
        if (!requestInFlight || requestGeneration != generation || state != State.REQUESTING_CODE) return false;
        requestInFlight = false;
        lastError = errorCode == null ? "" : errorCode;
        state = "DEVICE_LIMIT_REACHED".equals(lastError) ? State.DEVICE_LIMIT_REACHED : State.FAILED;
        return true;
    }

    /** Starts a poll only when due; {@code force} permits a manual retry before the next deadline. */
    public synchronized PollTicket beginPoll(boolean force) {
        if (state != State.AWAITING_APPROVAL || challenge == null || pollInFlight) return null;
        long now = clock.getAsLong();
        if (now >= challenge.expiresAtMillis()) {
            expireLocally();
            return null;
        }
        if (!force && now < challenge.nextPollAtMillis()) return null;
        pollInFlight = true;
        challenge = new Challenge(challenge.deviceCode(), challenge.userCode(), challenge.verificationPath(), challenge.expiresAtMillis(), challenge.intervalMillis(), saturatedAdd(now, challenge.intervalMillis()));
        return new PollTicket(generation, challenge.deviceCode());
    }

    public synchronized boolean completePoll(PollTicket ticket, PollResult result) {
        Objects.requireNonNull(result, "result");
        if (ticket == null || ticket.generation() != generation || state != State.AWAITING_APPROVAL || challenge == null || !pollInFlight
                || !challenge.deviceCode().equals(ticket.deviceCode())) return false;
        long now = clock.getAsLong();
        pollInFlight = false;
        switch (result.status()) {
            case PENDING -> { return true; }
            case APPROVED -> {
                if (result.tokens() == null) { fail("APPROVAL_WITHOUT_TOKENS"); return true; }
                acceptTokens(result.tokens(), now);
            }
            case DENIED -> { finishWithoutSession(State.DENIED, "DENIED"); }
            case EXPIRED -> { finishWithoutSession(State.EXPIRED, "EXPIRED"); }
            case DEVICE_LIMIT_REACHED -> { finishWithoutSession(State.DEVICE_LIMIT_REACHED, "DEVICE_LIMIT_REACHED"); }
            case RATE_LIMITED -> {
                long retry = Math.max(1, result.retryAfterMillis());
                challenge = new Challenge(challenge.deviceCode(), challenge.userCode(), challenge.verificationPath(), challenge.expiresAtMillis(), challenge.intervalMillis(), saturatedAdd(now, retry));
                lastError = "RATE_LIMITED";
            }
            case FAILED -> finishWithoutSession(State.FAILED, result.errorCode());
        }
        return true;
    }

    /** Aborts code display/polling. A response arriving with an older generation is ignored. */
    public synchronized void cancelDeviceAuthorization() {
        if (state != State.REQUESTING_CODE && state != State.AWAITING_APPROVAL) return;
        generation++;
        requestInFlight = false;
        pollInFlight = false;
        challenge = null;
        lastError = "";
        state = State.CANCELLED;
    }

    public synchronized boolean needsAccessRefresh() {
        return state == State.AUTHENTICATED && tokens != null && clock.getAsLong() >= saturatedSubtract(accessExpiresAtMillis, 60_000L);
    }

    public synchronized boolean accessTokenUsable() {
        return state == State.AUTHENTICATED && tokens != null && clock.getAsLong() < accessExpiresAtMillis;
    }

    /** Atomically replaces a rotated access/refresh pair. Invalid rotations never erase the old session. */
    public synchronized boolean rotateTokens(Tokens rotated) {
        Objects.requireNonNull(rotated);
        if (state != State.AUTHENTICATED) return false;
        acceptTokens(rotated, clock.getAsLong());
        return true;
    }

    public synchronized void accessExpired() {
        if (state == State.AUTHENTICATED) finishWithoutSession(State.EXPIRED, "EXPIRED");
    }

    public synchronized void revoked(String code) {
        if (state == State.AUTHENTICATED) finishWithoutSession(State.REVOKED, code == null ? "REVOKED" : code);
    }

    public synchronized void logout() {
        generation++;
        requestInFlight = false;
        pollInFlight = false;
        challenge = null;
        tokens = null;
        accessExpiresAtMillis = 0;
        refreshExpiresAtMillis = 0;
        lastError = "";
        state = State.UNAUTHENTICATED;
    }

    /** Restores a previously persisted, still unexpired session in a new process. */
    public synchronized boolean restore(Tokens stored) {
        if (stored == null) return false;
        long now = clock.getAsLong();
        long refreshExpiry = saturatedAdd(now, saturatedMultiply(stored.refreshExpiresInSeconds(), 1_000L));
        if (now >= refreshExpiry) return false;
        generation++;
        tokens = stored;
        accessExpiresAtMillis = saturatedAdd(now, saturatedMultiply(stored.expiresInSeconds(), 1_000L));
        refreshExpiresAtMillis = refreshExpiry;
        challenge = null;
        requestInFlight = false;
        pollInFlight = false;
        lastError = "";
        state = State.AUTHENTICATED;
        return true;
    }

    private void acceptTokens(Tokens accepted, long now) {
        tokens = accepted;
        accessExpiresAtMillis = saturatedAdd(now, saturatedMultiply(accepted.expiresInSeconds(), 1_000L));
        refreshExpiresAtMillis = saturatedAdd(now, saturatedMultiply(accepted.refreshExpiresInSeconds(), 1_000L));
        challenge = null;
        lastError = "";
        state = State.AUTHENTICATED;
    }

    private void expireLocally() {
        finishWithoutSession(State.EXPIRED, "EXPIRED");
    }

    private void fail(String code) { finishWithoutSession(State.FAILED, code); }

    private void finishWithoutSession(State terminal, String code) {
        challenge = null;
        requestInFlight = false;
        pollInFlight = false;
        tokens = null;
        accessExpiresAtMillis = 0;
        refreshExpiresAtMillis = 0;
        lastError = code == null ? "" : code;
        state = terminal;
    }

    private static long saturatedMultiply(long left, long right) {
        if (left == 0 || right == 0) return 0;
        return left > Long.MAX_VALUE / right ? Long.MAX_VALUE : left * right;
    }

    private static long saturatedAdd(long left, long right) {
        return right > 0 && left > Long.MAX_VALUE - right ? Long.MAX_VALUE : left + right;
    }

    private static long saturatedSubtract(long left, long right) {
        return left < Long.MIN_VALUE + right ? Long.MIN_VALUE : left - right;
    }
}
