package com.libriumteam.speedruns_mod.standalone;

import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;

/** Small shared path helper so every safety check uses Fabric's actual runtime directories. */
final class FabricPaths {
    private FabricPaths() { }
    static Path gameDir() { return FabricLoader.getInstance().getGameDir().toAbsolutePath().normalize(); }
    static Path configDir() { return FabricLoader.getInstance().getConfigDir().toAbsolutePath().normalize(); }
    static Path configFile() { return configDir().resolve("librium-speedruns.json"); }
    static Path stateFile() { return configDir().resolve("librium-speedruns-state.json"); }
}
