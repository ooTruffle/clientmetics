package com.ootruffle.clientmetics.render;

import com.ootruffle.clientmetics.asset.Catalog;
import com.ootruffle.clientmetics.cosmetic.CosmeticManager;
import com.ootruffle.clientmetics.cosmetic.DawnCosmeticManager;
import com.ootruffle.clientmetics.cosmetic.DawnCosmeticSnapshot;
import com.ootruffle.clientmetics.cosmetic.EquippedCosmetic;
import com.ootruffle.clientmetics.cosmetic.EssentialCosmeticManager;
import com.ootruffle.clientmetics.cosmetic.EssentialSnapshot;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * What a wardrobe preview shows: the outfit drawn in place of the player's own, and how it's
 * framed. Each version's {@code PreviewRenderer} draws the player between {@link #begin} and
 * {@link #end}; its cosmetic renderer and cape hooks ask here what the player wears, so a preview
 * shows the override and everyone else (and the player outside previews) their real outfit.
 * <p>
 * While a preview is drawn, armor no longer hides cosmetics. Render thread only.
 */
public final class Preview {

    /** How a preview frames the player: which height is centred and how much it zooms. */
    public static final class Framing {
        /** Centred height, as a fraction of the player's height (0 = feet, 1 = top of the head). */
        public final float focus;
        /** 1 = the whole player fits the box's height. */
        public final float zoom;
        /** Degrees; 0 faces the viewer, 180 shows the back. */
        public final float yaw;

        public Framing(float focus, float zoom, float yaw) {
            this.focus = focus;
            this.zoom = zoom;
            this.yaw = yaw;
        }
    }

    public static final Framing FULL = new Framing(0.52f, 0.86f, 25);
    private static final Framing HEAD = new Framing(0.9f, 2.2f, 30);
    private static final Framing TORSO = new Framing(0.6f, 1.8f, 20);
    private static final Framing BACK = new Framing(0.62f, 1.35f, 205);
    private static final Framing WINGS = new Framing(0.62f, 1.05f, 215);
    private static final Framing FEET = new Framing(0.15f, 2.4f, 30);
    private static final Framing PET = new Framing(0.7f, 1.2f, 35);
    /** A shoulder companion: the upper body, wide enough for whatever sits beside it. */
    public static final Framing SHOULDER = new Framing(0.62f, 1.45f, 25);

    /**
     * An outfit to draw a preview in, and its framing. Made by a {@link WardrobeSource}: the whole
     * equipped outfit for the big preview, or a single cosmetic for a card.
     */
    public static final class Outfit {
        /** Lunar cosmetics, or null for the player's real outfit (nothing overridden). */
        final List<EquippedCosmetic> lunar;
        /** Dawn slugs drawn with {@link #lunar}; empty for Lunar previews. */
        final Collection<String> dawn;
        /** The Essential outfit, or null for the player's real one. */
        final EssentialSnapshot essential;
        /** This mod's own models (by {@link WardrobeSource.Item#key}) to draw instead of the config's, or null. */
        final Set<String> own;
        public final Framing framing;

        private Outfit(List<EquippedCosmetic> lunar, Collection<String> dawn, EssentialSnapshot essential,
                       Set<String> own, Framing framing) {
            this.lunar = lunar;
            this.dawn = dawn;
            this.essential = essential;
            this.own = own;
            this.framing = framing;
        }

        /** Wearing {@code outfit} (null = their real outfit), and no Dawn cosmetics. */
        public static Outfit lunar(List<EquippedCosmetic> outfit, Framing framing) {
            return new Outfit(outfit, outfit == null ? null : Collections.<String>emptyList(), null, null, framing);
        }

        /** Wearing only these Dawn cosmetics (by slug), and no Lunar ones. */
        public static Outfit dawn(Collection<String> slugs, Framing framing) {
            return new Outfit(Collections.<EquippedCosmetic>emptyList(),
                    slugs == null ? Collections.<String>emptyList() : slugs, null, null, framing);
        }

        /** Wearing the supplied Essential snapshot (null = their real Essential outfit), and nothing from Lunar or Dawn. */
        public static Outfit essential(EssentialSnapshot outfit, Framing framing) {
            return new Outfit(Collections.<EquippedCosmetic>emptyList(), Collections.<String>emptyList(), outfit, null, framing);
        }

        /** Wearing none of the accounts' cosmetics, only these of this mod's own models. */
        public static Outfit own(Set<String> keys, Framing framing) {
            return new Outfit(Collections.<EquippedCosmetic>emptyList(), Collections.<String>emptyList(), null, keys, framing);
        }
    }

    private static Outfit current;
    private static UUID overrideFor;
    private static boolean rendering;

    private Preview() {}

    /** Starts drawing {@code player}'s preview wearing {@code outfit}. Pair with {@link #end}. */
    public static void begin(Outfit outfit, UUID player) {
        current = outfit;
        overrideFor = outfit.lunar == null ? null : player;
        rendering = true;
    }

    public static void end() {
        current = null;
        overrideFor = null;
        rendering = false;
    }

    private static Outfit overrideFor(UUID uuid) {
        final Outfit o = current;
        return o != null && uuid != null && uuid.equals(overrideFor) ? o : null;
    }

    /** The outfit to draw for this player: a preview's override, or what Lunar says they wear. */
    public static List<EquippedCosmetic> outfitFor(UUID uuid) {
        final Outfit o = overrideFor(uuid);
        return o != null ? o.lunar : CosmeticManager.outfit(uuid);
    }

    /** The Dawn slugs to draw for this player: a preview's override, or what Dawn says they wear (null if nothing). */
    public static Collection<String> dawnOutfitFor(UUID uuid) {
        final Outfit o = overrideFor(uuid);
        if (o != null) {
            return o.dawn;
        }
        final DawnCosmeticSnapshot snapshot = DawnCosmeticManager.outfit(uuid);
        return snapshot == null ? null : snapshot.equipped.values();
    }

    /** The Essential outfit to draw for this player, or null if they aren't known to be on Essential. */
    public static EssentialSnapshot essentialOutfitFor(UUID uuid) {
        final Outfit o = overrideFor(uuid);
        return o != null && o.essential != null ? o.essential : EssentialCosmeticManager.outfit(uuid);
    }

    /** Whether to draw one of this mod's own models: a Clientmetics-tab preview's pick, else {@code configured}. */
    public static boolean showsOwn(String key, boolean configured) {
        final Outfit o = current;
        return o != null && o.own != null ? o.own.contains(key) : configured;
    }

    /** Whether a preview with an outfit override is being drawn (armor shouldn't hide cosmetics in previews). */
    public static boolean isPreviewing() {
        return overrideFor != null;
    }

    /** Whether any wardrobe preview is being drawn right now (nametags are hidden then). */
    public static boolean isRendering() {
        return rendering;
    }

    /** The framing that shows this kind of Dawn cosmetic best ({@code DawnCatalog.Entry.type}). */
    public static Framing framingForDawn(String type) {
        if (type == null) {
            return FULL;
        }
        switch (type) {
            case "hat":
            case "face":
                return HEAD;
            case "cape":
            case "back":
                return BACK;
            case "wing":
                return WINGS;
            case "arm":
            case "shield":
                return TORSO;
            case "boot":
                return FEET;
            case "pet":
                return PET;
            default:
                return FULL;
        }
    }

    /** The framing that shows this kind of Essential cosmetic best. */
    public static Framing framingForEssential(String type) {
        if (type == null) return FULL;
        switch (type.toUpperCase(Locale.ROOT)) {
            case "HAT": case "HEAD": case "FACE": case "EARS": return HEAD;
            case "CAPE": case "BACK": case "TAIL": return BACK;
            case "WINGS": return WINGS;
            case "ARMS": case "SHOULDERS": case "TOP": case "SUITS": case "FULL_BODY": return TORSO;
            case "SHOES": case "PANTS": case "SKIRT": return FEET;
            case "PET": return PET;
            default: return FULL;
        }
    }

    /** The framing that shows this kind of cosmetic best. */
    public static Framing framingFor(Catalog.Entry entry) {
        if (entry == null) {
            return FULL;
        }
        switch (entry.category) {
            case "hat":
            case "mask":
            case "glasses":
            case "bandanna":
                return HEAD;
            case "cloak":
            case "backpack":
                return BACK;
            case "dragon_wings":
                return WINGS;
            case "bodywear":
            case "neckwear":
            case "belts":
            case "suits":
            case "wristwear":
                return TORSO;
            case "shoes":
                return FEET;
            case "pet":
            case "companion":
                return PET;
            default:
                return FULL;
        }
    }

}
