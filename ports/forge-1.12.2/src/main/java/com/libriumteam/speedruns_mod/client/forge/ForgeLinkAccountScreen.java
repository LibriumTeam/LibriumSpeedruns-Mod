package com.libriumteam.speedruns_mod.client.forge;

import com.libriumteam.speedruns_mod.client.LibriumService;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.resources.I18n;

/** Forge 1.12.2 device-code account linking screen. */
public final class ForgeLinkAccountScreen extends GuiScreen {
    private static final int OPEN = 9301;
    private static final int COPY = 9302;
    private static final int RETRY = 9303;
    private static final int CONFIRMED = 9304;
    private static final int BACK = 9305;

    private final GuiScreen parent;
    private final LibriumService s = LibriumService.INSTANCE;
    private GuiButton open;
    private GuiButton copy;
    private GuiButton retry;
    private GuiButton confirmed;
    private int x;
    private int y;

    public ForgeLinkAccountScreen(GuiScreen parent) {
        this.parent = parent;
    }

    @Override public void initGui() {
        buttonList.clear();
        x = width / 2 - 110;
        y = Math.min(height / 2, height - 134);
        open = addButton(new GuiButton(OPEN, x, y, 220, 20, "Открыть страницу привязки"));
        copy = addButton(new GuiButton(COPY, x, y + 24, 220, 20, "Скопировать код"));
        retry = addButton(new GuiButton(RETRY, x, y + 48, 220, 20, "Получить новый код"));
        confirmed = addButton(new GuiButton(CONFIRMED, x, y + 72, 220, 20, "Проверить подтверждение"));
        addButton(new GuiButton(BACK, x, y + 96, 220, 20, I18n.format("gui.back")));
        updateButtons();
    }

    private void updateButtons() {
        if (open == null) return;
        boolean linked = s.hasStoredSession();
        open.enabled = !linked && !s.code().isEmpty();
        copy.enabled = open.enabled;
        retry.enabled = !s.busy && !linked;
        confirmed.enabled = !s.busy && (linked || !s.code().isEmpty());
        confirmed.displayString = !s.nickname.isEmpty() ? "Готово"
                : linked ? "Проверить аккаунт" : "Проверить подтверждение";
    }

    @Override public void updateScreen() {
        updateButtons();
    }

    @Override protected void actionPerformed(GuiButton button) {
        if (!button.enabled) return;
        if (button.id == OPEN) {
            s.openVerificationPage();
        } else if (button.id == COPY) {
            setClipboardString(s.code());
            s.message = "Код скопирован";
        } else if (button.id == RETRY) {
            s.login();
        } else if (button.id == CONFIRMED) {
            if (!s.nickname.isEmpty()) {
                mc.displayGuiScreen(parent);
            } else if (s.hasStoredSession()) {
                s.restoreAccount();
            } else {
                s.pollNow();
            }
        } else if (button.id == BACK) {
            if (!s.hasStoredSession()) s.cancelLogin();
            mc.displayGuiScreen(parent);
        }
    }

    @Override public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        drawDefaultBackground();
        drawCenteredString(fontRenderer, "Привязка аккаунта", width / 2, Math.max(8, y - 76), 0xffffffff);
        if (!s.hasStoredSession()) {
            drawCenteredString(fontRenderer, "Перейдите на сайт и привяжите аккаунт", width / 2, y - 58, 0xffeeeeee);
            drawCenteredString(fontRenderer, "Введите одноразовый код и подтвердите его:", width / 2, y - 45, 0xffcccccc);
            String code = s.code().isEmpty() ? (s.busy ? "Получаем код..." : "Код не получен") : s.code();
            drawCenteredString(fontRenderer, code, width / 2, y - 27, 0xffffdd66);
            drawCenteredString(fontRenderer, s.site + "/speedruns/connect", width / 2, y - 14, 0xffaaaaaa);
        } else if (!s.nickname.isEmpty()) {
            drawCenteredString(fontRenderer, "Аккаунт привязан: " + s.nickname, width / 2, y - 45, 0xff88ff88);
            drawCenteredString(fontRenderer, "Вернитесь в меню Librium", width / 2, y - 27, 0xffeeeeee);
        }
        drawCenteredString(fontRenderer, s.message, width / 2, height - 15, 0xffdddddd);
        super.drawScreen(mouseX, mouseY, partialTicks);
    }

    @Override public void onGuiClosed() { }

    @Override public boolean doesGuiPauseGame() { return false; }
}
