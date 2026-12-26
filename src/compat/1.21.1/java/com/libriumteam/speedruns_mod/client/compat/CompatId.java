package com.libriumteam.speedruns_mod.client.compat;

import net.minecraft.resources.ResourceLocation;

/** Version-neutral identifier wrapper for the shared client sources (Minecraft 1.21.1 ResourceLocation). */
public final class CompatId {
    private final ResourceLocation value;

    private CompatId(ResourceLocation value) { this.value = value; }

    public static CompatId fromNamespaceAndPath(String namespace, String path) {
        return new CompatId(ResourceLocation.fromNamespaceAndPath(namespace, path));
    }

    public static CompatId withDefaultNamespace(String path) {
        return new CompatId(ResourceLocation.withDefaultNamespace(path));
    }

    public static CompatId tryParse(String value) {
        ResourceLocation parsed = ResourceLocation.tryParse(value);
        return parsed == null ? null : new CompatId(parsed);
    }

    public ResourceLocation unwrap() { return value; }
    public String namespace() { return value.getNamespace(); }
    public String path() { return value.getPath(); }

    @Override public String toString() { return value.toString(); }
    @Override public boolean equals(Object other) { return other instanceof CompatId id && value.equals(id.value); }
    @Override public int hashCode() { return value.hashCode(); }
}
