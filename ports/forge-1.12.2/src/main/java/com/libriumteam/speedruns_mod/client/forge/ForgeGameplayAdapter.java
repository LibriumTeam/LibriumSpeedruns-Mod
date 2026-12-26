package com.libriumteam.speedruns_mod.client.forge;

import com.libriumteam.speedruns_mod.ConnectionTransitionPolicy;
import com.libriumteam.speedruns_mod.LibriumPlatform;
import com.libriumteam.speedruns_mod.RunStateOwner;
import com.libriumteam.speedruns_mod.RunTimer;
import com.libriumteam.speedruns_mod.TargetItemTracker;
import com.libriumteam.speedruns_mod.client.LibriumRealtime;
import com.libriumteam.speedruns_mod.client.LibriumService;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiDisconnected;
import net.minecraft.client.gui.GuiGameOver;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiMultiplayer;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.init.Blocks;
import net.minecraft.init.SoundEvents;
import net.minecraft.item.ItemStack;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.util.text.TextFormatting;
import net.minecraftforge.client.event.RenderGameOverlayEvent;

/**
 * Thin Forge 1.12.2 gameplay adapter over the shared LibriumService/RunStateOwner.
 * It mirrors the Fabric client lifecycle: real server join before start, heartbeat, disconnect
 * pause, reconnect of the same runId, death/reset, HUD and finish from the target item.
 */
public final class ForgeGameplayAdapter {
    public static final int DEATH_RESTART_BUTTON = 9803;
    private static final long HEARTBEAT_INTERVAL_MS = 30_000L;

    private final ConnectionTransitionPolicy connectionPolicy = new ConnectionTransitionPolicy();
    private long heartbeat;
    private boolean deathObserved;
    private boolean restartAfterRespawn;
    private int deathScreenTicks;

    private static LibriumService service() {
        return LibriumService.INSTANCE;
    }

    public void tick() {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null) return;
        LibriumService s = service();
        s.poll();
        updateDeathScreen(mc, s);

        if (s.connecting && mc.player == null
                && (mc.currentScreen instanceof GuiDisconnected || mc.currentScreen instanceof ForgeRunScreen)) {
            s.connecting = false;
            s.message = "Подключение не завершилось. Можно повторить попытку.";
        }
        RunStateOwner.Snapshot run = s.runSnapshot();
        if (s.connecting && !run.locallyActive() && !s.busy && mc.player != null && mc.world != null) {
            s.connecting = false;
            if (ForgeLibriumScreen.isCurrentServer(mc, run.address())) {
                s.startTracked(run, countTarget(mc, run));
            } else {
                s.startFailed = true;
                s.message = "Не удалось проверить адрес сервера";
            }
        }
        RunStateOwner.Snapshot tickRun = s.runSnapshot();
        if (restartAfterRespawn && mc.player != null && mc.world != null && !mc.player.isDead
                && !(mc.currentScreen instanceof GuiGameOver) && !s.busy && !tickRun.resetPending()) {
            restartAfterRespawn = false;
            if (tickRun.status().equals("issued") && tickRun.hasRun()) {
                s.startTracked(tickRun, countTarget(mc, tickRun));
            }
        }
        if (s.startFailed && mc.player == null && !s.connecting) s.startFailed = false;
        if (mc.player == null && !tickRun.locallyActive() && !tickRun.resetPending() && !s.connecting) {
            s.resetNotice = "";
        }
        if (tickRun.locallyActive()) {
            long now = System.currentTimeMillis();
            if (mc.player != null && (mc.player.isDead || mc.player.getHealth() <= 0.0F)) {
                if (!deathObserved && !s.busy) {
                    deathObserved = true;
                    s.reset("death");
                }
                return;
            }
            if (mc.player != null && !mc.player.isDead && mc.player.getHealth() > 0.0F) deathObserved = false;
            if (mc.player == null || mc.world == null) {
                boolean menu = mc.currentScreen instanceof GuiMainMenu || mc.currentScreen instanceof GuiMultiplayer;
                boolean disconnected = mc.currentScreen instanceof GuiDisconnected;
                if (connectionPolicy.shouldPause(false, menu, disconnected, now)) {
                    restartAfterRespawn = false;
                    s.event("disconnect");
                    return;
                }
                // A proxy or dimension transfer can temporarily clear the world.
                if (!s.busy && now - heartbeat > HEARTBEAT_INTERVAL_MS) {
                    heartbeat = now;
                    s.event("heartbeat");
                }
                return;
            }
            connectionPolicy.shouldPause(true, false, false, now);
            int count = countTarget(mc, tickRun);
            TargetItemTracker.Observation observation = s.observeTarget(tickRun, count);
            if (observation.finishRequested()) {
                final String rawTargetId = tickRun.targetId();
                final String targetName = tickRun.targetName();
                final Object connection = mc.player == null ? null : mc.player.connection;
                s.finish(seconds -> mc.addScheduledTask(() -> {
                    if (mc.player != null && mc.player.connection == connection) {
                        showFinish(mc, rawTargetId, targetName, seconds);
                    }
                }));
                return;
            }
            if (!s.busy && now - heartbeat > HEARTBEAT_INTERVAL_MS) {
                heartbeat = now;
                s.event("heartbeat");
            }
        }
    }

    private static int countTarget(Minecraft mc, RunStateOwner.Snapshot run) {
        if (mc == null || mc.player == null || run == null || !run.hasRun()) return 0;
        String clientId = LibriumPlatform.require().clientItemId(run.targetId(), run.version());
        if (clientId == null || clientId.trim().isEmpty()) return 0;
        return ForgeTargetItem.countInventory(mc.player, run.targetId());
    }

    public void onDeathScreenInit(GuiScreen screen, List<GuiButton> buttons) {
        deathScreenTicks = 0;
        int bottom = 0;
        for (GuiButton button : buttons) bottom = Math.max(bottom, button.y + button.height);
        int y = Math.min(screen.height - 24, bottom + 4);
        GuiButton restart = new GuiButton(DEATH_RESTART_BUTTON, screen.width / 2 - 100, y, 200, 20,
                "Возродиться и начать заново");
        restart.enabled = false;
        buttons.add(restart);
    }

    private void updateDeathScreen(Minecraft mc, LibriumService s) {
        if (!(mc.currentScreen instanceof GuiGameOver)) {
            deathScreenTicks = 0;
            return;
        }
        deathScreenTicks++;
        GuiButton restart = findButton(mc.currentScreen, DEATH_RESTART_BUTTON);
        if (restart == null) return;
        RunStateOwner.Snapshot run = s.runSnapshot();
        restart.displayString = run.resetPending() ? "Сбрасываем попытку..."
                : run.locallyActive() ? "Повторить сброс попытки" : "Возродиться и начать заново";
        restart.enabled = deathScreenTicks >= 20 && !s.busy && !run.resetPending() && run.hasRun()
                && (run.locallyActive() || run.status().equals("issued"));
    }

    public void onDeathRestart(Minecraft mc) {
        LibriumService s = service();
        RunStateOwner.Snapshot run = s.runSnapshot();
        if (!run.hasRun() || s.busy || run.resetPending()) return;
        if (run.locallyActive()) {
            s.reset("death");
        } else if (mc.player != null) {
            restartAfterRespawn = true;
            mc.player.respawnPlayer();
            mc.displayGuiScreen(null);
        }
    }

    private static GuiButton findButton(GuiScreen screen, int id) {
        try {
            java.lang.reflect.Field field = GuiScreen.class.getDeclaredField("buttonList");
            field.setAccessible(true);
            @SuppressWarnings("unchecked")
            List<GuiButton> buttons = (List<GuiButton>) field.get(screen);
            for (GuiButton button : buttons) if (button.id == id) return button;
        } catch (Exception ignored) { }
        return null;
    }

    public void onRenderOverlay(RenderGameOverlayEvent.Post event) {
        if (event.getType() != RenderGameOverlayEvent.ElementType.ALL) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null || mc.player == null || mc.world == null) return;
        renderRealtimeHud(mc, event);
        LibriumService s = service();
        RunStateOwner.Snapshot run = s.runSnapshot();
        if (!(run.locallyActive() || run.startPending() || s.startFailed || !s.resetNotice.isEmpty())) return;
        FontRenderer font = mc.fontRenderer;
        int guiWidth = event.getResolution().getScaledWidth();
        if (!s.resetNotice.isEmpty()) {
            int textWidth = Math.max(80, Math.min(260, guiWidth - 24));
            List<String> lines = font.listFormattedStringToWidth(s.resetNotice, textWidth);
            Gui.drawRect(6, 6, Math.max(190, textWidth + 18), 24 + Math.min(lines.size(), 3) * 10, 0xb0000000);
            font.drawStringWithShadow("Librium Speedruns", 10, 9, 0xffffffff);
            for (int i = 0; i < Math.min(lines.size(), 3); i++) {
                font.drawStringWithShadow(lines.get(i), 10, 22 + i * 10, 0xffffdd66);
            }
            return;
        }
        Gui.drawRect(6, 6, Math.max(190, font.getStringWidth("Librium Speedruns  00:00:00") + 20), 43, 0xb0000000);
        String line;
        if (s.startFailed) line = "Не удалось начать забег";
        else if (run.startPending()) line = "Подтверждаем запуск...";
        else line = "Librium Speedruns  " + RunTimer.format(s.elapsedNowMilliseconds());
        font.drawStringWithShadow(line, 10, 9, s.startFailed ? 0xffff7777 : 0xffffffff);
        ForgeTargetItem.Target target = ForgeTargetItem.resolve(run.targetId(), run.targetName());
        ItemStack icon = target.resolved() ? target.stack : new ItemStack(Blocks.BARRIER);
        RenderHelper.enableGUIStandardItemLighting();
        try {
            GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
            mc.getRenderItem().renderItemAndEffectIntoGUI(icon, 10, 23);
        } finally {
            RenderHelper.disableStandardItemLighting();
        }
        String detail = s.startFailed ? s.message.replace("Сервер ответил: ", "")
                : ForgeTargetItem.displayName(run.targetId(), run.targetName());
        font.drawStringWithShadow(font.trimStringToWidth(detail, 155), 30, 27,
                s.startFailed ? 0xffffaaaa : 0xffffdd66);
    }

    private static void renderRealtimeHud(Minecraft mc, RenderGameOverlayEvent.Post event) {
        LibriumRealtime realtime = LibriumRealtime.INSTANCE;
        int guiWidth = event.getResolution().getScaledWidth();
        long now = System.currentTimeMillis();
        if (now < realtime.hudUntil() && !realtime.hudText().isEmpty()) {
            int maxWidth = Math.min(270, Math.max(150, guiWidth - 24));
            List<String> lines = mc.fontRenderer.listFormattedStringToWidth(realtime.hudText(), maxWidth - 18);
            int height = 30 + Math.min(lines.size(), 3) * 10;
            int left = Math.max(6, guiWidth - maxWidth - 6);
            Gui.drawRect(left, 6, left + maxWidth, 6 + height, 0xb0000000);
            mc.fontRenderer.drawStringWithShadow("LibriumHub", left + 7, 10, 0xffffdd66);
            for (int i = 0; i < Math.min(lines.size(), 3); i++) {
                mc.fontRenderer.drawStringWithShadow(lines.get(i), left + 7, 22 + i * 10, 0xffffffff);
            }
        } else if (realtime.hasUnread()) {
            int width = Math.min(150, guiWidth - 12);
            int left = guiWidth - width - 6;
            Gui.drawRect(left, 6, left + width, 24, 0xb0000000);
            mc.fontRenderer.drawStringWithShadow("J • новое задание", left + 8, 11, 0xffffdd66);
        }
    }

    private static void showFinish(Minecraft mc, String rawTargetId, String targetName, long seconds) {
        String time = String.format("%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60);
        String item = ForgeTargetItem.displayName(rawTargetId, targetName);
        int guiWidth = new ScaledResolution(mc).getScaledWidth();
        String subtitle = mc.fontRenderer.trimStringToWidth(item, Math.max(40, (guiWidth - 16) / 2));
        String title = mc.fontRenderer.getStringWidth("Предмет получен!") * 4 <= guiWidth - 16
                ? "Предмет получен!" : "Получено!";
        mc.ingameGUI.displayTitle(title, subtitle, 10, 70, 20);
        if (mc.player != null) {
            mc.player.sendMessage(new TextComponentString(TextFormatting.GREEN + "Забег завершён за " + time
                    + " — " + TextFormatting.GOLD + item));
            mc.player.playSound(SoundEvents.ENTITY_PLAYER_LEVELUP, 1.0F, 1.0F);
        }
    }
}
