package com.ootruffle.clientmetics.compat.polyplus;

import com.ootruffle.clientmetics.Config;
import com.ootruffle.clientmetics.render.Cloaks;
import java.util.UUID;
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
     * Whether this player's Clientmetics cloak should beat every PolyPlus provider, PolyPlus's own
     * included: the "Cloaks Over PolyPlus Capes" setting is on, Clientmetics isn't switched off in
     * PolyPlus's cape order, and the player has a cloak. Render thread only.
     */
    public static boolean overrides(UUID player) {
        return provider != null && player != null && Config.get().overPolyPlusCapes
                && CapeOrder.INSTANCE.isEnabled(provider) && Cloaks.capeFor(player) != null;
    }
}
