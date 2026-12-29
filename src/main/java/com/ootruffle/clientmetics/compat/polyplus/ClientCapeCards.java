package com.ootruffle.clientmetics.compat.polyplus;

import com.ootruffle.clientmetics.Clientmetics;
import com.ootruffle.clientmetics.Config;
import com.ootruffle.clientmetics.compat.OneConfigCompat;
import com.ootruffle.clientmetics.mixins.PolyPlusCapeProviderAccessor;
import com.ootruffle.clientmetics.render.Cloaks;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.minecraft.util.ResourceLocation;
import org.polyfrost.polyplus.client.cosmetics.capes.CapeProvider;

/**
 * One card per enabled Clientmetics client on PolyPlus 2.6 and 2.7's Capes page, in place of the single
 * card PolyPlus gives each cape provider (see {@code PolyPlusCapesPageMixin}). Each is a
 * {@code SourceCape} card, the kind PolyPlus uses for your Cosmetica capes: the client's name and a
 * 3D preview of you in that cape, marked equipped for the one Clientmetics shows. Equip picks
 * which client's cape shows on you (see {@link #equip} and {@code PolyPlusWardrobeActionsMixin}).
 * <p>
 * PolyPlus 2.8 removed {@code SourceCape} cards. There each client gets a {@code ModCape} card, the
 * kind PolyPlus gives a whole provider, with a provider of its own that isn't in the enum's values
 * (so not in the cape order either). The card finds everything through that provider, and the
 * {@code PolyPlusCape*} mixins answer for it: its source, whether it's on (that client's cape is the
 * one shown) and its Show and Hide buttons (see {@link #toggle}). With fewer than two capes there's
 * nothing to pick, so PolyPlus's single card stays.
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
    /** PolyPlus 2.6 and 2.7's {@code SourceCape} cards can be made. */
    private static boolean ready;
    /** PolyPlus 2.8: {@code ModCape(CapeProvider)}, when there are no {@code SourceCape} cards. */
    private static MethodHandle modCapeCard;
    private static final Map<String, CapeProvider> CARDS = new HashMap<>();
    private static final Map<CapeProvider, ClientmeticsCapeSource> SOURCES = new IdentityHashMap<>();

    /** What the page was last built with, to tell when it's out of date. */
    private static volatile String builtWith;

    static {
        try {
            final MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            modCape = Class.forName(PACKAGE + "gui.wardrobe.WardrobeEntry$ModCape");
            modCapeProvider = lookup.findVirtual(modCape, "getProvider", MethodType.methodType(CapeProvider.class));
            if (!exists("gui.wardrobe.WardrobeEntry$SourceCape")) {
                modCapeCard = lookup.findConstructor(modCape, MethodType.methodType(void.class, CapeProvider.class));
            } else {
                final Class<?> owned = Class.forName(PACKAGE + "cosmetics.capes.OwnedCape");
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
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            Clientmetics.LOGGER.warn("PolyPlus's Capes page changed; it'll show one Clientmetics card", e);
        }
    }

    private ClientCapeCards() {}

    private static boolean exists(String name) {
        try {
            Class.forName(PACKAGE + name);
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    /** PolyPlus's Capes page entries, with our one card swapped for a card per client. */
    public static List<?> replace(List<?> entries) {
        final CapeProvider ours = PolyPlusCapes.provider();
        if (ours == null || entries == null || PolyPlusHook.isOff()) {
            return entries;
        }
        try {
            PolyPlusCapes.check(ours);
            if (!ready && modCapeCard == null) {
                return entries;
            }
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
            final UUID me = Cloaks.localPlayer();
            final List<Cloaks.ClientCape> capes = Cloaks.clientCapes(me);
            if (modCapeCard != null) {
                builtWith = signature(capes, null);
                CapesPageRefresh.built();
                if (capes.size() < 2) {
                    return entries;
                }
                final List<Object> out = new ArrayList<>(entries);
                out.remove(at);
                for (Cloaks.ClientCape cape : capes) {
                    final CapeProvider card = card(cape.client());
                    PolyPlusCapes.check(card);
                    out.add(at++, modCapeCard.invoke(card));
                }
                return out;
            }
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
            PolyPlusHook.fail("Adding the Clientmetics cards to PolyPlus's Capes page", t);
            return without(entries, ours);
        }
    }

    /** The page without our section, for when its cards can't be drawn. */
    private static List<?> without(List<?> entries, CapeProvider ours) {
        final List<Object> out = new ArrayList<>(entries);
        out.removeIf(entry -> {
            try {
                return entry.getClass().getMethod("getProvider").invoke(entry) == ours;
            } catch (ReflectiveOperationException | RuntimeException e) {
                return false; // Not a provider's entry.
            }
        });
        return out;
    }

    /**
     * A client's provider for its card. It shares our provider's ordinal, so anything in PolyPlus
     * that looks one up by ordinal treats it as Clientmetics.
     */
    private static CapeProvider card(String client) {
        return CARDS.computeIfAbsent(client, name -> {
            final String id = PolyPlusCapes.ID + "-" + name.toLowerCase(Locale.ROOT);
            final CapeProvider card = PolyPlusCapeProviderAccessor.clientmetics$create(
                    "CLIENTMETICS_" + name.toUpperCase(Locale.ROOT), PolyPlusCapes.provider().ordinal(), id, name);
            SOURCES.put(card, new ClientmeticsCapeSource(card, name));
            return card;
        });
    }

    /** The source behind a client's card, or null if this isn't one of those providers. */
    public static ClientmeticsCapeSource source(CapeProvider provider) {
        return SOURCES.isEmpty() ? null : SOURCES.get(provider);
    }

    /** Whether this client's cape is the one Clientmetics shows on you. */
    public static boolean isShown(ClientmeticsCapeSource card) {
        return card.client().equals(shownClient(Cloaks.clientCapes(Cloaks.localPlayer())));
    }

    /** PolyPlus's winning provider, as the card to mark: for ours, the client whose cape shows. */
    public static CapeProvider winner(CapeProvider winner) {
        if (SOURCES.isEmpty() || winner == null || winner != PolyPlusCapes.provider()) {
            return winner;
        }
        final List<Cloaks.ClientCape> capes = Cloaks.clientCapes(Cloaks.localPlayer());
        // With one cape the page has our single card, which is the winner itself.
        final CapeProvider card = capes.size() < 2 ? null : CARDS.get(shownClient(capes));
        return card == null ? winner : card;
    }

    /** The picked client if it has a cape for you, or else the first in the usual order. */
    private static String shownClient(List<Cloaks.ClientCape> capes) {
        for (Cloaks.ClientCape cape : capes) {
            if (cape.client().equals(Config.get().preferredCapeClient)) {
                return cape.client();
            }
        }
        return capes.isEmpty() ? null : capes.get(0).client();
    }

    /**
     * Show or Hide on a client's card. Show picks that client. Hide goes back to the usual order, or
     * if that would show the same cape, picks the next client that has one.
     */
    public static void toggle(ClientmeticsCapeSource card, boolean show) {
        final List<Cloaks.ClientCape> capes = Cloaks.clientCapes(Cloaks.localPlayer());
        String pick = card.client();
        if (!show) {
            if (!pick.equals(shownClient(capes))) {
                return;
            }
            pick = !pick.equals(capes.get(0).client()) ? "" : capes.size() > 1 ? capes.get(1).client() : "";
        }
        pick(pick);
        refreshIfChanged();
    }

    private static void pick(String client) {
        // The Clientmetics server's cape already comes first in the usual order.
        Config.get().preferredCapeClient = "Clientmetics".equals(client) ? "" : client;
        Config.save();
        OneConfigCompat.setPreferredCapeClient(Config.get().preferredCapeClient);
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
            pick(equipped ? "" : client);
            refreshIfChanged();
            if (onStatus != null) {
                onStatus.invoke(equipped ? "Showing your Clientmetics capes in the usual order."
                        : "Showing your " + client + " cape.");
            }
        } catch (Throwable t) {
            PolyPlusHook.fail("Equipping a Clientmetics cape", t);
        }
        return true;
    }

    /** Asks PolyPlus to rebuild the Capes page if your client capes changed since it was built. */
    static void refreshIfChanged() {
        if (PolyPlusHook.isOff()) {
            return;
        }
        try {
            final UUID me = Cloaks.localPlayer();
            final String now = signature(Cloaks.clientCapes(me), modCapeCard != null ? null : Cloaks.capeFor(me));
            if (!now.equals(builtWith)) {
                builtWith = now;
                PolyPlusCapes.rebuildPage();
            }
        } catch (Throwable t) {
            PolyPlusHook.fail("Refreshing PolyPlus's Capes page", t);
        }
    }

    private static String signature(List<Cloaks.ClientCape> capes, ResourceLocation shown) {
        if (modCapeCard != null) {
            // PolyPlus keeps these cards' textures current itself.
            final StringBuilder out = new StringBuilder(String.valueOf(shownClient(capes)));
            capes.forEach(cape -> out.append('|').append(cape.client()));
            return out.toString();
        }
        final StringBuilder out = new StringBuilder(String.valueOf(shown));
        for (Cloaks.ClientCape cape : capes) {
            out.append('|').append(cape.client()).append('=').append(cape.texture());
        }
        return out.toString();
    }
}
