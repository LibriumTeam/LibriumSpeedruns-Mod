package com.libriumteam.speedruns_mod;

import java.util.LinkedHashMap;
import java.util.Map;

/** Bounded in-memory event-id cache; persistent run revision checks live separately. */
public final class RealtimeDeduplicator {
    private final int capacity;
    private final LinkedHashMap<String, Boolean> seen = new LinkedHashMap<>(32, 0.75f, true);

    public RealtimeDeduplicator(int capacity) {
        if (capacity < 1) throw new IllegalArgumentException("capacity must be positive");
        this.capacity = capacity;
    }

    public synchronized boolean accept(String eventId) {
        if (eventId == null || eventId.isBlank() || seen.containsKey(eventId)) return false;
        seen.put(eventId, Boolean.TRUE);
        while (seen.size() > capacity) {
            var iterator = seen.entrySet().iterator();
            iterator.next();
            iterator.remove();
        }
        return true;
    }

    public synchronized int size() {
        return seen.size();
    }

    public static boolean revisionIsNew(String previousRunId, long previousRevision, String runId, long revision) {
        return previousRunId == null || previousRunId.isEmpty() || !previousRunId.equals(runId) || revision > previousRevision;
    }
}
