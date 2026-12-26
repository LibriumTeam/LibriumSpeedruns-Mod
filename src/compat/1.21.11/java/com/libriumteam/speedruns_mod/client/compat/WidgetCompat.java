package com.libriumteam.speedruns_mod.client.compat;

import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

/** Minecraft 1.21.11 widget visibility and button factory adapter. */
public final class WidgetCompat {
    private WidgetCompat() { }

    public static Button button(Component message, Button.OnPress onPress, int x, int y, int width, int height) {
        return Button.builder(message, onPress).bounds(x, y, width, height).build();
    }

    public static int x(AbstractWidget widget) { return widget.getX(); }
    public static int y(AbstractWidget widget) { return widget.getY(); }
    public static void setY(AbstractWidget widget, int y) { widget.setY(y); }
    public static int width(AbstractWidget widget) { return widget.getWidth(); }
    public static int height(AbstractWidget widget) { return widget.getHeight(); }
    public static Component message(AbstractWidget widget) { return widget.getMessage(); }
    public static void setMessage(AbstractWidget widget, Component message) { widget.setMessage(message); }
    public static boolean isActive(AbstractWidget widget) { return widget.active; }
    public static void setActive(AbstractWidget widget, boolean active) { widget.active = active; }
    public static boolean isVisible(AbstractWidget widget) { return widget.visible; }
    public static void setVisible(AbstractWidget widget, boolean visible) { widget.visible = visible; }
}