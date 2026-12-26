package com.libriumteam.speedruns_mod;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.Set;

/** Validated immutable run projection shared by REST sync and realtime recovery. */
public record RunData(String runId, String address, String targetId, String targetName, String projectName, String version,
                      Status status, long elapsedMilliseconds, long revision, String pausedAt) {
    public enum Status {
        ISSUED("issued"), RUNNING("running"), FINISHED("finished"), INTERRUPTED("interrupted");
        private final String wire;
        Status(String wire) { this.wire = wire; }
        public String wire() { return wire; }
        public static Status fromWire(String value) {
            for (Status status : values()) if (status.wire.equals(value)) return status;
            return null;
        }
    }

    public record EventProjection(RunData run, String eventStatus, boolean replayed) {}

    private static final Set<String> KNOWN_STATUSES = Set.of("issued", "running", "finished", "interrupted");

    public RunData(String runId, String address, String targetId, String targetName, String projectName, String version,
                   Status status, long elapsedMilliseconds, long revision) {
        this(runId, address, targetId, targetName, projectName, version, status, elapsedMilliseconds, revision, null);
    }

    public boolean paused() { return pausedAt != null; }

    public SpeedrunRun.Assignment toAssignment() {
        return new SpeedrunRun.Assignment(runId, address, targetId, targetName, projectName, version,
                SpeedrunRun.Status.valueOf(status.name()), elapsedMilliseconds, revision, pausedAt);
    }

    /**
     * @throws IllegalArgumentException when required fields are missing/blank or values are malformed
     */
    public static RunData parse(JsonObject object) {
        if (object == null) throw new IllegalArgumentException("Сервер вернул пустой объект задания");
        String id = requiredText(object, "runId");
        String server = requiredText(object, "address");
        String target = requiredText(object, "targetId");
        String status = requiredText(object, "status");
        if (!KNOWN_STATUSES.contains(status)) throw new IllegalArgumentException("Сервер вернул неизвестный статус испытания: " + status);
        String targetName = text(object, "targetName", target);
        if (targetName.isBlank()) targetName = target;
        String project = text(object, "projectName", "Сервер Minecraft");
        String version = text(object, "minecraftVersion", "");
        long elapsed = nonNegativeLong(object, "elapsedMilliseconds", 0);
        long revision = nonNegativeLong(object, "revision", 0);
        String pausedAt = nullableText(object, "pausedAt");
        return new RunData(id, server, target, targetName, project, version, Status.fromWire(status), elapsed, revision, pausedAt);
    }

    /** Parses an idempotent event response: full run projection plus eventStatus/replayed metadata. */
    public static EventProjection parseEvent(JsonObject object) {
        RunData run = parse(object);
        String eventStatus = text(object, "eventStatus", "");
        boolean replayed = bool(object, "replayed", false);
        return new EventProjection(run, eventStatus, replayed);
    }

    private static String requiredText(JsonObject object, String key) {
        JsonElement element = object.get(key);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) throw new IllegalArgumentException("Сервер вернул неполное задание: отсутствует " + key);
        String value = element.getAsString();
        if (value.isBlank()) throw new IllegalArgumentException("Сервер вернул неполное задание: пустое поле " + key);
        return value;
    }

    private static String text(JsonObject object, String key, String fallback) {
        JsonElement element = object.get(key);
        if (element == null || element.isJsonNull()) return fallback;
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) throw new IllegalArgumentException("Некорректное текстовое поле задания: " + key);
        return element.getAsString();
    }

    private static String nullableText(JsonObject object, String key) {
        JsonElement element = object.get(key);
        if (element == null || element.isJsonNull()) return null;
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) throw new IllegalArgumentException("Некорректное текстовое поле задания: " + key);
        String value = element.getAsString();
        return value.isBlank() ? null : value;
    }

    private static boolean bool(JsonObject object, String key, boolean fallback) {
        JsonElement element = object.get(key);
        if (element == null || element.isJsonNull()) return fallback;
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isBoolean()) throw new IllegalArgumentException("Некорректное булево поле задания: " + key);
        return element.getAsBoolean();
    }

    private static long nonNegativeLong(JsonObject object, String key, long fallback) {
        JsonElement element = object.get(key);
        if (element == null || element.isJsonNull()) return fallback;
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) throw new IllegalArgumentException("Некорректное числовое поле задания: " + key);
        final long value;
        try { value = element.getAsBigDecimal().longValueExact(); } catch (ArithmeticException | NumberFormatException invalid) { throw new IllegalArgumentException("Некорректное числовое поле задания: " + key); }
        if (value < 0) throw new IllegalArgumentException("Отрицательное значение поля задания: " + key);
        return value;
    }
}
