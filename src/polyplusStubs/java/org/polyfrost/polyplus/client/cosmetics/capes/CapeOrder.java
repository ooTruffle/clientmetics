package org.polyfrost.polyplus.client.cosmetics.capes;

/** Compile-only stub of PolyPlus 2.6's type; the real one is used at runtime. */
public final class CapeOrder {
    public static final CapeOrder INSTANCE = null;

    /** Whether the provider is switched on in PolyPlus's cape order. */
    public boolean isEnabled(CapeProvider provider) {
        throw new AssertionError();
    }

    /** Bumps the order's revision, which makes PolyPlus's cape UI rebuild. Gone in PolyPlus 2.8. */
    public void changed() {
        throw new AssertionError();
    }
}
