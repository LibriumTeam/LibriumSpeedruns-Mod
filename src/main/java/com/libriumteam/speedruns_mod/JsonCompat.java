package com.libriumteam.speedruns_mod;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** Gson 2.8.0-compatible JSON helpers shared by legacy and current Minecraft runtimes. */
public final class JsonCompat {
    private JsonCompat() { }

    public static JsonElement parse(String raw) {
        return new JsonParser().parse(raw);
    }

    public static Set<String> keys(JsonObject object) {
        Set<String> keys = new LinkedHashSet<>();
        for (Map.Entry<String, JsonElement> entry : object.entrySet()) keys.add(entry.getKey());
        return keys;
    }

    public static JsonObject copy(JsonObject object) {
        return new JsonParser().parse(object.toString()).getAsJsonObject();
    }
}
