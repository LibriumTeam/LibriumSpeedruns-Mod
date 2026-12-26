package com.libriumteam.speedruns_mod.client.compat;

import com.mojang.authlib.GameProfile;
import com.mojang.authlib.minecraft.MinecraftProfileTexture;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.SharedConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerAddress;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerStatusPinger;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;

/** Thin Minecraft 1.16.5 client API shims; no game logic lives here. */
public final class ClientCompat {
    public enum ServerPingState { PINGING, SUCCESSFUL, INCOMPATIBLE, UNREACHABLE }

    private static final Map<ServerData, ServerPingState> SERVER_STATES =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static Component pendingTitle = CompatText.empty();
    private static Component pendingSubtitle = CompatText.empty();

    public interface ServerIcon {
        void update(byte[] pngBytes);
        CompatId texture();
        void close();
    }

    private ClientCompat() { }

    public static void openUri(URI uri) throws Exception { net.minecraft.Util.getPlatform().openUri(uri); }
    public static void setScreen(Minecraft client, Screen screen) { client.setScreen(screen); }
    public static Screen screen(Minecraft client) { return client.screen; }
    public static boolean hasOverlay(Minecraft client) { return client.overlay != null; }

    public static KeyMapping registerOpenRunKey() {
        KeyMapping mapping = new KeyMapping("key.speedruns-mod.open_run", InputConstants.Type.KEYSYM,
                org.lwjgl.glfw.GLFW.GLFW_KEY_J, "key.category.speedruns-mod.controls");
        return KeyBindingHelper.registerKeyBinding(mapping);
    }

    public static List<AbstractWidget> screenWidgets(Screen screen) { return Screens.getButtons(screen); }
    public static int escapeKey() { return org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE; }

    public static void resetTitleTimes(Minecraft client) {
        pendingTitle = CompatText.empty();
        pendingSubtitle = CompatText.empty();
        client.gui.resetTitleTimes();
    }

    public static void setSubtitle(Minecraft client, Component text) {
        pendingSubtitle = text == null ? CompatText.empty() : text;
        client.gui.setTitles(pendingTitle, pendingSubtitle, 10, 70, 20);
    }

    public static void setTitle(Minecraft client, Component text) {
        pendingTitle = text == null ? CompatText.empty() : text;
        client.gui.setTitles(pendingTitle, pendingSubtitle, 10, 70, 20);
    }

    public static void sendSystemMessage(Minecraft client, Component text) {
        client.player.displayClientMessage(text, false);
    }

    public static void disconnectWorld(Minecraft client, Component reason) {
        if (client.getConnection() != null) client.getConnection().getConnection().disconnect(reason);
    }

    public static ServerData createServerData(String name, String address) {
        return new ServerData(name, address, false);
    }

    public static void startConnecting(Screen parent, Minecraft client, String address, ServerData data) {
        client.setScreen(new ConnectScreen(parent, client, data));
    }

    public static boolean isCurrentServer(Minecraft client, String expectedAddress) {
        ServerData current = client.getCurrentServer();
        if (current == null) return false;
        ServerAddress expected = ServerAddress.parseString(expectedAddress);
        ServerAddress joined = ServerAddress.parseString(current.ip);
        return expected.getHost().equalsIgnoreCase(joined.getHost()) && expected.getPort() == joined.getPort();
    }

    public static ClassLoader serverResolverClassLoader() {
        return ServerAddress.class.getClassLoader();
    }

    public static void grabScreenshot(Minecraft client, java.io.File runDir, String fileName, Consumer<Component> callback) {
        net.minecraft.client.Screenshot.grab(runDir, fileName, client.getWindow().getWidth(), client.getWindow().getHeight(),
                client.getMainRenderTarget(), callback);
    }

    public static ServerPingState serverState(ServerData data) {
        return SERVER_STATES.getOrDefault(data, ServerPingState.PINGING);
    }

    public static void setServerState(ServerData data, ServerPingState state) {
        SERVER_STATES.put(data, state);
    }

    public static void pollServerPing(ServerData data) {
        if (serverState(data) == ServerPingState.PINGING && data.ping >= 0) {
            boolean compatible = data.protocol == SharedConstants.getProtocolVersion();
            setServerState(data, compatible ? ServerPingState.SUCCESSFUL : ServerPingState.INCOMPATIBLE);
        }
    }

    public static boolean serverHasPlayersStatus(ServerData data) {
        return data.playerList != null;
    }

    public static byte[] serverIconBytes(ServerData data) {
        String encoded = data.getIconB64();
        if (encoded == null || encoded.isEmpty()) return null;
        try { return Base64.getDecoder().decode(encoded); }
        catch (IllegalArgumentException invalid) { return null; }
    }

    public static ServerIcon createServerIcon(Minecraft client, String address) {
        return new DynamicServerIcon(client.getTextureManager());
    }

    public static Object createSkinLookup(Minecraft client) {
        GameProfile profile = client.getUser().getGameProfile();
        Map<MinecraftProfileTexture.Type, MinecraftProfileTexture> textures =
                client.getSkinManager().getInsecureSkinInformation(profile);
        if (textures != null && textures.containsKey(MinecraftProfileTexture.Type.SKIN)) {
            return client.getSkinManager().registerTexture(textures.get(MinecraftProfileTexture.Type.SKIN),
                    MinecraftProfileTexture.Type.SKIN);
        }
        return DefaultPlayerSkin.getDefaultSkin(profile.getId());
    }

    public static void drawPlayerFace(UiGraphics graphics, Object skinLookup, int x, int y, int size) {
        if (skinLookup instanceof ResourceLocation skin) graphics.drawPlayerFace(skin, x, y, size);
    }

    public static void pingServer(ServerStatusPinger pinger, ServerData data, Runnable onSuccess, Runnable onDone) throws Exception {
        setServerState(data, ServerPingState.PINGING);
        data.pinged = true;
        data.ping = -2;
        data.motd = CompatText.empty();
        data.status = CompatText.empty();
        pinger.pingServer(data, onSuccess);
    }

    public static int countInventoryItem(Player player, Item item) {
        int count = 0;
        var inventory = player.inventory;
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            var stack = inventory.getItem(slot);
            if (!stack.isEmpty() && stack.getItem() == item) count += stack.getCount();
        }
        return count;
    }

    public static void playUiSound(SoundManager manager, SoundEvent sound, float pitch) {
        manager.play(SimpleSoundInstance.forUI(sound, pitch));
    }

    public static SoundEvent noticeSound() { return SoundEvents.NOTE_BLOCK_PLING; }
    public static SoundEvent finishSound() { return SoundEvents.PLAYER_LEVELUP; }

    public static int pendingTasks(Minecraft client) { return -1; }

    private static final class DynamicServerIcon implements ServerIcon {
        private final TextureManager textures;
        private final ResourceLocation location = new ResourceLocation("speedruns-mod", "server_icon");
        private boolean registered;

        private DynamicServerIcon(TextureManager textures) { this.textures = textures; }

        @Override public void update(byte[] pngBytes) {
            if (registered) { textures.release(location); registered = false; }
            if (pngBytes == null || pngBytes.length == 0) return;
            try {
                NativeImage image = NativeImage.read(new ByteArrayInputStream(pngBytes));
                textures.register(location, new DynamicTexture(image));
                registered = true;
            } catch (Exception ignored) {
                if (registered) { textures.release(location); registered = false; }
            }
        }

        @Override public CompatId texture() {
            return registered ? CompatId.fromNamespaceAndPath(location.getNamespace(), location.getPath())
                    : CompatId.withDefaultNamespace("textures/misc/unknown_server.png");
        }

        @Override public void close() {
            if (registered) { textures.release(location); registered = false; }
        }
    }
}
