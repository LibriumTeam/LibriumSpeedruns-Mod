package com.libriumteam.speedruns_mod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class LibriumConfigTest {
    @TempDir Path directory;

    @Test @Tag("CFG-01") @DisplayName("CFG-01 creation with defaults")
    void createsDefaults() {
        var defaults = new LibriumConfig(null, null, null, null);
        assertEquals("https://libriumhub.com", defaults.site());
        assertEquals("https://libriumhub.com/api/speedruns", defaults.api());
        assertEquals("", defaults.refreshToken());
        assertEquals("", defaults.tokenApi());
        var loaded = new LibriumConfigStore(directory.resolve("config.json")).load();
        assertEquals(defaults, loaded.config());
        assertEquals("", loaded.notice());
        assertTrue(loaded.shouldSave(), "a missing configuration is created on first use");
        assertFalse(Files.exists(directory.resolve("config.json")), "load is read-only");
    }

    @Test @Tag("CFG-02") @DisplayName("CFG-02 existing configuration is loaded")
    void loadsExisting() throws IOException {
        Path file = directory.resolve("config.json");
        String api = "http://127.0.0.1:4101/speedruns";
        Files.writeString(file, "{\"site\":\"http://localhost:4100\",\"api\":\"" + api
                + "\",\"refreshToken\":\"refresh-1\",\"tokenApi\":\"" + api + "\"}");
        var loaded = new LibriumConfigStore(file).load();
        assertEquals("http://localhost:4100", loaded.config().site());
        assertEquals(api, loaded.config().api());
        assertEquals("refresh-1", loaded.config().refreshToken());
        assertEquals(api, loaded.config().tokenApi());
        assertFalse(loaded.shouldSave());
        assertEquals("", loaded.notice());
    }

    @Test @Tag("CFG-03") @DisplayName("CFG-03 an explicitly selected local API is persisted")
    void savesExplicitLocalApi() throws IOException {
        Path file = directory.resolve("nested/config.json");
        var store = new LibriumConfigStore(file);
        var local = new LibriumConfig(" http://localhost:4003/ ", " http://localhost:4001/speedruns/ ", "", "");
        store.save(local);
        var loaded = store.load();
        assertEquals("http://localhost:4003", loaded.config().site());
        assertEquals("http://localhost:4001/speedruns", loaded.config().api());
        assertTrue(Files.readString(file).contains("http://localhost:4001/speedruns"));
    }

    @Test @Tag("CFG-04") @DisplayName("CFG-04 addresses and trailing slashes are normalized")
    void normalizesAddresses() {
        var config = new LibriumConfig("  http://localhost:4003///  ", "  http://localhost:4001/speedruns///  ", "", "");
        assertEquals("http://localhost:4003", config.site());
        assertEquals("http://localhost:4001/speedruns", config.api());
        var root = new LibriumConfig("https://example.test/", "https://example.test/", "", "");
        assertEquals("https://example.test", root.site());
        assertEquals("https://example.test", root.api());
    }

    @Test @Tag("CFG-05") @DisplayName("CFG-05 legacy production and dev API paths are migrated")
    void migratesLegacyApis() {
        var production = new LibriumConfig("https://libriumhub.com", "https://libriumhub.com/speedruns", "token", "https://libriumhub.com/speedruns");
        assertEquals("https://libriumhub.com/api/speedruns", production.api());
        assertEquals("", production.refreshToken(), "token from a migrated API owner must not be sent");
        var dev = new LibriumConfig("https://devp.libriumhub.com", "https://devp.libriumhub.com/speedruns/", "", "");
        assertEquals("https://devp.libriumhub.com/api/speedruns", dev.api());
        var custom = new LibriumConfig("https://example.test", "https://example.test/speedruns", "", "");
        assertEquals("https://example.test/speedruns", custom.api(), "a custom path must not be rewritten");
    }

    @ParameterizedTest(name = "CFG-06 rejects malformed address: {0}") @ValueSource(strings = {
        "not a url", "https://", "https:///missing-host", "https://user:pass@example.test", "https://example.test/path?x=1",
        "https://example.test/path#fragment", "http://exa mple.test", "://broken"
    }) @Tag("CFG-06") @DisplayName("CFG-06 malformed URLs are rejected")
    void rejectsMalformed(String invalid) {
        assertThrows(IllegalArgumentException.class, () -> new LibriumConfig(invalid, null, null, null));
        assertThrows(IllegalArgumentException.class, () -> new LibriumConfig(null, invalid, null, null));
    }

    @ParameterizedTest(name = "CFG-07 rejects scheme: {0}") @ValueSource(strings = {"ftp://example.test", "file:///tmp/api", "ws://localhost:1", "javascript:alert(1)", "libriumhub.com"})
    @Tag("CFG-07") @DisplayName("CFG-07 non-HTTP schemes are rejected")
    void rejectsSchemes(String invalid) {
        assertThrows(IllegalArgumentException.class, () -> new LibriumConfig(null, invalid, "", ""));
    }

    @Test @Tag("CFG-08") @DisplayName("CFG-08 corrupt JSON yields safe defaults and is not overwritten")
    void handlesCorruptJson() throws IOException {
        Path file = directory.resolve("config.json");
        String corrupt = "{not json";
        Files.writeString(file, corrupt);
        var store = new LibriumConfigStore(file);
        var result = store.load();
        assertEquals("Ошибка чтения настроек", result.notice());
        assertEquals(LibriumConfig.DEFAULT_API, result.config().api());
        assertEquals("", result.config().refreshToken());
        assertFalse(result.shouldSave());
        assertEquals(corrupt, Files.readString(file));
        Files.writeString(file, "[]");
        assertEquals("Ошибка чтения настроек", store.load().notice(), "valid JSON of the wrong type is corrupt too");
    }

    @Test @Tag("CFG-09") @DisplayName("CFG-09 token survives when API is unchanged")
    void keepsTokenForUnchangedApi() {
        String api = "https://libriumhub.com/api/speedruns";
        var config = new LibriumConfig("https://libriumhub.com", api, "token", api);
        assertEquals("token", config.refreshToken());
        assertEquals(api, config.tokenApi());
        var siteChanged = new LibriumConfig("http://localhost:4003", api, "token", api);
        assertEquals("token", siteChanged.refreshToken(), "site does not own the session");
        var trailing = new LibriumConfig("http://localhost:4003", api + "///", "token", api);
        assertEquals("token", trailing.refreshToken(), "normalization must not look like an API change");
    }

    @Test @Tag("CFG-10") @DisplayName("CFG-10 changing API clears token ownership")
    void clearsTokenForChangedApi() {
        String oldApi = "https://libriumhub.com/api/speedruns";
        var moved = new LibriumConfig("https://libriumhub.com", "http://127.0.0.1:4001/speedruns", "token", oldApi);
        assertEquals("", moved.refreshToken());
        assertEquals("", moved.tokenApi());
        var unbound = new LibriumConfig(null, null, "token", "");
        assertEquals("", unbound.refreshToken(), "a legacy token with no owner is discarded");
    }

    @Test @Tag("CFG-11") @DisplayName("CFG-11 saved settings survive a new store instance")
    void persistsBetweenInstances() throws IOException {
        Path file = directory.resolve("config.json");
        String api = "http://127.0.0.1:4011/speedruns";
        new LibriumConfigStore(file).save(new LibriumConfig("http://127.0.0.1:4010", api, "refresh-secret", api));
        var loaded = new LibriumConfigStore(file).load();
        assertEquals("http://127.0.0.1:4010", loaded.config().site());
        assertEquals(api, loaded.config().api());
        assertEquals("refresh-secret", loaded.config().refreshToken());
        assertFalse(loaded.shouldSave());
        try (var entries = Files.list(directory)) {
            assertEquals(List.of(file), entries.collect(java.util.stream.Collectors.toList()), "atomic save must not leave temporary files");
        }
    }

    @Test @Tag("CFG-12") @DisplayName("CFG-12 write failures are reported and do not destroy the previous file")
    void handlesWriteFailure() throws IOException {
        Path file = directory.resolve("config.json");
        String original = "{\"site\":\"http://localhost:1\",\"api\":\"http://localhost:1/api\",\"refreshToken\":\"old\",\"tokenApi\":\"http://localhost:1/api\"}";
        Files.writeString(file, original);
        class ReadOnly extends LibriumConfigStore.NioFilesystem {
            int writes;
            @Override public void writeString(Path path, String value) throws IOException { writes++; throw new AccessDeniedException(path.toString()); }
        }
        var filesystem = new ReadOnly();
        var store = new LibriumConfigStore(file, filesystem);
        assertThrows(IOException.class, () -> store.save(new LibriumConfig("http://localhost:2", "http://localhost:2/api", "new", "http://localhost:2/api")));
        assertEquals(1, filesystem.writes);
        assertEquals(original, Files.readString(file));
        assertEquals("old", store.load().config().refreshToken());
        try (var entries = Files.list(directory)) { assertEquals(List.of(file), entries.collect(java.util.stream.Collectors.toList())); }
    }
}
