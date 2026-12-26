package com.libriumteam.speedruns_mod.client.compat;

import net.minecraft.client.gui.components.AbstractWidget;

/** Minecraft 26.3 widget visibility field adapter. */
public final class WidgetCompat {
    private WidgetCompat() { }

    public static boolean isVisible(AbstractWidget widget) { return widget.visible; }
    public static void setVisible(AbstractWidget widget, boolean visible) { widget.visible = visible; }
}
