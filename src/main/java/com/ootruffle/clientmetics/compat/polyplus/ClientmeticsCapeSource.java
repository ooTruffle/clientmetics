package com.ootruffle.clientmetics.compat.polyplus;

import com.ootruffle.clientmetics.Clientmetics;
import com.ootruffle.clientmetics.render.Cloaks;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import kotlin.coroutines.Continuation;
import net.minecraft.util.ResourceLocation;
import org.polyfrost.polyplus.client.cosmetics.capes.CapeLook;
import org.polyfrost.polyplus.client.cosmetics.capes.CapeProvider;
import org.polyfrost.polyplus.client.cosmetics.capes.CapeSource;
import org.polyfrost.polyplus.client.cosmetics.capes.CapeTarget;
import org.polyfrost.polyplus.client.cosmetics.capes.CapeTier;

/**
 * Clientmetics as one of PolyPlus 2.6's cape providers, so it's listed (and can be reordered or
 * turned off) in PolyPlus's cape order, and has a section in its wardrobe's Capes page.
 * <p>
 * PolyPlus asks the providers in the player's order and shows the first cape it gets. Our cloak is
 * already what {@code getLocationCape} returned (see {@code AbstractClientPlayerMixin}), and
 * PolyPlus knows it's ours from the {@code clientmetics} namespace, so in the world this answers
 * "keep it" ({@link CapeLook.Below}). The wardrobe asks with a bare target for your own cape; that
 * gets the texture, so the card can show it.
 */
public final class ClientmeticsCapeSource implements CapeSource {

    /** {@code CapeLook.Texture(Identifier id, boolean raw)}, plus {@code boolean elytra} since PolyPlus 2.8. */
    private static final MethodHandle TEXTURE = textureConstructor();

    /** For a client's own card (see {@link ClientCapeCards}): its provider and name. Null for the main source. */
    private final CapeProvider card;
    private final String client;

    public ClientmeticsCapeSource() {
        this(null, null);
    }

    ClientmeticsCapeSource(CapeProvider card, String client) {
        this.card = card;
        this.client = client;
    }

    String client() {
        return client;
    }

    @Override
    public CapeProvider getProvider() {
        return card != null ? card : PolyPlusCapes.provider();
    }

    /** Shown and hidden from the order, but cloaks are equipped in our own wardrobe. */
    @Override
    public CapeTier getTier() {
        return CapeTier.SHOW_HIDE;
    }

    @Override
    public String getId() {
        return PolyPlusCapes.ID;
    }

    @Override
    public String getName() {
        return PolyPlusCapes.NAME;
    }

    @Override
    public String getEditUrl() {
        return null;
    }

    /** PolyPlus turns this into a button on our section of its Capes page. */
    @Override
    public String getEditLabel() {
        return "Open Clientmetics wardrobe";
    }

    /** Called off the render thread; the wardrobe opens on the next client tick. */
    @Override
    public Object openEditor(Continuation<? super String> completion) {
        Clientmetics.openWardrobe();
        return null;
    }

    /** Once the hook is off, PolyPlus leaves us out of its page and its choice of cape. */
    @Override
    public boolean available() {
        return !PolyPlusHook.isOff();
    }

    @Override
    public CapeLook capeFor(CapeTarget target) {
        try {
            return look(target);
        } catch (Throwable t) {
            PolyPlusHook.fail("Finding a cape for PolyPlus", t);
            return CapeLook.None.INSTANCE;
        }
    }

    private CapeLook look(CapeTarget target) {
        if (client != null) {
            for (Cloaks.ClientCape cape : Cloaks.clientCapes(target.getId())) {
                if (client.equals(cape.client())) {
                    return texture(cape.texture());
                }
            }
            return CapeLook.None.INSTANCE;
        }
        final ResourceLocation cloak = Cloaks.capeFor(target.getId());
        if (cloak == null) {
            return CapeLook.None.INSTANCE;
        }
        if (target.getBelow() == PolyPlusCapes.provider() || TEXTURE == null) {
            return CapeLook.Below.INSTANCE;
        }
        return texture(cloak);
    }

    private static CapeLook texture(ResourceLocation cloak) {
        if (TEXTURE == null) {
            return CapeLook.None.INSTANCE;
        }
        try {
            return (CapeLook) TEXTURE.invoke(cloak, false);
        } catch (Throwable t) {
            return CapeLook.None.INSTANCE;
        }
    }

    private static MethodHandle textureConstructor() {
        final MethodHandles.Lookup lookup = MethodHandles.publicLookup();
        try {
            // PolyPlus's own default for elytra is true.
            return MethodHandles.insertArguments(lookup.findConstructor(CapeLook.Texture.class, MethodType.methodType(
                    void.class, ResourceLocation.class, boolean.class, boolean.class)), 2, true);
        } catch (ReflectiveOperationException | RuntimeException e) {
            // Before 2.8; try the old one.
        }
        try {
            return lookup.findConstructor(CapeLook.Texture.class,
                    MethodType.methodType(void.class, ResourceLocation.class, boolean.class));
        } catch (ReflectiveOperationException | RuntimeException e) {
            Clientmetics.LOGGER.warn("PolyPlus's cape texture type changed; its wardrobe won't preview Clientmetics cloaks", e);
            return null;
        }
    }
}
