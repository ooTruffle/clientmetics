package com.ootruffle.clientmetics.compat;

import com.google.gson.JsonObject;
import com.ootruffle.clientmetics.Clientmetics;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;

/**
 * Optional ClientTag integration, looked up by reflection so ClientTag is never required:
 * <ul>
 *     <li>Players ClientTag already knows aren't on Lunar are never subscribed.</li>
 *     <li>ClientTag users who only look like Lunar users (ClientTag logs them in) are skipped,
 *     the same way ClientTag hides their Lunar icon.</li>
 *     <li>Mojang session joins go through ClientTag's queue, so the two mods don't trip
 *     Mojang's per-account rate limit by logging in at the same moment.</li>
 *     <li>Dawn outfits come from ClientTag's Dawn session, so both mods make one Dawn sign-in
 *     and hold one Dawn connection.</li>
 * </ul>
 * Any lookup that fails (an older or newer ClientTag) turns that piece off and logs once.
 */
public final class ClientTagCompat {

    private static volatile MethodHandle consentAccepted;
    private static Field consentDeclined;
    private static volatile MethodHandle getLunarColor;
    private static volatile MethodHandle hasAnswered;
    private static volatile MethodHandle hides;
    private static Object lunarIcon;
    private static MethodHandle join;
    private static volatile MethodHandle badlionCached;
    private static volatile MethodHandle badlionJwt;
    private static volatile MethodHandle badlionInvalidate;
    private static volatile MethodHandle badlionOutfits;
    private static volatile MethodHandle essentialEquipped;
    private static volatile MethodHandle dawnShares;
    private static volatile MethodHandle dawnEquipped;
    private static volatile MethodHandle dawnTrackAlso;
    private static boolean present;

    private ClientTagCompat() {}

    public static void init() {
        if (!FabricLoader.getInstance().isModLoaded("clienttag")) {
            return;
        }
        present = true;
        final MethodHandles.Lookup lookup = MethodHandles.publicLookup();
        try {
            final Class<?> tags = Class.forName("com.ootruffle.clienttag.LunarTagManager");
            getLunarColor = lookup.findStatic(tags, "getLunarColor", MethodType.methodType(Integer.class, UUID.class));
            hasAnswered = lookup.findStatic(tags, "hasAnswered", MethodType.methodType(boolean.class, UUID.class));
        } catch (Throwable t) {
            Clientmetics.LOGGER.warn("ClientTag found, but its Lunar lookups aren't usable: {}", t.toString());
        }
        try {
            final Class<?> icon = Class.forName("com.ootruffle.clienttag.render.ClientIcon");
            final Class<?> users = Class.forName("com.ootruffle.clienttag.ClientTagUsers");
            hides = lookup.findStatic(users, "hides", MethodType.methodType(boolean.class, UUID.class, icon));
            for (Object constant : icon.getEnumConstants()) {
                if (((Enum<?>) constant).name().equals("LUNAR")) {
                    lunarIcon = constant;
                }
            }
        } catch (Throwable t) {
            Clientmetics.LOGGER.warn("ClientTag found, but its user list isn't usable: {}", t.toString());
        }
        try {
            final Class<?> joins = Class.forName("com.ootruffle.clienttag.platform.SessionJoins");
            join = lookup.findStatic(joins, "join", MethodType.methodType(void.class, String.class));
        } catch (Throwable t) {
            Clientmetics.LOGGER.warn("ClientTag found, but its login queue isn't usable: {}", t.toString());
        }
        try {
            final Class<?> consent = Class.forName("com.ootruffle.clienttag.Consent");
            consentAccepted = lookup.findStatic(consent, "accepted", MethodType.methodType(boolean.class));
            try {
                final Field declined = consent.getDeclaredField("declined");
                declined.setAccessible(true);
                consentDeclined = declined;
            } catch (Throwable t) {
                // Without it, ClientTag's warning counts as answered once it's off the screen for a while.
            }
        } catch (Throwable t) {
            Clientmetics.LOGGER.warn("ClientTag found, but its first-launch warning isn't readable: {}", t.toString());
        }
        // Share ClientTag's Badlion login and lookup when its version exposes them, so both mods
        // don't do a second Lunar session join and duplicate bulk queries.
        try {
            final Class<?> auth = Class.forName("com.ootruffle.clienttag.badlion.BadlionAuth");
            badlionCached = lookup.findStatic(auth, "cached", MethodType.methodType(String.class));
            badlionJwt = lookup.findStatic(auth, "jwt", MethodType.methodType(String.class, UUID.class, String.class));
            badlionInvalidate = lookup.findStatic(auth, "invalidate", MethodType.methodType(void.class));
            final Class<?> api = Class.forName("com.ootruffle.clienttag.badlion.BadlionApi");
            badlionOutfits = lookup.findStatic(api, "outfits",
                    MethodType.methodType(JsonObject.class, UUID.class, String.class, List.class));
            Clientmetics.LOGGER.info("ClientTag Badlion lookups are shared");
        } catch (Throwable t) {
            // Older ClientTag, or one without Badlion support: Clientmetics uses its own client.
            badlionCached = null;
            badlionJwt = null;
            badlionInvalidate = null;
            badlionOutfits = null;
        }
        // ClientTag already subscribes to Essential outfits for its indicator; reuse the maps.
        try {
            final Class<?> essential = Class.forName("com.ootruffle.clienttag.EssentialTagManager");
            essentialEquipped = lookup.findStatic(essential, "equipped",
                    MethodType.methodType(Map.class, UUID.class));
            Clientmetics.LOGGER.info("ClientTag Essential outfits are shared");
        } catch (Throwable t) {
            essentialEquipped = null;
        }
        // ClientTag's Dawn session is already signed in and receives every tracked player's
        // outfit, so reuse it instead of opening a second Dawn connection (and session join).
        try {
            final Class<?> dawn = Class.forName("com.ootruffle.clienttag.DawnTagManager");
            dawnShares = lookup.findStatic(dawn, "sharesSession", MethodType.methodType(boolean.class));
            dawnEquipped = lookup.findStatic(dawn, "equipped", MethodType.methodType(Map.class, UUID.class));
            dawnTrackAlso = lookup.findStatic(dawn, "trackAlso", MethodType.methodType(void.class, Collection.class));
            Clientmetics.LOGGER.info("ClientTag Dawn outfits are shared");
        } catch (Throwable t) {
            forgetDawn();
        }
        Clientmetics.LOGGER.info("ClientTag detected; sharing its Lunar user list and login queue");
    }

    public static boolean isPresent() {
        return present;
    }

    /**
     * Whether ClientTag's first-launch warning is still waiting for an answer (not accepted, and
     * not declined this launch). Ours is held back until it isn't. Client thread only.
     */
    public static boolean consentPending() {
        final MethodHandle accepted = consentAccepted;
        if (accepted == null) {
            return false;
        }
        try {
            if ((boolean) accepted.invoke()) {
                return false;
            }
            return consentDeclined == null || !consentDeclined.getBoolean(null);
        } catch (Throwable t) {
            Clientmetics.LOGGER.warn("ClientTag's first-launch warning isn't readable, not waiting for it: {}", t.toString());
            consentAccepted = null;
            return false;
        }
    }

    /** Whether ClientTag's first-launch warning is on screen right now. */
    public static boolean isAsking() {
        final GuiScreen screen = Minecraft.getMinecraft().currentScreen;
        return screen != null && screen.getClass().getName().startsWith("com.ootruffle.clienttag.");
    }

    /**
     * Whether ClientTag says this player shouldn't get Lunar cosmetics: it has already asked Lunar
     * and they're not on it, or they're a ClientTag user who isn't really running Lunar.
     */
    public static boolean knownNotOnLunar(UUID uuid) {
        try {
            final MethodHandle hidesHandle = hides;
            if (hidesHandle != null && lunarIcon != null && (boolean) hidesHandle.invoke(uuid, lunarIcon)) {
                return true;
            }
            final MethodHandle answered = hasAnswered;
            final MethodHandle color = getLunarColor;
            return answered != null && color != null && (boolean) answered.invoke(uuid) && color.invoke(uuid) == null;
        } catch (Throwable t) {
            Clientmetics.LOGGER.warn("ClientTag lookup failed, not using it any more: {}", t.toString());
            hides = null;
            hasAnswered = null;
            return false;
        }
    }

    /** Joins through ClientTag's spaced-out queue; false if it isn't available (the caller joins itself). */
    public static boolean join(String serverId) throws Exception {
        if (join == null) {
            return false;
        }
        try {
            join.invoke(serverId);
            return true;
        } catch (Exception e) {
            throw e;
        } catch (Throwable t) {
            throw new Exception(t);
        }
    }

    /**
     * ClientTag's Badlion JWT, fetched through its own login/join queue, or null when ClientTag
     * doesn't expose Badlion. Blocking; call from a worker thread.
     */
    public static String badlionJwt(UUID uuid, String name) {
        try {
            if (badlionCached != null) {
                final String cached = (String) badlionCached.invoke();
                if (cached != null) {
                    return cached;
                }
            }
            if (badlionJwt != null) {
                return (String) badlionJwt.invoke(uuid, name);
            }
        } catch (Throwable t) {
            Clientmetics.LOGGER.warn("ClientTag's Badlion login failed, using our own: {}", t.toString());
            badlionJwt = null;
        }
        return null;
    }

    /** Drops ClientTag's cached Badlion JWT too, after a rejection. */
    public static void badlionInvalidate() {
        if (badlionInvalidate == null) {
            return;
        }
        try {
            badlionInvalidate.invoke();
        } catch (Throwable t) {
            badlionInvalidate = null;
        }
    }

    /** ClientTag's full Badlion outfit JSON for these players, or null if it can't provide it. */
    public static JsonObject badlionOutfits(UUID self, String name, List<UUID> players) {
        if (badlionOutfits == null) {
            return null;
        }
        try {
            return (JsonObject) badlionOutfits.invoke(self, name, players);
        } catch (Throwable t) {
            Clientmetics.LOGGER.warn("ClientTag's Badlion lookup failed, using our own: {}", t.toString());
            badlionOutfits = null;
            return null;
        }
    }

    /**
     * This player's Essential outfit (slot to cosmetic id) from ClientTag's existing Essential
     * connection, or null if ClientTag doesn't know one. Returns a copy.
     */
    @SuppressWarnings("unchecked")
    public static Map<String, String> essentialEquipped(UUID uuid) {
        if (essentialEquipped == null) {
            return null;
        }
        try {
            return (Map<String, String>) essentialEquipped.invoke(uuid);
        } catch (Throwable t) {
            Clientmetics.LOGGER.warn("ClientTag's Essential outfit lookup failed, using our own: {}", t.toString());
            essentialEquipped = null;
            return null;
        }
    }

    /**
     * Whether ClientTag keeps a Dawn session up, so this mod can leave Dawn to it rather than
     * signing in a second time. False when ClientTag isn't installed (or is too old to share),
     * or when Dawn is turned off in its settings.
     */
    public static boolean dawnShared() {
        final MethodHandle shares = dawnShares;
        if (shares == null || dawnEquipped == null) {
            return false;
        }
        try {
            return (boolean) shares.invoke();
        } catch (Throwable t) {
            Clientmetics.LOGGER.warn("ClientTag's Dawn sharing isn't readable, using our own: {}", t.toString());
            forgetDawn();
            return false;
        }
    }

    /** Asks ClientTag's Dawn session to track these players too, so one session covers both mods. Client thread. */
    public static void trackDawnAlso(Collection<UUID> players) {
        final MethodHandle track = dawnTrackAlso;
        if (track == null) {
            return;
        }
        try {
            track.invoke(players);
        } catch (Throwable t) {
            Clientmetics.LOGGER.warn("ClientTag's Dawn tracking isn't usable, using our own: {}", t.toString());
            dawnTrackAlso = null;
        }
    }

    /** This player's Dawn outfit (slot to cosmetic slug) from ClientTag's session, or null. */
    @SuppressWarnings("unchecked")
    public static Map<String, String> dawnEquipped(UUID uuid) {
        final MethodHandle equipped = dawnEquipped;
        if (equipped == null) {
            return null;
        }
        try {
            return (Map<String, String>) equipped.invoke(uuid);
        } catch (Throwable t) {
            Clientmetics.LOGGER.warn("ClientTag's Dawn outfit lookup failed, using our own: {}", t.toString());
            forgetDawn();
            return null;
        }
    }

    private static void forgetDawn() {
        dawnShares = null;
        dawnEquipped = null;
        dawnTrackAlso = null;
    }

}
