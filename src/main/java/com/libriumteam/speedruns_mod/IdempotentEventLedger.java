package com.libriumteam.speedruns_mod;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Keeps identifiers stable while delivery of one logical event is uncertain. The backend
 * deduplicates retries by eventId/requestId, so a timeout after a committed write must never
 * cause a new identifier for the same run event.
 */
public final class IdempotentEventLedger {
    public enum EventType { START, HEARTBEAT, DISCONNECT, FINISH }

    private record Key(EventType type, String runId) {}

    private final Supplier<String> identifiers;
    private final Map<Key, String> pendingEvents = new HashMap<>();
    private final Map<Key, Integer> eventAttempts = new HashMap<>();
    private final Map<String, String> pendingResets = new HashMap<>();
    private final Map<String, String> resetRunIds = new HashMap<>();
    private final Map<String, Integer> resetAttempts = new HashMap<>();

    public IdempotentEventLedger() { this(() -> UUID.randomUUID().toString()); }

    IdempotentEventLedger(Supplier<String> identifiers) {
        this.identifiers = Objects.requireNonNull(identifiers, "identifiers");
    }

    public synchronized String eventId(EventType type, String runId) {
        require(type, runId);
        return pendingEvents.computeIfAbsent(new Key(type, runId), ignored -> nextIdentifier());
    }

    public synchronized int beginEventAttempt(EventType type, String runId) {
        String id = eventId(type, runId);
        if (id.isBlank()) throw new IllegalStateException("identifier supplier returned blank");
        int attempt = eventAttempts.getOrDefault(new Key(type, runId), 0) + 1;
        eventAttempts.put(new Key(type, runId), attempt);
        return attempt;
    }

    /** Delivery was observed by the backend (including an idempotent replay response). */
    public synchronized void resolveEvent(EventType type, String runId) {
        Key key = new Key(type, runId);
        pendingEvents.remove(key);
        eventAttempts.remove(key);
    }

    /** Resolves only the pending receipt for this exact eventId; a stale reply cannot clear a newer operation. */
    public synchronized void resolveEvent(EventType type, String runId, String eventId) {
        require(type, runId);
        if (eventId == null || eventId.isBlank()) return;
        Key key = new Key(type, runId);
        if (eventId.equals(pendingEvents.get(key))) {
            pendingEvents.remove(key);
            eventAttempts.remove(key);
        }
    }

    public synchronized int eventAttempts(EventType type, String runId) {
        return eventAttempts.getOrDefault(new Key(type, runId), 0);
    }

    public synchronized boolean hasPendingEvent(EventType type, String runId) {
        return pendingEvents.containsKey(new Key(type, runId));
    }

    public synchronized String resetRequestId(String runId, String reason) {
        require(runId, reason);
        String currentRun = resetRunIds.get(reason);
        if (!runId.equals(currentRun)) {
            resetRunIds.put(reason, runId);
            pendingResets.remove(reason);
            resetAttempts.remove(reason);
        }
        return pendingResets.computeIfAbsent(reason, ignored -> nextIdentifier());
    }

    public synchronized int beginResetAttempt(String runId, String reason) {
        resetRequestId(runId, reason);
        int attempt = resetAttempts.getOrDefault(reason, 0) + 1;
        resetAttempts.put(reason, attempt);
        return attempt;
    }

    public synchronized void resolveReset(String reason) {
        pendingResets.remove(reason);
        resetRunIds.remove(reason);
        resetAttempts.remove(reason);
    }

    public synchronized int resetAttempts(String reason) {
        return resetAttempts.getOrDefault(reason, 0);
    }

    /** Drops all uncertain operations when the active run/session is replaced. */
    public synchronized void clear() {
        pendingEvents.clear();
        eventAttempts.clear();
        pendingResets.clear();
        resetRunIds.clear();
        resetAttempts.clear();
    }

    private String nextIdentifier() { return Objects.requireNonNull(identifiers.get(), "identifier").trim(); }
    private static void require(EventType type, String runId) {
        Objects.requireNonNull(type, "type");
        require(runId, runId);
    }
    private static void require(String runId, String label) {
        if (runId == null || runId.isBlank()) throw new IllegalArgumentException(label + " is required");
    }
}
