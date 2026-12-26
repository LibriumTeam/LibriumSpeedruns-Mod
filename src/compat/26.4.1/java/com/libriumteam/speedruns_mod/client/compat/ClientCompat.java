package com.libriumteam.speedruns_mod.client.compat;

import java.net.URI;
import java.util.List;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import com.mojang.blaze3d.platform.InputConstants;

/** Thin Minecraft 26.4.1 client API shims; no game logic lives here. */
public final class ClientCompat {
    private ClientCompat() { }

    public static void openUri(URI uri) throws Exception { com.mojang.blaze3d.Blaze3D.openUri(uri); }
    public static void setScreen(Minecraft client, Screen screen) { client.gui.setScreen(screen); }
    public static Screen screen(Minecraft client) { return client.gui.screen(); }
    public static boolean hasOverlay(Minecraft client) { return client.gui.overlay() != null; }
    public static KeyMapping newKeyMapping(String name, int keyCode, KeyMapping.Category category) {
        return new KeyMapping(name, InputConstants.Type.KEYBOARD, keyCode, category);
    }
    public static KeyMapping registerKeyMapping(KeyMapping mapping) { return KeyMappingHelper.registerKeyMapping(mapping); }
    public static List<AbstractWidget> screenWidgets(Screen screen) { return Screens.getWidgets(screen); }
    public static void resetTitleTimes(Minecraft client) { client.gui.hud.resetTitleTimes(); }
    public static void setSubtitle(Minecraft client, Component text) { client.gui.hud.setSubtitle(text); }
    public static void setTitle(Minecraft client, Component text) { client.gui.hud.setTitle(text); }
    public static void sendSystemMessage(Minecraft client, Component text) { client.player.sendSystemMessage(text); }
    public static void drawPlayerFace(UiGraphics graphics, net.minecraft.world.entity.player.PlayerSkin skin, int x, int y, int size) {
        graphics.drawPlayerFace(skin, x, y, size);
    }
}
