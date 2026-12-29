package com.ootruffle.clientmetics.compat.polyplus;

import com.ootruffle.clientmetics.Clientmetics;
import com.ootruffle.clientmetics.Config;
import com.ootruffle.clientmetics.render.Cloaks;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.util.UUID;
import org.polyfrost.polyplus.client.cosmetics.capes.CapeCache;
import org.polyfrost.polyplus.client.cosmetics.capes.CapeLook;
import org.polyfrost.polyplus.client.cosmetics.capes.CapeOrder;
import org.polyfrost.polyplus.client.cosmetics.capes.CapeProvider;

/**
 * The Clientmetics entry added to PolyPlus 2.6's cape providers (see the {@code PolyPlusCape*}
 * mixins). Only touched from those mixins, so only when PolyPlus is installed.
 */
public final class PolyPlusCapes {

    /** Saved in PolyPlus's cape order, and the namespace of our cloak textures. */
    public static final String ID = "clientmetics";
    public static final String NAME = "Clientmetics";

    /** {@code CapeCache.settle(CapeProvider, CapeLook)}, or null if PolyPlus no longer has it. */
    private static final MethodHandle SETTLE = findSettle();

    private static CapeProvider provider;

    private PolyPlusCapes() {}

    /** Our {@code CapeProvider} constant, or null before PolyPlus loads its enum. */
    public static CapeProvider provider() {
        return provider;
    }

    public static void setProvider(CapeProvider value) {
        provider = value;
    }

    /**
     * Records Clientmetics as the winner in one of PolyPlus's cape caches. Returns false if it
     * couldn't, so PolyPlus should decide as usual.
     */
    public static boolean settle(CapeCache cache, CapeLook look) {
        if (SETTLE == null) {
            return false;
        }
        try {
            SETTLE.invoke(cache, provider, look);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Found by prefix: Kotlin ends its name with PolyPlus's module name, which changed in 2.8. */
    private static MethodHandle findSettle() {
        try {
            for (Method method : CapeCache.class.getMethods()) {
                final Class<?>[] types = method.getParameterTypes();
                if (method.getName().startsWith("settle$") && types.length == 2
                        && types[0] == CapeProvider.class && types[1] == CapeLook.class) {
                    return MethodHandles.publicLookup().unreflect(method);
                }
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            Clientmetics.LOGGER.warn("Couldn't read PolyPlus's cape cache", e);
        }
        Clientmetics.LOGGER.warn("PolyPlus's cape cache changed; \"Cloaks Over PolyPlus Capes\" won't work");
        return null;
    }

    /**
     * Whether this player's Clientmetics cloak should beat every PolyPlus provider, PolyPlus's own
     * included: the "Cloaks Over PolyPlus Capes" setting is on, Clientmetics isn't switched off in
     * PolyPlus's cape order, and the player has a cloak. Render thread only.
     */
    public static boolean overrides(UUID player) {
        return provider != null && player != null && Config.get().overPolyPlusCapes
                && CapeOrder.INSTANCE.isEnabled(provider) && Cloaks.capeFor(player) != null;
    }
}
