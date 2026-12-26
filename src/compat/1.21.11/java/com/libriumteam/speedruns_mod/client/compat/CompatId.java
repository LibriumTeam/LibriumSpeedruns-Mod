package com.libriumteam.speedruns_mod.client.compat;

import net.minecraft.resources.Identifier;

/** Version-neutral identifier wrapper for the shared client sources. */
public final class CompatId {
    private final Identifier value;

    private CompatId(Identifier value) { this.value = value; }

    public static CompatId fromNamespaceAndPath(String namespace, String path) {
        return new CompatId(Identifier.fromNamespaceAndPath(namespace, path));
    }

    public static CompatId withDefaultNamespace(String path) {
        return new CompatId(Identifier.withDefaultNamespace(path));
    }

    public static CompatId tryParse(String value) {
        Identifier parsed = Identifier.tryParse(value);
        return parsed == null ? null : new CompatId(parsed);
    }

    public Identifier unwrap() { return value; }
    public String namespace() { return value.getNamespace(); }
    public String path() { return value.getPath(); }

    @Override public String toString() { return value.toString(); }
    @Override public boolean equals(Object other) { return other instanceof CompatId id && value.equals(id.value); }
    @Override public int hashCode() { return value.hashCode(); }
}
