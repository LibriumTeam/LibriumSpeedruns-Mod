package com.libriumteam.speedruns_mod.client;

import com.libriumteam.speedruns_mod.client.compat.CompatText;
import com.libriumteam.speedruns_mod.client.compat.UiGraphics;
import net.minecraft.client.gui.Font;

/** Fabric HUD rendering for the shared realtime notification state. */
final class FabricRealtimeUi {
    private FabricRealtimeUi() { }

    static void renderHud(UiGraphics graphics, Font font) {
        LibriumRealtime realtime = LibriumRealtime.INSTANCE;
        long now = System.currentTimeMillis();
        if (now < realtime.hudUntil() && !realtime.hudText().isEmpty()) {
            int maxWidth = Math.min(270, Math.max(150, graphics.guiWidth() - 24));
            var lines = font.split(CompatText.literal(realtime.hudText()), maxWidth - 18);
            int height = 30 + Math.min(lines.size(), 3) * 10;
            int left = Math.max(6, graphics.guiWidth() - maxWidth - 6);
            graphics.fill(left, 6, left + maxWidth, 6 + height, 0xb0000000);
            graphics.text(font, "LibriumHub", left + 7, 10, 0xffffdd66, true);
            for (int i = 0; i < Math.min(lines.size(), 3); i++) graphics.text(font, lines.get(i), left + 7, 22 + i * 10, 0xffffffff, true);
        } else if (realtime.hasUnread()) {
            int width = Math.min(150, graphics.guiWidth() - 12);
            int left = graphics.guiWidth() - width - 6;
            graphics.fill(left, 6, left + width, 24, 0xb0000000);
            graphics.text(font, "J • новое задание", left + 8, 11, 0xffffdd66, true);
        }
    }
}
