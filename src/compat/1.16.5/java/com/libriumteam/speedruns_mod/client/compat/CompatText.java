package com.libriumteam.speedruns_mod.client.compat;

import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.TextComponent;
import net.minecraft.network.chat.TranslatableComponent;

/** Minecraft 1.16.5 text component factory adapter. */
public final class CompatText {
    private CompatText() { }

    public static MutableComponent literal(String text) { return new TextComponent(text); }
    public static MutableComponent translatable(String key) { return new TranslatableComponent(key); }
    public static MutableComponent empty() { return new TextComponent(""); }
}
