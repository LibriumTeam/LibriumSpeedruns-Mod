package com.libriumteam.speedruns_mod.client.forge;

import com.libriumteam.speedruns_mod.client.LibriumService;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.resources.I18n;

/** Forge 1.12.2 account screen. */
public final class ForgeAccountScreen extends GuiScreen {
    private static final int LOGOUT = 9201;
    private static final int BACK = 9202;

    private final GuiScreen parent;
    private final LibriumService service = LibriumService.INSTANCE;

    public ForgeAccountScreen(GuiScreen parent) {
        this.parent = parent;
    }

    @Override public void initGui() {
        buttonList.clear();
        int x = width / 2 - 100;
        int y = height / 2;
        addButton(new GuiButton(LOGOUT, x, y, 200, 20, "Отвязать аккаунт"));
        addButton(new GuiButton(BACK, x, y + 24, 200, 20, I18n.format("gui.back")));
    }

    @Override protected void actionPerformed(GuiButton button) {
        if (button.id == LOGOUT) {
            service.logout();
            mc.displayGuiScreen(parent);
        } else if (button.id == BACK) {
            mc.displayGuiScreen(parent);
        }
    }

    @Override public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        drawDefaultBackground();
        drawCenteredString(fontRenderer, "Аккаунт Librium", width / 2, height / 2 - 40, 0xffffffff);
        drawCenteredString(fontRenderer, service.nickname, width / 2, height / 2 - 24, 0xffdddddd);
        super.drawScreen(mouseX, mouseY, partialTicks);
    }

    @Override public void onGuiClosed() { }

    @Override public boolean doesGuiPauseGame() { return false; }
}
