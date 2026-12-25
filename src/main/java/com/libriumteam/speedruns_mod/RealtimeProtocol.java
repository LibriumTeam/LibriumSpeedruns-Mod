package com.libriumteam.speedruns_mod;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/** Versioned JSON envelopes shared with the LibriumHub realtime endpoint. */
public final class RealtimeProtocol {
    public static final int VERSION = 1;
    public static final int MAX_MESSAGE_CHARS = 8 * 1024;
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z0-9._+\\-]{1,32}");
    private static final Pattern EVENT_TYPE = Pattern.compile("[a-z][a-z0-9_.-]{0,63}");
    private static final Set<String> ACK_STATUSES = Set.of("opened", "notified", "rejected");
    private static final Set<String> ACK_CODES = Set.of("RUN_NOT_CURRENT", "SYNC_FAILED", "UNSUPPORTED", "BAD_STATE");

    public record ServerEvent(int version, String type, String eventId, String timestamp, JsonObject data) {}

    private RealtimeProtocol() {}

    public static ServerEvent parseServer(String raw) {
        if (raw == null || raw.isBlank() || raw.length() > MAX_MESSAGE_CHARS || raw.getBytes(StandardCharsets.UTF_8).length > MAX_MESSAGE_CHARS) return null;
        try {
            JsonElement parsed = JsonParser.parseString(raw);
            if (!parsed.isJsonObject()) return null;
            JsonObject root = parsed.getAsJsonObject();
            if (!root.keySet().equals(Set.of("v", "type", "eventId", "ts", "data"))) return null;
            int version = requiredInt(root, "v");
            String type = requiredString(root, "type");
            String eventId = requiredString(root, "eventId");
            String timestamp = requiredString(root, "ts");
            JsonElement data = root.get("data");
            if (version != VERSION || !EVENT_TYPE.matcher(type).matches() || !isUuid(eventId) || !isTimestamp(timestamp) || data == null || !data.isJsonObject()) return null;
            return new ServerEvent(version, type, eventId, timestamp, data.getAsJsonObject());
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    public static String clientHello(String minecraftVersion, String modVersion, String deviceName) {
        if (minecraftVersion == null || !IDENTIFIER.matcher(minecraftVersion).matches()) throw new IllegalArgumentException("minecraftVersion");
        if (modVersion == null || !IDENTIFIER.matcher(modVersion).matches()) throw new IllegalArgumentException("modVersion");
        if (deviceName == null) throw new IllegalArgumentException("deviceName");
        String normalizedName = deviceName.trim();
        if (normalizedName.isEmpty() || normalizedName.length() > 64 || normalizedName.chars().anyMatch(c -> c < 0x20 || c == 0x7f)) throw new IllegalArgumentException("deviceName");
        JsonObject data = new JsonObject();
        data.addProperty("minecraftVersion", minecraftVersion);
        data.addProperty("modVersion", modVersion);
        data.addProperty("deviceName", normalizedName);
        return clientEnvelope("client.hello", data);
    }

    public static String commandAck(String commandId, String status, String code) {
        if (!isUuid(commandId)) throw new IllegalArgumentException("commandId");
        if (!ACK_STATUSES.contains(status)) throw new IllegalArgumentException("status");
        if (code != null && !code.isEmpty() && !ACK_CODES.contains(code)) throw new IllegalArgumentException("code");
        JsonObject data = new JsonObject();
        data.addProperty("commandId", commandId);
        data.addProperty("status", status);
        if (code != null && !code.isEmpty()) data.addProperty("code", code);
        return clientEnvelope("client.command_ack", data);
    }

    private static String clientEnvelope(String type, JsonObject data) {
        JsonObject root = new JsonObject();
        root.addProperty("v", VERSION);
        root.addProperty("type", type);
        root.add("data", data);
        return root.toString();
    }

    private static int requiredInt(JsonObject root, String key) {
        JsonElement value = root.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) throw new IllegalArgumentException(key);
        java.math.BigDecimal number = value.getAsBigDecimal();
        try { return number.intValueExact(); } catch (ArithmeticException invalid) { throw new IllegalArgumentException(key); }
    }

    private static String requiredString(JsonObject root, String key) {
        JsonElement value = root.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) throw new IllegalArgumentException(key);
        return value.getAsString();
    }

    private static boolean isUuid(String value) {
        try { UUID.fromString(value); return value.length() == 36; } catch (RuntimeException invalid) { return false; }
    }

    private static boolean isTimestamp(String value) {
        try { Instant.parse(value); return true; } catch (DateTimeParseException invalid) { return false; }
    }
}
