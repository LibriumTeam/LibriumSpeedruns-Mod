package com.libriumteam.speedruns_mod;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.UUID;

/**
 * Owns persistence of client settings. Parsing and validation stay in {@link LibriumConfig};
 * this class only decides what is safe to load and how a validated configuration is stored.
 */
public final class LibriumConfigStore {
    public record LoadResult(LibriumConfig config, String notice, boolean shouldSave) {}

    /** Small seam for deterministic persistence tests without relying on OS permission bits. */
    public interface Filesystem {
        boolean exists(Path path) throws IOException;
        String readString(Path path) throws IOException;
        void createDirectories(Path directory) throws IOException;
        void writeString(Path path, String value) throws IOException;
        void move(Path source, Path target) throws IOException;
        void deleteIfExists(Path path) throws IOException;
    }

    public static class NioFilesystem implements Filesystem {
        @Override public boolean exists(Path path) { return Files.exists(path); }
        @Override public String readString(Path path) throws IOException { return Files.readString(path, StandardCharsets.UTF_8); }
        @Override public void createDirectories(Path directory) throws IOException { Files.createDirectories(directory); }
        @Override public void writeString(Path path, String value) throws IOException { Files.writeString(path, value, StandardCharsets.UTF_8); }
        @Override public void move(Path source, Path target) throws IOException {
            try {
                Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
            }
        }
        @Override public void deleteIfExists(Path path) throws IOException { Files.deleteIfExists(path); }
    }

    private final Path file;
    private final Filesystem filesystem;

    public LibriumConfigStore(Path file) { this(file, new NioFilesystem()); }

    public LibriumConfigStore(Path file, Filesystem filesystem) {
        this.file = file;
        this.filesystem = filesystem;
    }

    public Path file() { return file; }

    public LoadResult load() {
        String rawSite = LibriumConfig.DEFAULT_SITE;
        String rawApi = LibriumConfig.DEFAULT_API;
        String rawRefresh = "";
        String rawTokenApi = "";
        final boolean exists;
        try {
            exists = filesystem.exists(file);
            if (exists) {
                JsonObject root = JsonParser.parseString(filesystem.readString(file)).getAsJsonObject();
                rawSite = string(root, "site", rawSite);
                rawApi = string(root, "api", rawApi);
                rawRefresh = string(root, "refreshToken", "");
                rawTokenApi = string(root, "tokenApi", "");
            }
        } catch (Exception malformed) {
            return new LoadResult(new LibriumConfig(null, null, null, null), "Ошибка чтения настроек", false);
        }

        final LibriumConfig config;
        try {
            config = new LibriumConfig(rawSite, rawApi, rawRefresh, rawTokenApi);
        } catch (IllegalArgumentException invalid) {
            return new LoadResult(new LibriumConfig(null, null, null, null), "Ошибка настроек: " + invalid.getMessage(), false);
        }
        boolean credentialsDropped = !rawRefresh.isEmpty() && config.refreshToken().isEmpty();
        boolean changed = !exists || !config.site().equals(rawSite) || !config.api().equals(rawApi)
                || !config.refreshToken().equals(rawRefresh) || !config.tokenApi().equals(rawTokenApi);
        String notice = credentialsDropped ? "Адрес API изменился. Привяжите аккаунт заново." : "";
        return new LoadResult(config, notice, changed);
    }

    /** Writes through a sibling temporary file so a crash cannot leave a half-written token. */
    public void save(LibriumConfig config) throws IOException {
        JsonObject object = new JsonObject();
        object.addProperty("site", config.site());
        object.addProperty("api", config.api());
        object.addProperty("refreshToken", config.refreshToken());
        if (!config.tokenApi().isEmpty()) object.addProperty("tokenApi", config.tokenApi());
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) filesystem.createDirectories(parent);
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp-" + UUID.randomUUID());
        boolean moved = false;
        try {
            filesystem.writeString(temporary, object.toString());
            filesystem.move(temporary, file);
            moved = true;
        } finally {
            if (!moved) {
                try { filesystem.deleteIfExists(temporary); } catch (IOException ignored) { }
            }
        }
    }

    private static String string(JsonObject object, String key, String fallback) {
        return object.has(key) && !object.get(key).isJsonNull() ? object.get(key).getAsString() : fallback;
    }
}
