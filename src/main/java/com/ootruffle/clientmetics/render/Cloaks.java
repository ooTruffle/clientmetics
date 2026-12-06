package com.ootruffle.clientmetics.render;

import com.ootruffle.clientmetics.Config;
import com.ootruffle.clientmetics.asset.Assets;
import com.ootruffle.clientmetics.asset.Catalog;
import com.ootruffle.clientmetics.asset.DawnCatalog;
import com.ootruffle.clientmetics.asset.DawnFiles;
import com.ootruffle.clientmetics.asset.EssentialCatalog;
import com.ootruffle.clientmetics.asset.ServerCapes;
import com.ootruffle.clientmetics.asset.Textures;
import com.ootruffle.clientmetics.cosmetic.AuroraCosmeticManager;
import com.ootruffle.clientmetics.cosmetic.BadlionCosmeticManager;
import com.ootruffle.clientmetics.cosmetic.EquippedCosmetic;
import com.ootruffle.clientmetics.cosmetic.LabyModCosmeticManager;
import com.ootruffle.clientmetics.cosmetic.EssentialSnapshot;
import com.ootruffle.clientmetics.cosmetic.Recolours;
import com.ootruffle.clientmetics.cosmetic.VeloCosmeticManager;
import com.ootruffle.clientmetics.model.GeoCosmetic;
import com.ootruffle.clientmetics.net.RecolourApi;
import java.util.UUID;
import net.minecraft.util.ResourceLocation;

/**
 * Lunar cloaks drawn through the vanilla cape layer: the player's cape texture is swapped for the
 * cloak's current animation frame, so the vanilla rules still apply (the player's own cape
 * setting, invisibility, and so on). Cloth cloaks are drawn as ordinary capes.
 * <p>
 * Dawn cloaks use the same 22x17 cape layout, so they go through the same path. Only the WebP
 * ones can be shown: most Dawn cloaks are animated AVIF, which Java can't decode.
 * <p>
 * Velo Client capes are 64x32-layout images (often animated GIFs) and go through the same path.
 */
public final class Cloaks {

    private Cloaks() {}

    /** The cloak texture to draw for this player, or null for their normal cape. Render thread only. */
    public static ResourceLocation capeFor(UUID uuid) {
        final Config config = Config.get();
        final Catalog catalog = Catalog.get();
        if (!config.enabled || uuid == null) {
            return null;
        }
        // An elytra from the Clientmetics server takes the cape's place, as in later versions.
        if (ServerItemRenderer.wearsElytra(uuid)) {
            return null;
        }
        if (PreviewRenderer.isBadlionPreview(uuid)) {
            final String cape = PreviewRenderer.badlionCape();
            return cape == null ? null : Textures.get(cape, Textures.Kind.CLOAK);
        }
        if (PreviewRenderer.isAuroraPreview(uuid)) {
            final String cape = PreviewRenderer.auroraCape();
            return cape == null ? null : Textures.get(ServerCapes.ownPath(cape), Textures.Kind.CLOAK);
        }
        final var preview = PreviewRenderer.labyModPreview(uuid);
        if (preview != null) {
            return preview.cape() == null || preview.models().stream().anyMatch(LabyModRenderer::hasRenderableCape)
                    ? null : Textures.get(preview.cape(), Textures.Kind.CLOAK,
                            Recolours.colour(uuid, Recolours.labyModKey(0)));
        }
        if (!config.showCloaks) {
            return null;
        }
        // A cape the Clientmetics server gives this player beats every client's cape.
        final RecolourApi.Cape server = PreviewRenderer.isPreviewing() ? null : Recolours.serverCape(uuid);
        if (server != null) {
            return Textures.get(ServerCapes.path(server, uuid), Textures.Kind.CLOAK);
        }
        final String badlion = config.badlionOn() && !PreviewRenderer.isPreviewing()
                ? BadlionCosmeticManager.cape(uuid) : null;
        if (badlion != null) {
            return Textures.get(badlion, Textures.Kind.CLOAK);
        }
        if (catalog != null && config.lunarOn()) {
            for (EquippedCosmetic cosmetic : PreviewRenderer.outfitFor(uuid)) {
                final Catalog.Entry entry = catalog.entry(cosmetic.id);
                if (entry != null && "cloak".equals(entry.category)) {
                    return Textures.get(entry.resource, Textures.Kind.CLOAK, Recolours.colour(uuid, "lunar:" + cosmetic.id));
                }
            }
        }
        final DawnCatalog dawnCatalog = config.dawnOn() ? DawnCatalog.get() : null;
        final java.util.Collection<String> dawn = dawnCatalog == null ? null : PreviewRenderer.dawnOutfitFor(uuid);
        if (dawn != null) {
            for (String slug : dawn) {
                final DawnCatalog.Entry entry = dawnCatalog.entry(slug);
                if (entry != null && "cape".equals(entry.type) && entry.hasReadableTexture()) {
                    return Textures.get(DawnFiles.PREFIX + entry.texture, Textures.Kind.CLOAK,
                            Recolours.colour(uuid, "dawn:" + slug));
                }
            }
        }
        final String essential = essentialCapeTexture(uuid);
        if (essential != null) {
            final EssentialCatalog.Entry cape = essentialCape(PreviewRenderer.essentialOutfitFor(uuid));
            return Textures.get(essential, Textures.Kind.CLOAK, cape == null ? -1 : Recolours.colour(uuid, "essential:" + cape.id));
        }
        // Velo capes: not while a wardrobe preview overrides the outfit (Velo has no wardrobe here).
        final String velo = config.veloOn() && !PreviewRenderer.isPreviewing() ? VeloCosmeticManager.cape(uuid) : null;
        if (velo != null) {
            return Textures.get(velo, Textures.Kind.CLOAK);
        }
        if (PreviewRenderer.isRendering() || hasLabyModelCape(uuid)) {
            return null;
        }
        final String labymod = LabyModCosmeticManager.cape(uuid);
        if (labymod != null) {
            return Textures.get(labymod, Textures.Kind.CLOAK, Recolours.colour(uuid, Recolours.labyModKey(0)));
        }
        final String aurora = config.termsNoticeSeen && config.auroraOn() && !PreviewRenderer.isPreviewing()
                ? AuroraCosmeticManager.cape(uuid) : null;
        return aurora == null ? null : Textures.get(aurora, Textures.Kind.CLOAK);
    }

    /**
     * Whether this player has a Badlion cape equipped: it takes priority over every other cape.
     * Never in a wardrobe preview: the preview picks the cape there (a Badlion preview's goes
     * through {@link #capeFor} as a flat texture), so the equipped one mustn't replace it.
     */
    public static boolean hasBadlionCape(UUID uuid) {
        final Config config = Config.get();
        return config.enabled && config.badlionOn() && config.showCloaks && uuid != null
                && !PreviewRenderer.isRendering()
                && !hasServerCape(uuid) && BadlionCosmeticManager.capeCosmetic(uuid) != null;
    }

    /** Whether the Clientmetics server gives this player a cape (outside wardrobe previews). */
    public static boolean hasServerCape(UUID uuid) {
        return !PreviewRenderer.isPreviewing() && Recolours.serverCape(uuid) != null;
    }

    private static boolean hasLabyModelCape(UUID uuid) {
        return LabyModCosmeticManager.models(uuid).stream().anyMatch(LabyModRenderer::hasRenderableCape);
    }

    /** The equipped Essential CAPE-slot cosmetic (which may be a Minecraft cape or "Cape Disabled"), or null. */
    private static EssentialCatalog.Entry essentialCape(EssentialSnapshot snapshot) {
        final EssentialCatalog catalog = EssentialCatalog.get();
        if (snapshot == null || catalog == null) {
            return null;
        }
        for (String cosmeticId : snapshot.equipped.values()) {
            final EssentialCatalog.Entry entry = catalog.entry(cosmeticId);
            if (entry != null && "CAPE".equals(entry.type)) {
                return entry;
            }
        }
        return null;
    }

    /**
     * The texture path of this player's Essential cape, or null (none, or still loading). Every
     * Essential cape uses the vanilla cape's box and 64x32 layout (animated ones as a strip of such
     * frames), so it goes through the vanilla cape layer like a Lunar cloak: it swings like a cape
     * and cape mods (WaveyCapes) draw it too.
     */
    private static String essentialCapeTexture(UUID uuid) {
        if (!Config.get().essentialOn()) {
            return null;
        }
        final EssentialSnapshot snapshot = PreviewRenderer.essentialOutfitFor(uuid);
        final EssentialCatalog.Entry entry = essentialCape(snapshot);
        if (entry == null || !EssentialCatalog.isWearable(entry)) {
            return null;
        }
        // The geometry load registers the frame size and resolves the colour variant, off-thread.
        final GeoCosmetic geo = Assets.get("geo", GeoCosmetic.essentialKey(entry.id, snapshot.variantOf(entry.id)),
                GeoCosmetic::load);
        return geo == null ? null : geo.texturePath;
    }

    /**
     * Whether the vanilla cape must be hidden when {@link #capeFor} has nothing: Essential's "Cape
     * Disabled", or an Essential cape whose texture is still loading (so the player's Minecraft cape
     * doesn't flash up first). A Minecraft cape picked in Essential is left to the vanilla layer,
     * which already shows the player's real Minecraft cape.
     */
    public static boolean hidesVanillaCape(UUID uuid) {
        final Config config = Config.get();
        if (config.enabled && uuid != null && ServerItemRenderer.wearsElytra(uuid)) {
            return true;
        }
        if (!config.enabled || !config.showCloaks || uuid == null) {
            return false;
        }
        // A server cape owns the slot too: no flash of the Minecraft cape while it downloads.
        if (hasServerCape(uuid)) {
            return true;
        }
        // A Badlion cape owns the slot: don't fall back to the vanilla cape while it loads.
        if (hasBadlionCape(uuid)) {
            return true;
        }
        if (!PreviewRenderer.isRendering() && hasLabyModelCape(uuid)) {
            return true;
        }
        if (!config.essentialOn()) {
            return false;
        }
        final EssentialCatalog.Entry entry = essentialCape(PreviewRenderer.essentialOutfitFor(uuid));
        return entry != null && !entry.isMojangCape();
    }

}
