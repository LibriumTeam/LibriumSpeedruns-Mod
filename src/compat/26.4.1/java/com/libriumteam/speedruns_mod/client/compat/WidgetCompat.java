package com.libriumteam.speedruns_mod.client.compat;

import net.minecraft.client.gui.components.AbstractWidget;

/** Minecraft 26.4.1 widget visibility method adapter. */
public final class WidgetCompat {
    private WidgetCompat() { }

    public static boolean isVisible(AbstractWidget widget) { return widget.isVisible(); }
    public static void setVisible(AbstractWidget widget, boolean visible) { widget.setVisible(visible); }
}
