package com.libriumteam.speedruns_mod;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/** Versioned JSON envelopes shared with the LibriumHub realtime endpoint. */
public final class RealtimeProtocol {
    public static final int VERSION = 1;
    public static final int MAX_MESSAGE_CHARS = 8 * 1024;

    public record ServerEvent(int version, String type, String eventId, String timestamp, JsonObject data) {}

    private RealtimeProtocol() {}

    public static ServerEvent parseServer(String raw) {
        if (raw == null || raw.isBlank() || raw.length() > MAX_MESSAGE_CHARS) return null;
        try {
            JsonObject root = JsonParser.parseString(raw).getAsJsonObject();
            int version = requiredInt(root, "v");
            String type = requiredString(root, "type");
            String eventId = requiredString(root, "eventId");
            String timestamp = requiredString(root, "ts");
            JsonElement data = root.get("data");
            if (version != VERSION || type.isEmpty() || eventId.isEmpty() || timestamp.isEmpty() || data == null || !data.isJsonObject()) return null;
            return new ServerEvent(version, type, eventId, timestamp, data.getAsJsonObject());
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    public static String clientHello(String minecraftVersion, String modVersion, String deviceName) {
        JsonObject data = new JsonObject();
        data.addProperty("minecraftVersion", minecraftVersion);
        data.addProperty("modVersion", modVersion);
        data.addProperty("deviceName", deviceName);
        return clientEnvelope("client.hello", data);
    }

    public static String commandAck(String commandId, String status, String code) {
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
        return value.getAsInt();
    }

    private static String requiredString(JsonObject root, String key) {
        JsonElement value = root.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) throw new IllegalArgumentException(key);
        return value.getAsString();
    }
}
