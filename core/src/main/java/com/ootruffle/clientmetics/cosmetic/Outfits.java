package com.ootruffle.clientmetics.cosmetic;

import com.ootruffle.clientmetics.Config;
import com.ootruffle.clientmetics.asset.AssetFiles;
import com.ootruffle.clientmetics.asset.Assets;
import com.ootruffle.clientmetics.asset.Catalog;
import com.ootruffle.clientmetics.asset.DawnCatalog;
import com.ootruffle.clientmetics.asset.DawnFiles;
import com.ootruffle.clientmetics.asset.EssentialCatalog;
import com.ootruffle.clientmetics.asset.Textures;
import com.ootruffle.clientmetics.model.GeoCosmetic;
import com.ootruffle.clientmetics.model.ObjModel;
import java.util.Collection;
import java.util.List;

/**
 * What an outfit needs drawn, the same on every Minecraft version: loading its files ahead of
 * time, which slots each setting shows, and which Essential bones the rest of the outfit hides.
 * Each version's {@code CosmeticRenderer} draws the result.
 */
public final class Outfits {

    private Outfits() {}

    /** Starts loading what an outfit needs, so it's ready by the time the player is drawn. Any thread. */
    public static void preload(List<EquippedCosmetic> outfit) {
        final Catalog catalog = Catalog.get();
        if (catalog == null) {
            return;
        }
        for (EquippedCosmetic c : outfit) {
            final Catalog.Entry entry = catalog.entry(c.id);
            if (entry == null) {
                continue;
            }
            if ("cloak".equals(entry.category)) {
                Textures.preload(entry.resource, Textures.Kind.CLOAK);
            } else if (entry.geckolib) {
                final GeoCosmetic geo = geo(entry);
                if (geo != null) {
                    Textures.preload(geo.texturePath, Textures.Kind.MODEL);
                }
            } else {
                final Catalog.ModelSettings settings = catalog.model(entry.modelName);
                if (settings != null) {
                    obj(settings);
                    Textures.preload(entry.resource, Textures.Kind.MODEL);
                }
            }
        }
    }

    /** Starts loading what a Dawn outfit (cosmetic slugs) needs. Any thread. */
    public static void preloadDawn(Collection<String> slugs) {
        final DawnCatalog catalog = DawnCatalog.get();
        if (catalog == null) {
            return;
        }
        for (String slug : slugs) {
            final DawnCatalog.Entry entry = catalog.entry(slug);
            if (entry == null || !entry.hasReadableTexture()) {
                continue;
            }
            if ("cape".equals(entry.type)) {
                Textures.preload(DawnFiles.PREFIX + entry.texture, Textures.Kind.CLOAK);
            } else if (entry.geo != null && dawnTypeShown(entry.type, Config.get())) {
                final GeoCosmetic geo = Assets.get("geo", GeoCosmetic.dawnKey(slug), GeoCosmetic::load);
                if (geo != null) {
                    Textures.preload(geo.texturePath, Textures.Kind.MODEL);
                }
            }
        }
    }

    /** Whether this Dawn type is one this mod draws as a model, and its setting is on. */
    public static boolean dawnTypeShown(String type, Config config) {
        switch (type) {
            case "hat":
            case "face":
                return config.showHats;
            case "back":
            case "arm":
            case "boot":
                return config.showBodywear;
            case "wing":
            case "pet":
            case "aura":
                return config.showGeckolib;
            default:
                return false; // Cloaks go through the cape hook; shields, trims and emotes aren't supported.
        }
    }

    /** Whether this Essential slot is drawn as a model, and its setting is on. Capes go through the cape hook ({@code Cloaks}). */
    public static boolean essentialTypeShown(String type, Config config) {
        if (type == null) {
            return false;
        }
        switch (type) {
            case "HAT":
            case "HEAD":
            case "FACE":
            case "EARS":
                return config.showHats;
            case "WINGS":
            case "PET":
            case "TAIL":
            case "EFFECT":
                return config.showGeckolib;
            case "SUITS":
            case "TOP":
            case "SKIRT":
            case "PANTS":
            case "SHOES":
            case "BACK":
            case "ARMS":
            case "SHOULDERS":
            case "FULL_BODY":
            case "ACCESSORY":
                return config.showBodywear;
            // Capes are drawn by the vanilla cape layer with Essential's texture (see Cloaks), so
            // they swing like capes and cape mods draw them; only their files are loaded here.
            case "CAPE":
                return config.showCloaks;
            default:
                return false; // Emotes and icons aren't worn.
        }
    }

    /** Starts loading what an Essential outfit needs. Any thread; the downloads happen on the asset pool. */
    public static void preloadEssential(EssentialSnapshot snapshot) {
        final EssentialCatalog catalog = EssentialCatalog.get();
        if (catalog == null || snapshot == null) {
            return;
        }
        for (String cosmeticId : snapshot.equipped.values()) {
            final EssentialCatalog.Entry entry = catalog.entry(cosmeticId);
            if (!EssentialCatalog.isWearable(entry)) {
                continue; // Emotes, BASE_* defaults and unresolved cape hashes: nothing to fetch.
            }
            final String id = entry.id;
            final String variant = snapshot.variantOf(id);
            if (!essentialTypeShown(entry.type, Config.get())) {
                continue;
            }
            // Fetching a cosmetic's files is a network call, so keep it off the socket thread.
            Assets.EXECUTOR.execute(() -> {
                final GeoCosmetic geo = Assets.get("geo", GeoCosmetic.essentialKey(id, variant), GeoCosmetic::load);
                if (geo != null && !geo.isEmptyModel()) {
                    Textures.preload(geo.texturePath, "CAPE".equals(geo.type) ? Textures.Kind.CLOAK : Textures.Kind.MODEL);
                }
            });
        }
    }

    public static ObjModel obj(Catalog.ModelSettings settings) {
        return Assets.get("obj", settings.objPath(), path -> ObjModel.parse(AssetFiles.read(path)));
    }

    public static GeoCosmetic geo(Catalog.Entry entry) {
        return Assets.get("geo", entry.resource, GeoCosmetic::load);
    }

    /** Body groups in Essential's {@code COSMETIC_BONE_HIDING} rules, and the bones that start each. */
    private static final java.util.Map<String, String[]> BONE_GROUPS = new java.util.HashMap<>();
    static {
        BONE_GROUPS.put("head", new String[]{"head"});
        BONE_GROUPS.put("body", new String[]{"body"});
        BONE_GROUPS.put("arms", new String[]{"arm_right", "arm_left"});
        BONE_GROUPS.put("legs", new String[]{"leg_right", "leg_left"});
    }

    /**
     * Bones of one Essential cosmetic to leave out, given the rest of the outfit: what other worn
     * cosmetics hide of it ({@code EXTERNAL_HIDDEN_BONE}), and the parts of it that hide under
     * them ({@code COSMETIC_BONE_HIDING}). Without these, two clothes on the same surface (a
     * hoodie over a maid outfit) are both drawn and fight. Also the sides the wearer didn't pick,
     * for a cosmetic worn on one side only. Null when nothing is hidden.
     */
    public static java.util.Set<String> hiddenBones(EssentialSnapshot outfit, String id, GeoCosmetic geo) {
        java.util.Set<String> out = null;
        if (!geo.sideBones.isEmpty()) {
            String side = outfit.sideOf(id);
            if (side == null || !geo.sideBones.containsKey(side)) {
                side = geo.fallbackSide();
            }
            for (java.util.Map.Entry<String, java.util.Set<String>> e : geo.sideBones.entrySet()) {
                if (!e.getKey().equals(side)) {
                    if (out == null) {
                        out = new java.util.HashSet<>();
                    }
                    out.addAll(e.getValue());
                }
            }
        }
        for (String other : outfit.equipped.values()) {
            if (other.equals(id)) {
                continue;
            }
            final java.util.Set<String> groups = geo.hiddenUnder.get(other);
            if (groups != null) {
                for (String group : groups) {
                    final String[] bones = BONE_GROUPS.get(group);
                    if (bones != null) {
                        if (out == null) {
                            out = new java.util.HashSet<>();
                        }
                        out.addAll(java.util.Arrays.asList(bones));
                    }
                }
            }
            final GeoCosmetic otherGeo = Assets.get("geo", GeoCosmetic.essentialKey(other, outfit.variantOf(other)),
                    GeoCosmetic::load);
            final java.util.Set<String> external = otherGeo == null ? null : otherGeo.hidesBonesOf.get(id);
            if (external != null) {
                if (out == null) {
                    out = new java.util.HashSet<>();
                }
                out.addAll(external);
            }
        }
        return out;
    }

}
