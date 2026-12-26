package com.libriumteam.speedruns_mod.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.libriumteam.speedruns_mod.RealtimeBackoff;
import com.libriumteam.speedruns_mod.RealtimeDeduplicator;
import com.libriumteam.speedruns_mod.RealtimeProtocol;
import com.libriumteam.speedruns_mod.RealtimeState;
import com.libriumteam.speedruns_mod.RealtimeUiPolicy;
import com.libriumteam.speedruns_mod.RunData;
import com.libriumteam.speedruns_mod.RunStateOwner;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/** One process-wide realtime transport shared by every Minecraft screen. */
public final class LibriumRealtime {
    public static final LibriumRealtime INSTANCE = new LibriumRealtime();
    private static final String STATE_FILE = "librium-speedruns-state.json";
    private static final long HUD_DURATION_MILLIS = 8_000L;

    private final LibriumService service = LibriumService.INSTANCE;
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(10)).build();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> daemon(r, "librium-realtime-timer"));
    private final ExecutorService network = Executors.newFixedThreadPool(2, r -> daemon(r, "librium-realtime-net"));
    private final RealtimeDeduplicator deduplicator = new RealtimeDeduplicator(256);
    private final AtomicLong syncSerial = new AtomicLong();
    private final Path stateFile = FabricLoader.getInstance().getConfigDir().resolve(STATE_FILE);
    private final Object connectionLock = new Object();
    private final Object seenLock = new Object();

    private volatile RealtimeState state = RealtimeState.DISCONNECTED;
    private volatile String detail = "";
    private volatile WebSocket socket;
    private volatile long lastSyncAt;
    private volatile boolean manualStop, terminal;
    private volatile boolean unread, pendingHudNotice;
    private volatile String hudText = "";
    private volatile long hudUntil;
    private volatile long generation;
    private ScheduledFuture<?> reconnectFuture;
    private int reconnectAttempts;
    private boolean forceRefreshNext;
    private boolean everConnected;
    private KeyMapping openKey;
    private String lastNotifiedRunId = "";
    private long lastNotifiedRevision = -1;

    private LibriumRealtime() {
        loadSeenState();
    }

    private static Thread daemon(Runnable runnable, String name) {
        Thread thread = new Thread(runnable, name);
        thread.setDaemon(true);
        return thread;
    }

    public void start() {
        if (openKey == null) {
            KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("speedruns-mod", "controls"));
            openKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.speedruns-mod.open_run", InputConstants.Type.KEYBOARD, InputConstants.KEY_J, category));
        }
        manualStop = false;
        if (service.hasStoredSession()) scheduleConnect(0L, false);
    }

    public RealtimeState state() { return state; }
    public String stateMessage() { return detail.isEmpty() ? state.message() : detail; }
    public String stateAction() { return state.action(); }
    public long lastSyncAt() { return lastSyncAt; }
    public boolean hasUnread() { return unread; }

    public void onAuthenticated() {
        synchronized (connectionLock) {
            manualStop = false; terminal = false; everConnected = false; reconnectAttempts = 0; forceRefreshNext = false;
            cancelReconnectLocked();
        }
        scheduleConnect(0L, false);
    }

    public void onLoggedOut() {
        synchronized (connectionLock) {
            manualStop = true; terminal = false; generation++; syncSerial.incrementAndGet(); cancelReconnectLocked();
            WebSocket current = socket; socket = null; if (current != null) current.abort();
            state = RealtimeState.DISCONNECTED; detail = "Вы вышли из аккаунта"; unread = false; pendingHudNotice = false; hudUntil = 0;
        }
    }

    public void resumeAfterSuperseded() {
        synchronized (connectionLock) {
            if (state != RealtimeState.SESSION_SUPERSEDED || manualStop) return;
            terminal = false; reconnectAttempts = 0; forceRefreshNext = false; cancelReconnectLocked();
        }
        scheduleConnect(0L, false);
    }

    public void retry() {
        boolean syncOnly;
        synchronized (connectionLock) {
            if (manualStop) return;
            syncOnly = state == RealtimeState.SYNC_FAILED;
            if (syncOnly) { state = RealtimeState.CONNECTED; detail = state.message(); }
            else if (state.canRetry()) { terminal = false; reconnectAttempts = 0; cancelReconnectLocked(); }
            else return;
        }
        if (syncOnly) scheduleSync(); else scheduleConnect(0L, forceRefreshNext);
    }

    public void tick(Minecraft client) {
        if (openKey != null) {
            while (openKey.consumeClick()) {
                if (!service.runId().isEmpty() && !(client.gui.screen() instanceof RunScreen)) {
                    unread = false; pendingHudNotice = false;
                    client.gui.setScreen(new RunScreen(client.gui.screen()));
                }
            }
        }
        if (client.gui.screen() instanceof RunScreen) unread = false;
        if (client.gui.screen() == null && pendingHudNotice) {
            pendingHudNotice = false; unread = true;
            showHud("LibriumHub: новое испытание — нажмите J");
        }
        if (!manualStop && !terminal && state == RealtimeState.DISCONNECTED && socket == null && reconnectIdle() && service.hasStoredSession()) {
            scheduleConnect(0L, forceRefreshNext);
        }
    }

    public void renderHud(GuiGraphicsExtractor graphics, Font font) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.level == null || client.gui.screen() != null) return;
        long now = System.currentTimeMillis();
        if (now < hudUntil && !hudText.isEmpty()) {
            int maxWidth = Math.min(270, Math.max(150, graphics.guiWidth() - 24));
            var lines = font.split(Component.literal(hudText), maxWidth - 18);
            int height = 30 + Math.min(lines.size(), 3) * 10;
            int left = Math.max(6, graphics.guiWidth() - maxWidth - 6);
            graphics.fill(left, 6, left + maxWidth, 6 + height, 0xb0000000);
            graphics.text(font, "LibriumHub", left + 7, 10, 0xffffdd66, true);
            for (int i = 0; i < Math.min(lines.size(), 3); i++) graphics.text(font, lines.get(i), left + 7, 22 + i * 10, 0xffffffff, true);
        } else if (unread) {
            int width = Math.min(150, graphics.guiWidth() - 12);
            int left = graphics.guiWidth() - width - 6;
            graphics.fill(left, 6, left + width, 24, 0xb0000000);
            graphics.text(font, "J • новое задание", left + 8, 11, 0xffffdd66, true);
        }
    }

    private boolean reconnectIdle() {
        synchronized (connectionLock) { return reconnectFuture == null || reconnectFuture.isDone(); }
    }

    private void scheduleConnect(long delayMillis, boolean forceRefresh) {
        synchronized (connectionLock) {
            if (manualStop || terminal) return;
            if (reconnectFuture != null && !reconnectFuture.isDone()) return;
            long myGeneration = ++generation;
            forceRefreshNext = forceRefresh;
            state = delayMillis > 0 ? RealtimeState.RECONNECTING : RealtimeState.CONNECTING;
            detail = state.message();
            reconnectFuture = scheduler.schedule(() -> openSocket(myGeneration, forceRefresh), Math.max(0L, delayMillis), TimeUnit.MILLISECONDS);
        }
    }

    private void openSocket(long myGeneration, boolean forceRefresh) {
        synchronized (connectionLock) {
            if (myGeneration != generation || manualStop || terminal) return;
            state = RealtimeState.CONNECTING;
            detail = state.message();
        }
        LibriumService.RealtimeCredentials credentials;
        try {
            credentials = service.realtimeCredentials(forceRefresh);
        } catch (LibriumService.RemoteApiException error) {
            synchronized (connectionLock) { if (myGeneration != generation) return; }
            if (!error.sessionExpired()) {
                connectionFailed(myGeneration, error, forceRefresh);
                return;
            }
            boolean revoked = "REVOKED".equals(error.code);
            terminate(revoked ? RealtimeState.DEVICE_REVOKED : RealtimeState.AUTH_EXPIRED, revoked ? RealtimeState.DEVICE_REVOKED.message() : RealtimeState.AUTH_EXPIRED.message(), true);
            return;
        } catch (Exception error) {
            connectionFailed(myGeneration, error, forceRefresh);
            return;
        }
        synchronized (connectionLock) { if (myGeneration != generation || manualStop || terminal) return; }
        SocketListener listener = new SocketListener(myGeneration);
        CompletableFuture<WebSocket> future = http.newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + credentials.accessToken())
                .buildAsync(URI.create(credentials.url()), listener);
        future.whenComplete((webSocket, error) -> { if (error != null) connectionFailed(myGeneration, error, forceRefresh); });
    }

    private void connectionFailed(long myGeneration, Throwable error, boolean alreadyRefreshed) {
        synchronized (connectionLock) { if (myGeneration != generation || manualStop || terminal) return; }
        Throwable cause = error;
        while (cause != null && !(cause instanceof WebSocketHandshakeException) && cause.getCause() != null) cause = cause.getCause();
        if (cause instanceof WebSocketHandshakeException handshake) {
            int status = handshake.getResponse().statusCode();
            if (status == 401 && !alreadyRefreshed) { scheduleReconnect(0L, true); return; }
            if (status == 401) { terminate(RealtimeState.AUTH_EXPIRED, RealtimeState.AUTH_EXPIRED.message(), true); return; }
            RealtimeState fallback = RealtimeState.handshakeFallback(status);
            if (fallback != null) { terminate(fallback, fallback.message(), false); return; }
        }
        synchronized (connectionLock) { reconnectAttempts++; }
        long delay = RealtimeBackoff.delayMillis(reconnectAttempts, ThreadLocalRandom.current().nextDouble());
        scheduleReconnect(delay, forceRefreshNext);
    }

    private void scheduleReconnect(long delayMillis, boolean forceRefresh) {
        synchronized (connectionLock) {
            if (manualStop || terminal) return;
            cancelReconnectLocked();
            long myGeneration = ++generation;
            forceRefreshNext = forceRefresh;
            state = everConnected ? RealtimeState.RECONNECTING : RealtimeState.DISCONNECTED;
            detail = state.message();
            reconnectFuture = scheduler.schedule(() -> openSocket(myGeneration, forceRefresh), Math.max(0L, delayMillis), TimeUnit.MILLISECONDS);
        }
    }

    private void cancelReconnectLocked() {
        if (reconnectFuture != null) { reconnectFuture.cancel(false); reconnectFuture = null; }
    }

    private void terminate(RealtimeState next, String message, boolean clearSession) {
        synchronized (connectionLock) {
            terminal = true; generation++; syncSerial.incrementAndGet(); cancelReconnectLocked();
            WebSocket current = socket; socket = null; if (current != null) current.abort();
            state = next; detail = message;
        }
        if (clearSession) service.clearLocalSession(message);
    }

    private void markConnected() {
        synchronized (connectionLock) {
            everConnected = true; reconnectAttempts = 0; terminal = false; state = RealtimeState.CONNECTED; detail = state.message(); forceRefreshNext = false;
        }
    }

    private void sendJson(String payload) {
        WebSocket current = socket;
        if (current == null || current.isOutputClosed()) return;
        synchronized (current) { current.sendText(payload, true); }
    }

    private void sendCommandAck(String commandId, String status, String code) {
        sendJson(RealtimeProtocol.commandAck(commandId, status, code));
    }

    private void handleEvent(RealtimeProtocol.ServerEvent event) {
        if (!deduplicator.accept(event.eventId())) return;
        switch (event.type()) {
            case "connection.ready" -> { markConnected(); scheduleSync(); }
            case "run.changed", "run.cancelled" -> scheduleSync();
            case "client.open_run" -> {
                String commandId = string(event.data(), "commandId"), runId = string(event.data(), "runId");
                if (commandId.isEmpty() || runId.isEmpty()) return;
                long commandGeneration = generation;
                network.submit(() -> refreshBeforeCommand(commandId, runId, commandGeneration));
            }
            case "connection.superseded" -> terminate(RealtimeState.SESSION_SUPERSEDED, RealtimeState.SESSION_SUPERSEDED.message(), false);
            case "connection.revoked" -> {
                String reason = string(event.data(), "reason");
                if ("access_expired".equals(reason)) scheduleReconnect(250L, true);
                else terminate(RealtimeState.DEVICE_REVOKED, RealtimeState.DEVICE_REVOKED.message(), true);
            }
            default -> { /* newer optional events are ignored safely */ }
        }
    }

    private void scheduleSync() {
        long serial = syncSerial.incrementAndGet();
        network.submit(() -> {
            try {
                LibriumService.RealtimeFetch fetch = service.fetchRealtimeRun();
                if (serial != syncSerial.get()) return;
                lastSyncAt = System.currentTimeMillis();
                Minecraft.getInstance().execute(() -> { if (serial == syncSerial.get()) applySyncedFetch(fetch); });
            } catch (LibriumService.RemoteApiException error) {
                if (serial != syncSerial.get()) return;
                if (error.sessionExpired()) {
                    boolean revoked = "REVOKED".equals(error.code);
                    terminate(revoked ? RealtimeState.DEVICE_REVOKED : RealtimeState.AUTH_EXPIRED, revoked ? RealtimeState.DEVICE_REVOKED.message() : RealtimeState.AUTH_EXPIRED.message(), true);
                } else syncFailed();
            } catch (Exception error) {
                if (serial == syncSerial.get()) syncFailed();
            }
        });
    }

    private void syncFailed() {
        synchronized (connectionLock) {
            if (terminal || manualStop) return;
            state = RealtimeState.SYNC_FAILED;
            detail = RealtimeState.SYNC_FAILED.message();
        }
    }

    private void applySyncedFetch(LibriumService.RealtimeFetch fetch) {
        RunStateOwner.ApplyResult result = service.applyRealtimeFetch(fetch);
        if (result == RunStateOwner.ApplyResult.STALE_SESSION) return;
        boolean applied = result == RunStateOwner.ApplyResult.APPLIED || result == RunStateOwner.ApplyResult.CONFIRMED_START || result == RunStateOwner.ApplyResult.UNCHANGED;
        synchronized (connectionLock) { if (!terminal && socket != null) state = RealtimeState.CONNECTED; }
        if (!applied || fetch.empty() || fetch.run() == null) return;
        RunData run = fetch.run();
        boolean unseen;
        synchronized (seenLock) {
            unseen = RealtimeDeduplicator.revisionIsNew(lastNotifiedRunId, lastNotifiedRevision, run.runId(), run.revision());
            if (unseen) { lastNotifiedRunId = run.runId(); lastNotifiedRevision = run.revision(); saveSeenState(); }
        }
        if (!unseen) return;
        Minecraft client = Minecraft.getInstance();
        RunStateOwner.Snapshot snapshot = service.runSnapshot();
        RealtimeUiPolicy.AssignmentReaction reaction = RealtimeUiPolicy.onAssignment(screenContext(client),
                snapshot.locallyActive() || snapshot.startPending() || snapshot.resetPending() || snapshot.finishPending());
        switch (reaction) {
            case OPEN_RUN_SCREEN -> { unread = false; pendingHudNotice = false; client.gui.setScreen(new RunScreen(client.gui.screen())); }
            case UPDATE_IN_PLACE -> unread = false;
            case HUD_NOTIFICATION -> { unread = true; showHud("LibriumHub: новое испытание — «" + snapshot.targetName() + "». Нажмите J"); playNoticeSound(client); }
            case STORE_ONLY -> { unread = true; pendingHudNotice = true; }
        }
    }

    private void refreshBeforeCommand(String commandId, String runId, long commandGeneration) {
        try {
            LibriumService.RealtimeFetch fetch = service.fetchRealtimeRun();
            Minecraft.getInstance().execute(() -> {
                if (generation != commandGeneration) return;
                RunStateOwner.ApplyResult result = service.applyRealtimeFetch(fetch);
                if (result == RunStateOwner.ApplyResult.STALE_SESSION) { sendCommandAck(commandId, "rejected", "SYNC_FAILED"); return; }
                completeOpenCommand(commandId, runId);
            });
        } catch (Exception error) {
            if (generation == commandGeneration) sendCommandAck(commandId, "rejected", "SYNC_FAILED");
        }
    }

    private void completeOpenCommand(String commandId, String runId) {
        RunStateOwner.Snapshot snapshot = service.runSnapshot();
        boolean hasRun = snapshot.hasRun() && snapshot.runId().equals(runId) && ("issued".equals(snapshot.status()) || "running".equals(snapshot.status()));
        Minecraft client = Minecraft.getInstance();
        RealtimeUiPolicy.CommandReaction reaction = RealtimeUiPolicy.onOpenCommand(screenContext(client), hasRun);
        if (reaction == RealtimeUiPolicy.CommandReaction.REJECT) { sendCommandAck(commandId, "rejected", "RUN_NOT_CURRENT"); return; }
        if (reaction == RealtimeUiPolicy.CommandReaction.OPEN_RUN_SCREEN) {
            unread = false; pendingHudNotice = false;
            if (!(client.gui.screen() instanceof RunScreen)) client.gui.setScreen(new RunScreen(client.gui.screen()));
            sendCommandAck(commandId, "opened", null);
        } else {
            unread = true;
            showHud("С сайта: открыть испытание — нажмите J"); playNoticeSound(client);
            sendCommandAck(commandId, "notified", null);
        }
    }

    private static RealtimeUiPolicy.ScreenContext screenContext(Minecraft client) {
        Screen screen = client.gui.screen();
        if (screen == null) return RealtimeUiPolicy.ScreenContext.GAMEPLAY;
        if (screen instanceof TitleScreen) return RealtimeUiPolicy.ScreenContext.TITLE;
        if (screen instanceof RunScreen) return RealtimeUiPolicy.ScreenContext.RUN_SCREEN;
        if (screen instanceof LibriumScreen) return RealtimeUiPolicy.ScreenContext.LIBRIUM_MENU;
        return RealtimeUiPolicy.ScreenContext.OTHER;
    }

    private void showHud(String text) {
        hudText = text;
        hudUntil = System.currentTimeMillis() + HUD_DURATION_MILLIS;
    }

    private void playNoticeSound(Minecraft client) {
        client.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_PLING, 0.65F));
    }

    private void handleSocketClosed(long socketGeneration, int statusCode, String reason) {
        synchronized (connectionLock) {
            if (socketGeneration != generation) return;
            socket = null;
            if (manualStop || terminal) return;
            if (statusCode == 4000) { terminal = true; state = RealtimeState.SESSION_SUPERSEDED; detail = state.message(); return; }
            if (statusCode == 4002) { terminal = true; state = RealtimeState.DEVICE_REVOKED; detail = state.message(); service.clearLocalSession(detail); return; }
            if (statusCode == 4001) { scheduleReconnect(250L, true); return; }
            reconnectAttempts++;
        }
        long delay = RealtimeBackoff.delayMillis(reconnectAttempts, ThreadLocalRandom.current().nextDouble());
        scheduleReconnect(delay, false);
    }

    private void loadSeenState() {
        try {
            if (!Files.exists(stateFile)) return;
            JsonObject root = JsonParser.parseString(Files.readString(stateFile, StandardCharsets.UTF_8)).getAsJsonObject();
            lastNotifiedRunId = string(root, "lastNotifiedRunId");
            lastNotifiedRevision = root.has("lastNotifiedRevision") ? root.get("lastNotifiedRevision").getAsLong() : -1;
        } catch (Exception ignored) { lastNotifiedRunId = ""; lastNotifiedRevision = -1; }
    }

    private void saveSeenState() {
        try {
            Files.createDirectories(stateFile.getParent());
            JsonObject root = new JsonObject(); root.addProperty("lastNotifiedRunId", lastNotifiedRunId); root.addProperty("lastNotifiedRevision", lastNotifiedRevision);
            Files.writeString(stateFile, root.toString(), StandardCharsets.UTF_8);
        } catch (Exception ignored) { /* notification persistence must never break gameplay */ }
    }

    private static String string(JsonObject object, String key) {
        JsonElement value = object.get(key);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
    }

    private final class SocketListener implements WebSocket.Listener {
        private final long socketGeneration;
        private final StringBuilder fragments = new StringBuilder();
        private boolean helloSent;

        private SocketListener(long socketGeneration) { this.socketGeneration = socketGeneration; }

        @Override public void onOpen(WebSocket webSocket) {
            synchronized (connectionLock) {
                if (socketGeneration != generation || manualStop || terminal) { webSocket.abort(); return; }
                socket = webSocket;
            }
            webSocket.request(1);
            if (!helloSent) {
                helloSent = true;
                String minecraftVersion = modVersion("minecraft");
                String modVersion = modVersion("speedruns-mod");
                String deviceName = "Minecraft · " + System.getProperty("os.name", "PC");
                if (deviceName.length() > 64) deviceName = deviceName.substring(0, 64);
                sendJson(RealtimeProtocol.clientHello(minecraftVersion, modVersion, deviceName));
            }
        }

        @Override public java.util.concurrent.CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            fragments.append(data);
            if (last) {
                String raw = fragments.toString(); fragments.setLength(0);
                RealtimeProtocol.ServerEvent event = RealtimeProtocol.parseServer(raw);
                if (event != null && socketGeneration == generation) handleEvent(event);
            }
            webSocket.request(1);
            return null;
        }

        @Override public java.util.concurrent.CompletionStage<?> onBinary(WebSocket webSocket, java.nio.ByteBuffer data, boolean last) {
            webSocket.sendClose(1003, "text only");
            return null;
        }

        @Override public java.util.concurrent.CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            handleSocketClosed(socketGeneration, statusCode, reason);
            return null;
        }

        @Override public void onError(WebSocket webSocket, Throwable error) {
            synchronized (connectionLock) { if (socketGeneration == generation && socket == webSocket) socket = null; }
            handleSocketClosed(socketGeneration, 1006, "transport error");
        }
    }

    private static String modVersion(String id) {
        return FabricLoader.getInstance().getModContainer(id).map(container -> container.getMetadata().getVersion().getFriendlyString()).orElse("unknown");
    }
}
