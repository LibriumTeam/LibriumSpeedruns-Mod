package com.libriumteam.speedruns_mod.standalone;

import com.google.gson.JsonObject;
import com.libriumteam.speedruns_mod.JsonCompat;
import com.libriumteam.speedruns_mod.client.LibriumService;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;

/**
 * Fail-fast guard executed before any UI click. It proves that this client really runs in the
 * isolated loopback run directory prepared by Gradle, that no production URL/session is active
 * and that the temporary dedicated server is configured for loopback only.
 */
final class SafetyGuard {
    private SafetyGuard() { }

    static int apiPort() {
        String raw = requiredProperty("speedruns.test.apiPort");
        int port;
        try { port = Integer.parseInt(raw); }
        catch (NumberFormatException invalid) { throw new AssertionError("Invalid test API port: " + raw); }
        if (port < 1 || port > 65535) throw new AssertionError("Test API port out of range: " + port);
        return port;
    }

    static String expectedSite() { return "http://127.0.0.1:" + apiPort(); }
    static String expectedApi() { return expectedSite() + "/speedruns"; }

    static String serverAddress() {
        String value = requiredProperty("speedruns.test.serverAddress");
        if (!value.equals("127.0.0.1:25575")) {
            throw new AssertionError("Test server address is not the isolated loopback address: " + value);
        }
        return value;
    }

    static void verifyNoSession() throws Exception {
        verifySharedRunDirectory(false);
        verifyServerJarAndDirectory();
        verifyServiceAndConfig(false);
    }

    static void verifyMenuSession() throws Exception {
        verifySharedRunDirectory(true);
        verifyServiceAndConfig(true);
    }

    private static void verifySharedRunDirectory(boolean menu) throws Exception {
        Path expected = Paths.get(requiredProperty("speedruns.test.expectedGameDir")).toAbsolutePath().normalize();
        Path actual = FabricPaths.gameDir();
        if (!samePath(expected, actual)) {
            throw new AssertionError("Actual game directory differs from the isolated run directory: " + actual);
        }
        Path config = FabricPaths.configFile();
        if (!config.startsWith(actual.resolve("config")) || !Files.isRegularFile(config)) {
            throw new AssertionError("Loopback config is missing from the actual run directory: " + config);
        }
        String expectedSite = expectedSite();
        String expectedApi = expectedApi();
        JsonObject root;
        try {
            root = JsonCompat.parse(Files.readString(config, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (RuntimeException malformed) {
            throw new AssertionError("Isolated config is not valid JSON (values are not logged)");
        }
        Set<String> keys = JsonCompat.keys(root);
        Set<String> expectedKeys = menu ? Set.of("site", "api", "refreshToken", "tokenApi") : Set.of("site", "api", "refreshToken");
        if (!keys.equals(expectedKeys)) throw new AssertionError("Unexpected isolated config keys: " + keys);
        if (!expectedSite.equals(string(root, "site")) || !expectedApi.equals(string(root, "api"))) {
            throw new AssertionError("Config addresses are not the isolated loopback API");
        }
        if (root.has("accessToken")) throw new AssertionError("Isolated config must not contain an access token");
        String refresh = string(root, "refreshToken");
        if (menu) {
            if (refresh.isEmpty()) throw new AssertionError("Menu profile requires the preserved refresh-only session");
            if (!expectedApi.equals(string(root, "tokenApi"))) {
                throw new AssertionError("Preserved refresh token is not bound to the loopback API");
            }
        } else {
            if (!refresh.isEmpty()) throw new AssertionError("Initial isolated session must be empty");
            if (Files.exists(FabricPaths.stateFile())) throw new AssertionError("Initial isolated state file must not exist");
        }
    }

    private static void verifyServerJarAndDirectory() throws Exception {
        Path gameDir = FabricPaths.gameDir();
        Path serverDir = gameDir.resolve("server").normalize();
        Path eula = serverDir.resolve("eula.txt");
        if (!Files.isRegularFile(eula) || !Files.readString(eula, StandardCharsets.UTF_8).contains("eula=true")) {
            throw new AssertionError("Isolated server EULA file is missing");
        }
        Properties properties = new Properties();
        Path serverProperties = serverDir.resolve("server.properties");
        if (!Files.isRegularFile(serverProperties)) throw new AssertionError("Isolated server.properties is missing");
        try (InputStream input = Files.newInputStream(serverProperties)) { properties.load(input); }
        if (!"127.0.0.1".equals(properties.getProperty("server-ip"))
                || !"25575".equals(properties.getProperty("server-port"))
                || !"false".equals(properties.getProperty("online-mode"))) {
            throw new AssertionError("Dedicated server is not configured for isolated loopback");
        }
        Path serverJar = Paths.get(requiredProperty("speedruns.test.serverJar")).toAbsolutePath().normalize();
        long expectedSize = expectedServerSize();
        String expectedSha1 = expectedServerSha1();
        if (!Files.isRegularFile(serverJar) || Files.size(serverJar) != expectedSize) {
            throw new AssertionError("Verified official server JAR is missing or has wrong size: " + serverJar);
        }
        String sha1 = sha1(serverJar);
        if (!expectedSha1.equalsIgnoreCase(sha1)) {
            throw new AssertionError("Official server JAR SHA-1 mismatch: " + sha1);
        }
    }

    private static String expectedServerSha1() {
        String value = requiredProperty("speedruns.test.expectedServerSha1").toLowerCase(Locale.ROOT);
        if (!value.matches("[0-9a-f]{40}")) throw new AssertionError("Invalid expected server SHA-1 property");
        return value;
    }

    private static long expectedServerSize() {
        String raw = requiredProperty("speedruns.test.expectedServerSize");
        try {
            long value = Long.parseLong(raw);
            if (value <= 0) throw new NumberFormatException("non-positive");
            return value;
        } catch (NumberFormatException invalid) {
            throw new AssertionError("Invalid expected server size property: " + raw);
        }
    }

    private static void verifyServiceAndConfig(boolean menu) throws Exception {
        LibriumService service = LibriumService.INSTANCE;
        String expectedSite = expectedSite();
        String expectedApi = expectedApi();
        if (!expectedSite.equals(service.site) || !expectedApi.equals(service.api)) {
            throw new AssertionError("Effective LibriumService URLs are not the isolated loopback API");
        }
        Object tokenApi = ClientHarness.readField(service, "tokenApi");
        String tokenValue = tokenApi == null ? "" : tokenApi.toString();
        if (menu) {
            if (!expectedApi.equals(tokenValue)) throw new AssertionError("Effective tokenApi is not bound to the loopback API");
            if (!service.hasStoredSession()) throw new AssertionError("Menu profile did not load the preserved refresh-only session");
        } else {
            if (!tokenValue.isEmpty()) throw new AssertionError("Initial tokenApi must be empty");
            if (service.hasStoredSession()) throw new AssertionError("Initial session must be empty");
        }
        URI api = URI.create(service.api);
        if (!"http".equalsIgnoreCase(api.getScheme()) || !"127.0.0.1".equals(api.getHost())) {
            throw new AssertionError("Effective API URI is not loopback HTTP");
        }
    }

    private static String requiredProperty(String key) {
        String value = System.getProperty(key, "").trim();
        if (value.isEmpty()) throw new AssertionError("Missing test configuration property: " + key);
        return value;
    }

    private static String string(JsonObject object, String key) {
        return object.has(key) && object.get(key).isJsonPrimitive() ? object.get(key).getAsString() : "";
    }

    private static boolean samePath(Path left, Path right) {
        Path a = left.toAbsolutePath().normalize();
        Path b = right.toAbsolutePath().normalize();
        try {
            if (Files.exists(a) && Files.exists(b)) return Files.isSameFile(a, b);
        } catch (IOException ignored) { }
        return a.equals(b);
    }

    static String sha1(Path file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-1");
        try (InputStream input = Files.newInputStream(file)) {
            byte[] buffer = new byte[65536];
            int read;
            while ((read = input.read(buffer)) != -1) digest.update(buffer, 0, read);
        }
        StringBuilder hex = new StringBuilder();
        for (byte value : digest.digest()) hex.append(String.format("%02x", value));
        return hex.toString();
    }
}
