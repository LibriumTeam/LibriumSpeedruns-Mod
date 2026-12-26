package com.libriumteam.speedruns_mod.client.compat;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** Version-neutral text component factory adapter. */
public final class CompatText {
    private CompatText() { }

    public static MutableComponent literal(String text) { return Component.literal(text); }
    public static MutableComponent translatable(String key) { return Component.translatable(key); }
    public static MutableComponent empty() { return Component.empty(); }
}