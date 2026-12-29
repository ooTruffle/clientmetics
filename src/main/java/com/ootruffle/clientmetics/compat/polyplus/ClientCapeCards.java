package com.ootruffle.clientmetics.compat.polyplus;

import com.ootruffle.clientmetics.Clientmetics;
import com.ootruffle.clientmetics.render.Cloaks;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.util.ResourceLocation;
import org.polyfrost.polyplus.client.cosmetics.capes.CapeOrder;
import org.polyfrost.polyplus.client.cosmetics.capes.CapeProvider;

/**
 * One card per enabled Clientmetics client on PolyPlus 2.6 and 2.7's Capes page, in place of the single
 * card PolyPlus gives each cape provider (see {@code PolyPlusCapesPageMixin}). Each is a
 * {@code SourceCape} card, the kind PolyPlus uses for your Cosmetica capes: the client's name and a
 * 3D preview of you in that cape, marked equipped for the one Clientmetics shows. Equip picks
 * which client's cape shows on you (see {@link #equip} and {@code PolyPlusWardrobeActionsMixin}).
 * <p>
 * PolyPlus 2.8 removed {@code SourceCape} cards, so there it stays PolyPlus's single card, which
 * shows and hides Clientmetics capes and opens our wardrobe.
 * <p>
 * PolyPlus's entry types are made reflectively (their constructors take 1.8.9's Identifier).
 */
public final class ClientCapeCards {

    private static final String PACKAGE = "org.polyfrost.polyplus.client.";

    private static Class<?> modCape;
    private static MethodHandle modCapeProvider;
    private static MethodHandle ownedCape;
    private static MethodHandle sourceCape;
    private static MethodHandle note;
    private static MethodHandle ownedProvider;
    private static MethodHandle ownedName;
    private static MethodHandle ownedEquipped;
    private static boolean ready;

    /** What the page was last built with, to tell when it's out of date. */
    private static volatile String builtWith;

    static {
        try {
            final MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            final Class<?> owned = Class.forName(PACKAGE + "cosmetics.capes.OwnedCape");
            modCape = Class.forName(PACKAGE + "gui.wardrobe.WardrobeEntry$ModCape");
            modCapeProvider = lookup.findVirtual(modCape, "getProvider", MethodType.methodType(CapeProvider.class));
            ownedCape = lookup.findConstructor(owned, MethodType.methodType(void.class, CapeProvider.class,
                    String.class, String.class, boolean.class, ResourceLocation.class));
            sourceCape = lookup.findConstructor(Class.forName(PACKAGE + "gui.wardrobe.WardrobeEntry$SourceCape"),
                    MethodType.methodType(void.class, owned));
            note = lookup.findConstructor(Class.forName(PACKAGE + "gui.wardrobe.WardrobeEntry$Note"),
                    MethodType.methodType(void.class, String.class, String.class));
            ownedProvider = lookup.findVirtual(owned, "getProvider", MethodType.methodType(CapeProvider.class));
            ownedName = lookup.findVirtual(owned, "getName", MethodType.methodType(String.class));
            ownedEquipped = lookup.findVirtual(owned, "getEquipped", MethodType.methodType(boolean.class));
            ready = true;
        } catch (ClassNotFoundException e) {
            Clientmetics.LOGGER.info("This PolyPlus has no per-client cape cards; its Capes page shows one Clientmetics card");
        } catch (ReflectiveOperationException | RuntimeException e) {
            Clientmetics.LOGGER.warn("PolyPlus's Capes page changed; it'll show one Clientmetics card", e);
        }
    }

    private ClientCapeCards() {}

    /** PolyPlus's Capes page entries, with our one card swapped for a card per client. */
    public static List<?> replace(List<?> entries) {
        final CapeProvider ours = PolyPlusCapes.provider();
        if (!ready || ours == null || entries == null) {
            return entries;
        }
        try {
            int at = -1;
            for (int i = 0; i < entries.size(); i++) {
                final Object entry = entries.get(i);
                if (modCape.isInstance(entry) && modCapeProvider.invoke(entry) == ours) {
                    at = i;
                    break;
                }
            }
            if (at < 0) {
                return entries;
            }
            final UUID me = localPlayer();
            final List<Cloaks.ClientCape> capes = Cloaks.clientCapes(me);
            final ResourceLocation shown = Cloaks.capeFor(me);
            final List<Object> cards = new ArrayList<>();
            for (Cloaks.ClientCape cape : capes) {
                final Object owned = ownedCape.invoke(ours, "clientmetics-" + cape.client().toLowerCase(Locale.ROOT),
                        cape.client(), cape.texture().equals(shown), cape.texture());
                cards.add(sourceCape.invoke(owned));
            }
            if (cards.isEmpty()) {
                cards.add(note.invoke(PolyPlusCapes.ID, "None of your Clientmetics clients has a cape for you."));
            }
            final List<Object> out = new ArrayList<>(entries);
            out.remove(at);
            out.addAll(at, cards);
            builtWith = signature(capes, shown);
            CapesPageRefresh.built();
            return out;
        } catch (Throwable t) {
            Clientmetics.LOGGER.warn("Couldn't add the Clientmetics cards to PolyPlus's Capes page", t);
            return entries;
        }
    }

    /**
     * Equip on one of our cards: shows that client's cape on you (or, on the equipped card, goes
     * back to the usual order). Returns false for other providers' capes, which PolyPlus handles.
     */
    public static boolean equip(Object cape, kotlin.jvm.functions.Function1<? super String, ?> onStatus) {
        final CapeProvider ours = PolyPlusCapes.provider();
        if (!ready || ours == null || cape == null) {
            return false;
        }
        try {
            if (ownedProvider.invoke(cape) != ours) {
                return false;
            }
            final String client = (String) ownedName.invoke(cape);
            final boolean equipped = (boolean) ownedEquipped.invoke(cape);
            final com.ootruffle.clientmetics.Config config = com.ootruffle.clientmetics.Config.get();
            // The Clientmetics server's cape already comes first in the usual order.
            config.preferredCapeClient = equipped || "Clientmetics".equals(client) ? "" : client;
            com.ootruffle.clientmetics.Config.save();
            refreshIfChanged();
            if (onStatus != null) {
                onStatus.invoke(equipped ? "Showing your Clientmetics capes in the usual order."
                        : "Showing your " + client + " cape.");
            }
        } catch (Throwable t) {
            Clientmetics.LOGGER.warn("Couldn't equip the Clientmetics cape", t);
        }
        return true;
    }

    /** Asks PolyPlus to rebuild the Capes page if your client capes changed since it was built. */
    static void refreshIfChanged() {
        final UUID me = localPlayer();
        final String now = signature(Cloaks.clientCapes(me), Cloaks.capeFor(me));
        if (!now.equals(builtWith)) {
            builtWith = now;
            // The page's entries are remembered until the cape order's revision changes.
            CapeOrder.INSTANCE.changed();
        }
    }

    private static String signature(List<Cloaks.ClientCape> capes, ResourceLocation shown) {
        final StringBuilder out = new StringBuilder(String.valueOf(shown));
        for (Cloaks.ClientCape cape : capes) {
            out.append('|').append(cape.client()).append('=').append(cape.texture());
        }
        return out.toString();
    }

    private static UUID localPlayer() {
        return Minecraft.getMinecraft().getSession().getProfile().getId();
    }
}
