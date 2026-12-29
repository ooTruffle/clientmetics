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
import com.ootruffle.clientmetics.cosmetic.GalaCosmeticManager;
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
 * Velo Client capes are 64x32-layout images (often animated GIFs) and go through the same path,
 * as do Gala Client capes (PNGs, animated ones as a sheet of frames).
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
        // A cape the Clientmetics server gives this player beats every client's cape. Each client
        // that has a cape for the player wins outright, even while its texture is still loading.
        // Tried one at a time: a lookup can start loading assets, so stop at the first cape.
        Pick pick = serverPick(uuid);
        // Hiding other players' cosmetics: only a Clientmetics cape, no other client's.
        if (PreviewRenderer.hidesOther(uuid)) {
            return pick == null ? null : pick.texture();
        }
        // Your own pick of client (in the settings or on PolyPlus's Capes page) wins if that client has a cape for you.
        final Pick preferred = preferredPick(uuid, catalog);
        if (preferred != null) pick = preferred;
        if (pick == null) pick = badlionPick(uuid);
        if (pick == null) pick = lunarPick(uuid, catalog);
        if (pick == null) pick = dawnPick(uuid);
        if (pick == null) pick = essentialPick(uuid);
        if (pick == null) pick = veloPick(uuid);
        if (pick == null) pick = galaPick(uuid);
        if (pick != null) {
            return pick.texture();
        }
        if (PreviewRenderer.isRendering() || hasLabyModelCape(uuid)) {
            return null;
        }
        final Pick labymod = labyModPick(uuid);
        if (labymod != null) {
            return labymod.texture();
        }
        final Pick aurora = auroraPick(uuid);
        return aurora == null ? null : aurora.texture();
    }

    /** One client's cape for a player: where its texture is, and the colour picked for it (-1 for none). */
    private record Pick(String client, String path, int colour) {
        ResourceLocation texture() {
            return Textures.get(path, Textures.Kind.CLOAK, colour);
        }
    }

    /** A client's cape for a player, for listing (see {@link #clientCapes}). */
    public record ClientCape(String client, ResourceLocation texture) {}

    /**
     * Every enabled client's cape for this player, in the order {@link #capeFor} tries them (so the
     * first is the one shown), for PolyPlus's Capes page. Capes whose texture is still loading are
     * left out. Wardrobe previews and LabyMod's 3D capes aren't included. Render thread only.
     */
    public static java.util.List<ClientCape> clientCapes(UUID uuid) {
        final java.util.List<ClientCape> capes = new java.util.ArrayList<>();
        final Config config = Config.get();
        if (!config.enabled || !config.showCloaks || uuid == null || ServerItemRenderer.wearsElytra(uuid)) {
            return capes;
        }
        if (PreviewRenderer.hidesOther(uuid)) {
            final Pick server = serverPick(uuid);
            final ResourceLocation texture = server == null ? null : server.texture();
            if (texture != null) {
                capes.add(new ClientCape(server.client(), texture));
            }
            return capes;
        }
        final Pick[] picks = {serverPick(uuid), badlionPick(uuid), lunarPick(uuid, Catalog.get()), dawnPick(uuid),
                essentialPick(uuid), veloPick(uuid), galaPick(uuid), hasLabyModelCape(uuid) ? null : labyModPick(uuid),
                auroraPick(uuid)};
        for (Pick pick : picks) {
            if (pick == null) {
                continue;
            }
            final ResourceLocation texture = pick.texture();
            if (texture != null) {
                capes.add(new ClientCape(pick.client(), texture));
            }
        }
        return capes;
    }

    /** The cape from the client you picked to show on you, or null (none picked, not you, or it has none). */
    private static Pick preferredPick(UUID uuid, Catalog catalog) {
        final String preferred = Config.get().preferredCapeClient;
        if (preferred == null || preferred.isEmpty() || !uuid.equals(localPlayer())) {
            return null;
        }
        return switch (preferred) {
            case "Badlion" -> badlionPick(uuid);
            case "Lunar" -> lunarPick(uuid, catalog);
            case "Dawn" -> dawnPick(uuid);
            case "Essential" -> essentialPick(uuid);
            case "Velo" -> veloPick(uuid);
            case "LabyMod" -> hasLabyModelCape(uuid) ? null : labyModPick(uuid);
            case "Aurora" -> auroraPick(uuid);
            case "Gala" -> galaPick(uuid);
            default -> null;
        };
    }

    /** Your own UUID, or null before the game has a session. */
    public static UUID localPlayer() {
        final net.minecraft.client.Minecraft minecraft = net.minecraft.client.Minecraft.getMinecraft();
        return minecraft == null || minecraft.getSession() == null ? null : minecraft.getSession().getProfile().getId();
    }

    private static Pick serverPick(UUID uuid) {
        final RecolourApi.Cape server = PreviewRenderer.isPreviewing() ? null : Recolours.serverCape(uuid);
        return server == null ? null : new Pick("Clientmetics", ServerCapes.path(server, uuid), -1);
    }

    private static Pick badlionPick(UUID uuid) {
        final String badlion = Config.get().badlionOn() && !PreviewRenderer.isPreviewing()
                ? BadlionCosmeticManager.cape(uuid) : null;
        return badlion == null ? null : new Pick("Badlion", badlion, -1);
    }

    private static Pick lunarPick(UUID uuid, Catalog catalog) {
        if (catalog == null || !Config.get().lunarOn()) {
            return null;
        }
        for (EquippedCosmetic cosmetic : PreviewRenderer.outfitFor(uuid)) {
            final Catalog.Entry entry = catalog.entry(cosmetic.id);
            if (entry != null && "cloak".equals(entry.category)) {
                return new Pick("Lunar", entry.resource, Recolours.colour(uuid, "lunar:" + cosmetic.id));
            }
        }
        return null;
    }

    private static Pick dawnPick(UUID uuid) {
        final DawnCatalog dawnCatalog = Config.get().dawnOn() ? DawnCatalog.get() : null;
        final java.util.Collection<String> dawn = dawnCatalog == null ? null : PreviewRenderer.dawnOutfitFor(uuid);
        if (dawn == null) {
            return null;
        }
        for (String slug : dawn) {
            final DawnCatalog.Entry entry = dawnCatalog.entry(slug);
            if (entry != null && "cape".equals(entry.type) && entry.hasReadableTexture()) {
                return new Pick("Dawn", DawnFiles.PREFIX + entry.texture, Recolours.colour(uuid, "dawn:" + slug));
            }
        }
        return null;
    }

    private static Pick essentialPick(UUID uuid) {
        final String essential = essentialCapeTexture(uuid);
        if (essential == null) {
            return null;
        }
        final EssentialCatalog.Entry cape = essentialCape(PreviewRenderer.essentialOutfitFor(uuid));
        return new Pick("Essential", essential, cape == null ? -1 : Recolours.colour(uuid, "essential:" + cape.id));
    }

    /** Velo capes: not while a wardrobe preview overrides the outfit (Velo has no wardrobe here). */
    private static Pick veloPick(UUID uuid) {
        final String velo = Config.get().veloOn() && !PreviewRenderer.isPreviewing() ? VeloCosmeticManager.cape(uuid) : null;
        return velo == null ? null : new Pick("Velo", velo, -1);
    }

    private static Pick labyModPick(UUID uuid) {
        final String labymod = LabyModCosmeticManager.cape(uuid);
        return labymod == null ? null : new Pick("LabyMod", labymod, Recolours.colour(uuid, Recolours.labyModKey(0)));
    }

    private static Pick auroraPick(UUID uuid) {
        final Config config = Config.get();
        final String aurora = config.termsNoticeSeen && config.auroraOn() && !PreviewRenderer.isPreviewing()
                ? AuroraCosmeticManager.cape(uuid) : null;
        return aurora == null ? null : new Pick("Aurora", aurora, -1);
    }

    /** Gala capes: not while a wardrobe preview overrides the outfit (the Gala tab draws its own). */
    private static Pick galaPick(UUID uuid) {
        final Config config = Config.get();
        final String gala = config.termsNoticeSeen && config.galaOn() && !PreviewRenderer.isPreviewing()
                ? GalaCosmeticManager.cape(uuid) : null;
        return gala == null ? null : new Pick("Gala", gala, -1);
    }

    /**
     * Whether this player has a Badlion cape equipped: it takes priority over every other cape.
     * Never in a wardrobe preview: the preview picks the cape there (a Badlion preview's goes
     * through {@link #capeFor} as a flat texture), so the equipped one mustn't replace it.
     */
    public static boolean hasBadlionCape(UUID uuid) {
        final Config config = Config.get();
        return config.enabled && config.badlionOn() && config.showCloaks && uuid != null
                && !PreviewRenderer.isRendering() && !PreviewRenderer.hidesOther(uuid)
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
        // Hiding other players' cosmetics: past a Clientmetics cape, they keep their Minecraft cape.
        if (PreviewRenderer.hidesOther(uuid)) {
            return false;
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
