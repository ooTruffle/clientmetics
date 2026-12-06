package org.polyfrost.polyplus.client.cosmetics.capes;

/** Compile-only stub of PolyPlus 2.6's type; the real one is used at runtime. */
public interface CapeLook {
    /** Keep the cape the game already returned (a Kotlin data object). */
    final class Below implements CapeLook {
        public static final Below INSTANCE = null;
    }

    /** This provider has no cape for the player (a Kotlin data object). */
    final class None implements CapeLook {
        public static final None INSTANCE = null;
    }

    /** A cape texture; its constructor takes a 1.8.9 Identifier, so it's made reflectively. */
    final class Texture implements CapeLook {
    }
}
