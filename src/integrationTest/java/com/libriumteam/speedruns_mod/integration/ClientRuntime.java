package com.libriumteam.speedruns_mod.integration;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;

/**
 * Runtime version evidence for real-client test profiles. This helper is test-only and is never
 * part of the release JAR.
 */
public final class ClientRuntime {
    private ClientRuntime() { }

    public static String minecraftVersion() { return modVersion("minecraft"); }
    public static String speedrunsModVersion() { return modVersion("speedruns-mod"); }
    public static String loaderVersion() { return modVersion("fabricloader"); }
    public static String fabricApiVersion() { return modVersion("fabric-api"); }
    public static String optionalModVersion(String id) {
        return FabricLoader.getInstance().getModContainer(id)
                .map(container -> container.getMetadata().getVersion().getFriendlyString())
                .orElse("");
    }
    public static String modVersion(String id) {
        return FabricLoader.getInstance().getModContainer(id)
                .map(container -> container.getMetadata().getVersion().getFriendlyString())
                .orElseThrow(() -> new IllegalStateException("Required mod is not loaded: " + id));
    }
    public static String expectedMinecraftVersion() { return expected("speedruns.test.expectedMinecraftVersion"); }
    public static String expectedLoaderVersion() { return expected("speedruns.test.expectedLoaderVersion"); }
    public static String expectedFabricApiVersion() { return expected("speedruns.test.expectedFabricApiVersion"); }
    public static String expectedModMenuVersion() { return expected("speedruns.test.expectedModMenuVersion"); }
    public static String expectedModVersion() { return expected("speedruns.test.expectedModVersion"); }
    public static int minimumJavaVersion() {
        String configured = System.getProperty("speedruns.test.minJava", "25").trim();
        try { return Integer.parseInt(configured); } catch (NumberFormatException invalid) { return 25; }
    }

    public static JsonObject snapshot() {
        JsonObject json = new JsonObject();
        json.addProperty("minecraftVersion", minecraftVersion());
        json.addProperty("expectedMinecraftVersion", expectedMinecraftVersion());
        json.addProperty("modVersion", speedrunsModVersion());
        json.addProperty("expectedModVersion", expectedModVersion());
        json.addProperty("fabricLoaderVersion", loaderVersion());
        json.addProperty("expectedLoaderVersion", expectedLoaderVersion());
        json.addProperty("fabricApiVersion", fabricApiVersion());
        json.addProperty("expectedFabricApiVersion", expectedFabricApiVersion());
        json.addProperty("modMenuLoaded", FabricLoader.getInstance().isModLoaded("modmenu"));
        json.addProperty("modMenuVersion", optionalModVersion("modmenu"));
        json.addProperty("expectedModMenuVersion", expectedModMenuVersion());
        json.addProperty("javaVersion", System.getProperty("java.version"));
        json.addProperty("minimumJavaVersion", minimumJavaVersion());
        json.addProperty("javaVendor", System.getProperty("java.vendor"));
        json.addProperty("javaVmName", System.getProperty("java.vm.name"));
        json.addProperty("pid", ProcessHandle.current().pid());
        json.addProperty("gameDir", FabricLoader.getInstance().getGameDir().getFileName().toString());
        return json;
    }

    public static void requireExpectedRuntime(boolean expectModMenu) {
        require(minecraftVersion().equals(expectedMinecraftVersion()),
                "loaded Minecraft version " + minecraftVersion() + " != expected " + expectedMinecraftVersion());
        require(loaderVersion().equals(expectedLoaderVersion()),
                "loaded Fabric Loader version " + loaderVersion() + " != expected " + expectedLoaderVersion());
        require(fabricApiVersion().equals(expectedFabricApiVersion()),
                "loaded Fabric API version " + fabricApiVersion() + " != expected " + expectedFabricApiVersion());
        int minimumJava = minimumJavaVersion();
        require(Runtime.version().feature() >= minimumJava,
                "Java " + minimumJava + "+ is required, running " + System.getProperty("java.version"));
        if (expectModMenu) {
            require(FabricLoader.getInstance().isModLoaded("modmenu"), "Mod Menu is not loaded in the Mod Menu profile");
            require(optionalModVersion("modmenu").equals(expectedModMenuVersion()),
                    "loaded Mod Menu version " + optionalModVersion("modmenu") + " != expected " + expectedModMenuVersion());
        } else {
            require(!FabricLoader.getInstance().isModLoaded("modmenu"), "Mod Menu must not be loaded in the no-Mod-Menu profile");
        }
    }

    public static void writeArtifact(String suite, Path artifactDirectory) {
        try {
            Files.createDirectories(artifactDirectory);
            Files.writeString(artifactDirectory.resolve("runtime-" + suite + ".json"),
                    new GsonBuilder().setPrettyPrinting().create().toJson(snapshot()), StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException failure) {
            System.err.println("Failed to write runtime metadata: " + failure);
        }
    }

    private static String expected(String key) {
        String value = System.getProperty(key, "");
        if (value.isBlank()) throw new IllegalStateException("Missing test expectation property: " + key);
        return value;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
