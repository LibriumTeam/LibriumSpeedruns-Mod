package com.libriumteam.speedruns_mod.client.compat;

import java.net.URI;
import java.util.List;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import com.mojang.blaze3d.platform.InputConstants;

/** Thin Minecraft 1.21.11 client API shims; no game logic lives here. */
public final class ClientCompat {
    private ClientCompat() { }

    public static void openUri(URI uri) throws Exception { net.minecraft.util.Util.getPlatform().openUri(uri); }
    public static void setScreen(Minecraft client, Screen screen) { client.setScreen(screen); }
    public static Screen screen(Minecraft client) { return client.screen; }
    public static boolean hasOverlay(Minecraft client) { return client.getOverlay() != null; }
    public static KeyMapping newKeyMapping(String name, int keyCode, KeyMapping.Category category) {
        return new KeyMapping(name, InputConstants.Type.KEYSYM, keyCode, category);
    }
    public static KeyMapping registerKeyMapping(KeyMapping mapping) { return KeyBindingHelper.registerKeyBinding(mapping); }
    public static List<AbstractWidget> screenWidgets(Screen screen) { return Screens.getButtons(screen); }
    public static void resetTitleTimes(Minecraft client) { client.gui.resetTitleTimes(); }
    public static void setSubtitle(Minecraft client, Component text) { client.gui.setSubtitle(text); }
    public static void setTitle(Minecraft client, Component text) { client.gui.setTitle(text); }
    public static void sendSystemMessage(Minecraft client, Component text) { client.player.displayClientMessage(text, false); }
    public static void drawPlayerFace(UiGraphics graphics, net.minecraft.world.entity.player.PlayerSkin skin, int x, int y, int size) {
        graphics.drawPlayerFace(skin, x, y, size);
    }
}
