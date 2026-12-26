package com.libriumteam.speedruns_mod;

import net.fabricmc.api.ModInitializer;

import net.minecraft.resources.Identifier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class LibriumSpeedrunsMod implements ModInitializer {
	public static final String MOD_ID = "speedruns-mod";

	@Override
	public void onInitialize() {}
	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(MOD_ID, path);
	}
}
