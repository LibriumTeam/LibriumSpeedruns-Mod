package com.libriumteam.speedruns_mod.integration;

import com.google.gson.JsonObject;
import com.libriumteam.speedruns_mod.JsonCompat;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Set;
import java.util.concurrent.CountDownLatch;

/**
 * Test-only pre-launch process for the second real Minecraft client (E2E-16).
 * Reads the preserved isolated refresh-only config, seeds the loopback fixture with exactly that
 * fixture refresh value, then serves the contract until the Gradle runner stops this process.
 * Token values are never written to logs, audit output or artifacts.
 */
public final class SeededLoopbackFixture {
    private static final Set<String> REFRESH_ONLY_KEYS = Set.of("site", "api", "refreshToken", "tokenApi");

    private SeededLoopbackFixture() { }

    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            System.err.println("Usage: SeededLoopbackFixture <config> <port> <readyFile>");
            System.exit(2);
            return;
        }
        final Path configPath = Paths.get(args[0]).toAbsolutePath();
        final int port = Integer.parseInt(args[1]);
        final Path readyFile = Paths.get(args[2]).toAbsolutePath();
        if (!Files.exists(configPath)) {
            System.err.println("Preserved isolated test config is missing");
            System.exit(3);
            return;
        }
        final JsonObject root;
        try {
            root = JsonCompat.parse(Files.readString(configPath, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (RuntimeException malformed) {
            System.err.println("Preserved isolated test config is not valid JSON");
            System.exit(3);
            return;
        }
        final String site = string(root, "site");
        final String api = string(root, "api");
        final String refresh = string(root, "refreshToken");
        final String tokenApi = string(root, "tokenApi");
        final String expectedSite = "http://127.0.0.1:" + port;
        final String expectedApi = expectedSite + "/speedruns";
        final boolean refreshOnly = !root.has("accessToken") && REFRESH_ONLY_KEYS.containsAll(JsonCompat.keys(root));
        final boolean loopback = expectedSite.equals(site) && expectedApi.equals(api);
        final boolean tokenApiBound = expectedApi.equals(tokenApi);
        if (!refreshOnly || !loopback || !tokenApiBound || refresh.isEmpty()) {
            System.err.println("Preserved test config rejected: refreshOnly=" + refreshOnly + " loopback=" + loopback
                    + " tokenApiBound=" + tokenApiBound + " refreshPresent=" + !refresh.isEmpty());
            System.exit(3);
            return;
        }

        final LocalLibriumBackend backend = new LocalLibriumBackend(20, port);
        backend.enableTestControl();
        backend.seedRefreshSession("TestRunner", refresh, refreshOnly, loopback, tokenApiBound, configPath);
        if (readyFile.getParent() != null) Files.createDirectories(readyFile.getParent());
        Files.writeString(readyFile, "ready", StandardCharsets.UTF_8);
        Runtime.getRuntime().addShutdownHook(new Thread(backend::close, "speedruns-seeded-fixture-shutdown"));
        new CountDownLatch(1).await();
    }

    private static String string(JsonObject object, String key) {
        return object.has(key) && object.get(key).isJsonPrimitive() ? object.get(key).getAsString() : "";
    }
}
