package com.libriumteam.speedruns_mod.client.forge;

import com.libriumteam.speedruns_mod.RunStateOwner;
import com.libriumteam.speedruns_mod.client.LibriumService;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiYesNo;
import net.minecraft.client.gui.GuiYesNoCallback;
import net.minecraft.client.resources.I18n;

/** Forge 1.12.2 assignment card backed by the shared RunStateOwner/LibriumService. */
public final class ForgeRunScreen extends GuiScreen implements GuiYesNoCallback {
    private static final int CONNECT = 9401;
    private static final int ACQUIRE = 9402;
    private static final int RETRY = 9403;
    private static final int RESET = 9404;
    private static final int BACK = 9405;
    private static final int CONFIRM_RESET = 9410;

    /** Shared geometry for rendering, tests and overlap checks; fits the minimum 427x240 GUI at scale 2. */
    public static final class Layout {
        public final int top;
        public final int left;
        public final int right;
        public final int cardTop;
        public final int cardBottom;
        public final int captionY;
        public final int iconX;
        public final int iconY;
        public final int nameY;
        public final int detailY;
        public final int statusY;
        public final int connectY;
        public final int acquireY;
        public final int retryY;
        public final int backY;
        public final int retryX;
        public final int retryWidth;
        public final int resetX;
        public final int resetWidth;
        public final int buttonHeight;

        private Layout(int width, int height) {
            int buttonWidth = Math.max(40, Math.min(220, width - 20));
            this.left = (width - buttonWidth) / 2;
            this.right = this.left + buttonWidth;
            this.top = Math.max(4, Math.min(height / 2 - 114, height - 232));
            this.cardTop = top + 16;
            this.cardBottom = top + 68;
            this.captionY = top + 72;
            this.iconX = width / 2 - 8;
            this.iconY = top + 84;
            this.nameY = top + 103;
            this.detailY = top + 114;
            this.statusY = top + 125;
            this.connectY = top + 136;
            this.acquireY = connectY + 24;
            this.retryY = acquireY + 24;
            this.backY = retryY + 24;
            this.retryWidth = (buttonWidth - 4) / 2;
            this.retryX = left;
            this.resetWidth = buttonWidth - retryWidth - 4;
            this.resetX = left + retryWidth + 4;
            this.buttonHeight = 20;
        }
    }

    public static Layout computeLayout(int width, int height) {
        return new Layout(width, height);
    }

    private final GuiScreen parent;
    private final LibriumService s = LibriumService.INSTANCE;
    private GuiButton connect;
    private GuiButton retry;
    private GuiButton reset;
    private Layout layout;
    private long nextAssignmentCheck;
    private long assignmentCheckUntil;

    public ForgeRunScreen(GuiScreen parent) {
        this.parent = parent;
    }

    @Override public void initGui() {
        buttonList.clear();
        layout = computeLayout(width, height);
        connect = addButton(new GuiButton(CONNECT, layout.left, layout.connectY, layout.right - layout.left, layout.buttonHeight, "Начать и подключиться"));
        addButton(new GuiButton(ACQUIRE, layout.left, layout.acquireY, layout.right - layout.left, layout.buttonHeight, "Получить задание"));
        retry = addButton(new GuiButton(RETRY, layout.retryX, layout.retryY, layout.retryWidth, layout.buttonHeight, "Обновить задание"));
        reset = addButton(new GuiButton(RESET, layout.resetX, layout.retryY, layout.resetWidth, layout.buttonHeight, "Сбросить"));
        addButton(new GuiButton(BACK, layout.left, layout.backY, layout.right - layout.left, layout.buttonHeight, I18n.format("gui.back")));
        updateButtons();
    }

    private void updateButtons() {
        RunStateOwner.Snapshot run = s.runSnapshot();
        if (connect != null) {
            connect.enabled = !s.busy && run.hasRun() && !run.address().isEmpty();
            connect.displayString = run.status().equals("interrupted") ? "Подготовить новую попытку"
                    : run.status().equals("running") ? "Продолжить и подключиться" : "Начать и подключиться";
        }
        if (retry != null) retry.enabled = !s.busy;
        if (reset != null) reset.enabled = !s.busy && run.hasRun() && run.status().equals("running");
    }

    @Override public void updateScreen() {
        updateButtons();
        long now = System.currentTimeMillis();
        RunStateOwner.Snapshot run = s.runSnapshot();
        // Clicking "Получить задание" starts polling precisely while there is no assignment yet.
        // Stop only once an assignment arrives or the stored session disappears.
        if (run.hasRun() || !s.hasStoredSession()) assignmentCheckUntil = 0;
        if (now < assignmentCheckUntil && now >= nextAssignmentCheck && !s.busy) {
            nextAssignmentCheck = now + 5_000;
            s.fetch();
        }
    }

    @Override protected void actionPerformed(GuiButton button) {
        if (!button.enabled) return;
        if (button.id == CONNECT) {
            RunStateOwner.Snapshot run = s.runSnapshot();
            if (run.status().equals("interrupted")) s.reset("cancel");
            else ForgeLibriumScreen.connect(this);
        } else if (button.id == ACQUIRE) {
            ForgeLibriumScreen.openSite(s.site + "/speedruns/start");
            if (s.hasStoredSession() && s.runId().isEmpty()) {
                nextAssignmentCheck = System.currentTimeMillis() + 5_000;
                assignmentCheckUntil = nextAssignmentCheck + 90_000;
            }
        } else if (button.id == RETRY) {
            s.fetch();
        } else if (button.id == RESET) {
            mc.displayGuiScreen(new GuiYesNo(this, "Отменить попытку?", "Время обнулится. Это задание можно начать заново.",
                    "Отменить", "Назад", CONFIRM_RESET));
        } else if (button.id == BACK) {
            mc.displayGuiScreen(parent);
        }
    }

    @Override public void confirmClicked(boolean result, int id) {
        mc.displayGuiScreen(this);
        if (id == CONFIRM_RESET && result) s.reset("cancel");
    }

    @Override public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        drawDefaultBackground();
        Layout l = layout == null ? computeLayout(width, height) : layout;
        drawCenteredString(fontRenderer, "Ваше задание", width / 2, l.top, 0xffffffff);
        RunStateOwner.Snapshot run = s.runSnapshot();
        int textWidth = Math.max(40, width - 20);
        if (s.busy && !run.hasRun()) {
            drawCenteredString(fontRenderer, "Проверяем задание...", width / 2, l.top + 55, 0xffdddddd);
            super.drawScreen(mouseX, mouseY, partialTicks);
            return;
        }
        if (!run.hasRun()) {
            java.util.List<String> lines = fontRenderer.listFormattedStringToWidth(s.message, Math.min(width - 20, 260));
            for (int i = 0; i < Math.min(lines.size(), 7); i++) {
                drawCenteredString(fontRenderer, lines.get(i), width / 2, l.top + 50 + i * 10, 0xffdddddd);
            }
            super.drawScreen(mouseX, mouseY, partialTicks);
            return;
        }
        net.minecraft.client.gui.Gui.drawRect(l.left, l.cardTop, l.right, l.cardBottom, 0xaa171717);
        int cardTextWidth = Math.max(40, l.right - l.left - 16);
        drawString(fontRenderer, fontRenderer.trimStringToWidth(run.projectName(), cardTextWidth), l.left + 8, l.cardTop + 4, 0xffffffff);
        drawString(fontRenderer, fontRenderer.trimStringToWidth("Сервер: " + run.address(), cardTextWidth), l.left + 8, l.cardTop + 16, 0xffaaaaaa);
        drawString(fontRenderer, fontRenderer.trimStringToWidth("Статус: " + run.status(), cardTextWidth), l.left + 8, l.cardTop + 28, 0xffaaaaaa);
        drawCenteredString(fontRenderer, fontRenderer.trimStringToWidth("Цель: получить предмет", textWidth), width / 2, l.captionY, 0xffdddddd);
        ForgeTargetItem.Target target = ForgeTargetItem.resolve(run.targetId(), run.targetName());
        ForgeTargetItem.drawIcon(mc, target, l.iconX, l.iconY);
        drawCenteredString(fontRenderer, fontRenderer.trimStringToWidth(target.displayName, textWidth),
                width / 2, l.nameY, 0xffffdd66);
        long seconds = run.elapsedMilliseconds() / 1000;
        String detail = !target.resolved() ? "Предмет отсутствует в этой версии Minecraft"
                : run.status().equals("running") ? String.format("Пауза %02d:%02d:%02d • смерть/отмена — сброс",
                seconds / 3600, seconds / 60 % 60, seconds % 60)
                : "Смерть или отмена сбрасывают попытку";
        drawCenteredString(fontRenderer, fontRenderer.trimStringToWidth(detail, textWidth),
                width / 2, l.detailY, 0xffaaaaaa);
        drawCenteredString(fontRenderer, fontRenderer.trimStringToWidth(s.message, textWidth),
                width / 2, l.statusY, 0xffdddddd);
        super.drawScreen(mouseX, mouseY, partialTicks);
    }

    @Override public void onGuiClosed() { }

    @Override public boolean doesGuiPauseGame() { return false; }
}
