package com.libriumteam.speedruns_mod.client.compat;

import com.mojang.blaze3d.platform.NativeImage;
import java.net.URI;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.SharedConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.FaviconTexture;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerStatusPinger;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;

/** Thin Minecraft 1.20.1 client API shims; no game logic lives here. */
public final class ClientCompat {
    public enum ServerPingState { PINGING, SUCCESSFUL, INCOMPATIBLE, UNREACHABLE }

    private static final Map<ServerData, ServerPingState> SERVER_STATES =
            Collections.synchronizedMap(new WeakHashMap<>());

    private ClientCompat() { }

    public static void openUri(URI uri) throws Exception { net.minecraft.Util.getPlatform().openUri(uri); }
    public static void setScreen(Minecraft client, Screen screen) { client.setScreen(screen); }
    public static Screen screen(Minecraft client) { return client.screen; }
    public static boolean hasOverlay(Minecraft client) { return client.getOverlay() != null; }

    public static KeyMapping registerOpenRunKey() {
        KeyMapping mapping = new KeyMapping("key.speedruns-mod.open_run", InputConstants.Type.KEYSYM, InputConstants.KEY_J,
                "key.category.speedruns-mod.controls");
        return KeyBindingHelper.registerKeyBinding(mapping);
    }

    public static List<AbstractWidget> screenWidgets(Screen screen) { return Screens.getButtons(screen); }
    public static int escapeKey() { return InputConstants.KEY_ESCAPE; }
    public static void resetTitleTimes(Minecraft client) { client.gui.resetTitleTimes(); }
    public static void setSubtitle(Minecraft client, Component text) { client.gui.setSubtitle(text); }
    public static void setTitle(Minecraft client, Component text) { client.gui.setTitle(text); }
    public static void sendSystemMessage(Minecraft client, Component text) { client.player.displayClientMessage(text, false); }

    public static void disconnectWorld(Minecraft client, Component reason) {
        if (client.getConnection() != null) client.getConnection().getConnection().disconnect(reason);
    }

    public static ServerData createServerData(String name, String address) {
        return new ServerData(name, address, false);
    }

    public static void startConnecting(Screen parent, Minecraft client, ServerAddress address, ServerData data) {
        ConnectScreen.startConnecting(parent, client, address, data, false);
    }

    public static void startConnecting(Screen parent, Minecraft client, String address, ServerData data) {
        startConnecting(parent, client, ServerAddress.parseString(address), data);
    }

    public static boolean isCurrentServer(Minecraft client, String expectedAddress) {
        ServerData current = client.getCurrentServer();
        if (current == null) return false;
        ServerAddress expected = ServerAddress.parseString(expectedAddress);
        ServerAddress joined = ServerAddress.parseString(current.ip);
        return expected.getHost().equalsIgnoreCase(joined.getHost()) && expected.getPort() == joined.getPort();
    }

    public static ClassLoader serverResolverClassLoader() {
        return net.minecraft.client.multiplayer.resolver.ServerNameResolver.class.getClassLoader();
    }

    public static void grabScreenshot(Minecraft client, java.io.File runDir, String fileName, java.util.function.Consumer<Component> callback) {
        net.minecraft.client.Screenshot.grab(runDir, fileName, client.getMainRenderTarget(), callback);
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

    public static Object createSkinLookup(Minecraft client) {
        return client.getSkinManager().getInsecureSkinLocation(client.getUser().getGameProfile());
    }

    public static void drawPlayerFace(UiGraphics graphics, Object skinLookup, int x, int y, int size) {
        if (skinLookup instanceof ResourceLocation skin) graphics.drawPlayerFace(skin, x, y, size);
    }

    public static void pingServer(ServerStatusPinger pinger, ServerData data, Runnable onSuccess, Runnable onDone) throws Exception {
        setServerState(data, ServerPingState.PINGING);
        data.pinged = true;
        data.ping = -2;
        data.motd = Component.empty();
        data.status = Component.empty();
        // 1.20.1 calls the callback only when the persisted favicon changes; successful ping
        // completion is observed through data.ping in pollServerPing and failures hit the UI timeout.
        pinger.pingServer(data, onSuccess);
    }

    public static int countInventoryItem(Player player, Item item) {
        int count = 0;
        var inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            var stack = inventory.getItem(slot);
            if (!stack.isEmpty() && stack.getItem() == item) count += stack.getCount();
        }
        return count;
    }

    public static void playUiSound(SoundManager manager, SoundEvent sound, float pitch) {
        manager.play(new SimpleSoundInstance(sound.getLocation(), SoundSource.MASTER, 0.25F, pitch,
                SoundInstance.createUnseededRandom(), false, 0, SoundInstance.Attenuation.NONE, 0.0, 0.0, 0.0, true));
    }

    public interface ServerIcon {
        void update(byte[] pngBytes);
        CompatId texture();
        void close();
    }

    public static byte[] serverIconBytes(ServerData data) { return data.getIconBytes(); }

    public static ServerIcon createServerIcon(Minecraft client, String address) {
        return new FaviconServerIcon(client, address);
    }

    public static boolean serverHasPlayersStatus(ServerData data) {
        return data.players != null;
    }

    public static net.minecraft.sounds.SoundEvent noticeSound() {
        return net.minecraft.sounds.SoundEvents.NOTE_BLOCK_PLING.value();
    }

    public static net.minecraft.sounds.SoundEvent finishSound() {
        return net.minecraft.sounds.SoundEvents.PLAYER_LEVELUP;
    }

    public static int pendingTasks(Minecraft client) { return client.getPendingTasksCount(); }

    private static final class FaviconServerIcon implements ServerIcon {
        private final FaviconTexture icon;

        private FaviconServerIcon(Minecraft client, String address) {
            this.icon = FaviconTexture.forServer(client.getTextureManager(), address);
        }

        @Override public void update(byte[] pngBytes) {
            if (pngBytes == null) { icon.clear(); return; }
            try { icon.upload(NativeImage.read(pngBytes)); }
            catch (Exception failure) { icon.clear(); }
        }

        @Override public CompatId texture() {
            return CompatId.fromNamespaceAndPath(icon.textureLocation().getNamespace(), icon.textureLocation().getPath());
        }

        @Override public void close() { icon.close(); }
    }}
