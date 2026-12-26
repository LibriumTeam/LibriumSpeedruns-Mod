package com.libriumteam.speedruns_mod.client.compat;

import net.minecraft.client.gui.components.AbstractWidget;

/** Minecraft 1.21.11 widget visibility field adapter. */
public final class WidgetCompat {
    private WidgetCompat() { }

    public static boolean isVisible(AbstractWidget widget) { return widget.visible; }
    public static void setVisible(AbstractWidget widget, boolean visible) { widget.visible = visible; }
}
