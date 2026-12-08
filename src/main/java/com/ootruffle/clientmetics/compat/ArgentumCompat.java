package com.ootruffle.clientmetics.compat;

import com.ootruffle.clientmetics.Clientmetics;
import java.lang.reflect.Method;
import net.fabricmc.loader.api.FabricLoader;

/**
 * Argentum support, found at runtime. With its {@code entity_instancing} setting on, Argentum
 * draws entities through its own instanced renderer, which copies each entity texture into a
 * texture array of its own. Wardrobe previews go wrong that way: the face drew as noise (Argentum's
 * empty fallback texture). Previews are drawn the way Argentum draws a mob spawner's mob: inside
 * {@code beginDisplayEntity}/{@code endDisplayEntity}, which makes it leave the entity to vanilla.
 */
public final class ArgentumCompat {

    private static final Method CURRENT;
    private static final Method BEGIN;
    private static final Method END;

    static {
        Method current = null;
        Method begin = null;
        Method end = null;
        if (FabricLoader.getInstance().isModLoaded("argentum")) {
            try {
                final Class<?> instancing = Class.forName("dev.rdh.argentum.impl.render.entity.instancing.EntityInstancing");
                current = instancing.getMethod("current");
                begin = instancing.getMethod("beginDisplayEntity");
                end = instancing.getMethod("endDisplayEntity");
            } catch (ReflectiveOperationException | LinkageError e) {
                Clientmetics.LOGGER.warn("Couldn't find Argentum's entity instancing; wardrobe previews may draw wrong with it on: {}", e.toString());
                current = begin = end = null;
            }
        }
        CURRENT = current;
        BEGIN = begin;
        END = end;
    }

    private ArgentumCompat() {}

    /**
     * Stops Argentum instancing the entities drawn until {@link #endDisplay}, which must get what
     * this returns (null if there's nothing to undo). Render thread.
     */
    public static Object beginDisplay() {
        if (CURRENT == null) {
            return null;
        }
        try {
            final Object instancing = CURRENT.invoke(null);
            if (instancing != null) {
                BEGIN.invoke(instancing);
            }
            return instancing;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return null;
        }
    }

    /** Undoes {@link #beginDisplay}. */
    public static void endDisplay(Object instancing) {
        if (instancing == null) {
            return;
        }
        try {
            END.invoke(instancing);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            // Nothing more can be done from here.
        }
    }
}
