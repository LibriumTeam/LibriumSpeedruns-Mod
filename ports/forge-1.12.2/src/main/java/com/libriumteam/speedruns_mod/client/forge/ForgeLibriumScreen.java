package com.libriumteam.speedruns_mod.client.forge;

import com.libriumteam.speedruns_mod.RealtimeState;
import com.libriumteam.speedruns_mod.RunStateOwner;
import com.libriumteam.speedruns_mod.client.LibriumRealtime;
import com.libriumteam.speedruns_mod.client.LibriumService;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.multiplayer.GuiConnecting;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.resources.I18n;

/** Forge 1.12.2 main Librium section; talks only to the shared LibriumService owner. */
public final class ForgeLibriumScreen extends GuiScreen {
    private static final int ACCOUNT = 9101;
    private static final int SITE = 9102;
    private static final int TASK = 9103;
    private static final int BACK = 9104;
    public static final int RECONNECT_BUTTON = 9105;

    private final GuiScreen parent;
    private final LibriumService s = LibriumService.INSTANCE;
    private GuiButton account;
    private GuiButton task;
    private GuiButton reconnect;
    private int buttonX;
    private int buttonY;

    public ForgeLibriumScreen(GuiScreen parent) {
        this.parent = parent;
    }

    @Override public void initGui() {
        buttonList.clear();
        buttonX = width / 2 - 110;
        buttonY = height / 2 - 48;
        account = addButton(new GuiButton(ACCOUNT, buttonX, buttonY, 220, 20, accountLabel()));
        addButton(new GuiButton(SITE, buttonX, buttonY + 24, 220, 20, "Открыть сайт Librium"));
        task = addButton(new GuiButton(TASK, buttonX, buttonY + 48, 220, 20, "Ваше задание"));
        addButton(new GuiButton(BACK, buttonX, buttonY + 72, 220, 20, I18n.format("gui.back")));
        reconnect = addButton(new GuiButton(RECONNECT_BUTTON, buttonX, buttonY + 96, 220, 20, "Подключить этот клиент"));
        updateButtons();
    }

    private String accountLabel() {
        if (!s.nickname.isEmpty()) return s.nickname;
        if (s.hasStoredSession()) return "Проверить аккаунт";
        return "Привязать аккаунт";
    }

    private void updateButtons() {
        if (account != null) {
            account.displayString = accountLabel();
            account.enabled = !s.busy;
        }
        if (task != null) task.enabled = !s.busy;
        if (reconnect != null) {
            RealtimeState state = LibriumRealtime.INSTANCE.state();
            boolean available = s.hasStoredSession() && (state.canRetry() || state == RealtimeState.SESSION_SUPERSEDED);
            reconnect.visible = available;
            reconnect.enabled = available && !s.busy;
            reconnect.displayString = state.action();
        }
    }

    @Override public void updateScreen() {
        updateButtons();
    }

    @Override protected void actionPerformed(GuiButton button) {
        if (!button.enabled) return;
        if (button.id == ACCOUNT) {
            if (!s.nickname.isEmpty()) {
                mc.displayGuiScreen(new ForgeAccountScreen(this));
            } else if (s.hasStoredSession()) {
                s.restoreAccount();
            } else {
                mc.displayGuiScreen(new ForgeLinkAccountScreen(this));
                s.login();
            }
        } else if (button.id == SITE) {
            openSite(s.site + "/speedruns/start");
        } else if (button.id == TASK) {
            openRun(this);
        } else if (button.id == BACK) {
            mc.displayGuiScreen(parent);
        } else if (button.id == RECONNECT_BUTTON) {
            if (LibriumRealtime.INSTANCE.state() == RealtimeState.SESSION_SUPERSEDED) {
                LibriumRealtime.INSTANCE.resumeAfterSuperseded();
            } else {
                LibriumRealtime.INSTANCE.retry();
            }
        }
    }

    @Override public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        drawDefaultBackground();
        drawCenteredString(fontRenderer, "Librium Speedruns", width / 2, Math.max(8, buttonY - 42), 0xffffffff);
        drawCenteredString(fontRenderer, s.nickname.isEmpty() ? "Аккаунт не привязан" : "Подключённый аккаунт",
                width / 2, Math.max(20, buttonY - 27), 0xffdddddd);
        if (s.hasStoredSession()) {
            RealtimeState state = LibriumRealtime.INSTANCE.state();
            int color = state == RealtimeState.CONNECTED ? 0xff66dd88
                    : state == RealtimeState.RECONNECTING || state == RealtimeState.CONNECTING
                    || state == RealtimeState.MANUAL_SYNC ? 0xffffdd66 : 0xffff8888;
            drawCenteredString(fontRenderer, LibriumRealtime.INSTANCE.stateMessage(), width / 2,
                    Math.max(32, buttonY - 12), color);
        }
        RunStateOwner.Snapshot run = s.runSnapshot();
        if (run.hasRun()) {
            String summary = run.address() + " • " + ForgeTargetItem.displayName(run.targetId(), run.targetName());
            drawCenteredString(fontRenderer, fontRenderer.trimStringToWidth(summary, Math.max(40, width - 20)),
                    width / 2, buttonY + 102, 0xffffdd66);
        }
        drawCenteredString(fontRenderer, s.message, width / 2, height - 16, 0xffdddddd);
        super.drawScreen(mouseX, mouseY, partialTicks);
    }

    public static void openRun(GuiScreen parent) {
        LibriumService s = LibriumService.INSTANCE;
        RunStateOwner.Snapshot run = s.runSnapshot();
        if (s.busy) return;
        if (!run.locallyActive() && !s.connecting && !run.startPending()) s.fetch();
        net.minecraft.client.Minecraft.getMinecraft().displayGuiScreen(new ForgeRunScreen(parent));
    }

    public static void connect(GuiScreen parent) {
        LibriumService s = LibriumService.INSTANCE;
        RunStateOwner.Snapshot run = s.runSnapshot();
        if (!run.hasRun() || run.address().isEmpty()) {
            s.message = "Сначала загрузите задание";
            return;
        }
        s.startFailed = false;
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getMinecraft();
        if (mc.player != null && mc.world != null && isCurrentServer(mc, run.address())) {
            s.connecting = !s.running();
            mc.displayGuiScreen(null);
            return;
        }
        s.connecting = true;
        ServerData data = new ServerData(run.projectName(), run.address(), false);
        mc.displayGuiScreen(new GuiConnecting(parent, mc, data));
    }

    public static boolean isCurrentServer(net.minecraft.client.Minecraft mc, String expectedAddress) {
        ServerData current = mc.getCurrentServerData();
        if (current == null) return false;
        try {
            net.minecraft.client.multiplayer.ServerAddress expected = net.minecraft.client.multiplayer.ServerAddress.fromString(expectedAddress);
            net.minecraft.client.multiplayer.ServerAddress joined = net.minecraft.client.multiplayer.ServerAddress.fromString(current.serverIP);
            return expected.getIP().equalsIgnoreCase(joined.getIP()) && expected.getPort() == joined.getPort();
        } catch (RuntimeException invalid) {
            return false;
        }
    }

    static void openSite(String url) {
        LibriumService.INSTANCE.openSite(url);
    }

    @Override public void onGuiClosed() {
    }

    @Override public boolean doesGuiPauseGame() {
        return false;
    }
}
