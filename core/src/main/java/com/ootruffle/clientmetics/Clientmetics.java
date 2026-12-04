package com.ootruffle.clientmetics;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Shows the Lunar Client cosmetics other players have equipped, so a player without Lunar sees
 * what Lunar users see.
 * <ul>
 *     <li>Who wears what comes from Lunar's game websocket
 *     ({@link com.ootruffle.clientmetics.cosmetic.CosmeticManager}).</li>
 *     <li>Models and textures are read from the user's own Lunar install
 *     ({@link com.ootruffle.clientmetics.asset.Catalog}); none are bundled with this mod.</li>
 *     <li>Drawing happens in each Minecraft version's player render layer and cape hook (its
 *     {@code render} package).</li>
 * </ul>
 * Dawn Client cosmetics work the same way: who wears what comes from Dawn's gateway
 * ({@link com.ootruffle.clientmetics.cosmetic.DawnCosmeticManager}), and the files from the user's
 * Dawn install or Dawn's public asset host ({@link com.ootruffle.clientmetics.asset.DawnCatalog}).
 * <p>
 * It only shows cosmetics players own and have equipped; it never unlocks anything.
 * <p>
 * This is the part every Minecraft version shares. Each version's entrypoint
 * ({@code ClientmeticsMod}) sets its {@link com.ootruffle.clientmetics.platform.Game} and runs
 * the client tick.
 */
public final class Clientmetics {

    public static final Logger LOGGER = LogManager.getLogger("Clientmetics");

    /** Which account a wardrobe command asked to show. */
    public enum WardrobeRequest {
        /** Whatever the wardrobe showed last ({@code /lunarwardrobe}). */
        LAST,
        DAWN,
        ESSENTIAL
    }

    private static volatile WardrobeRequest wardrobeRequest;

    private Clientmetics() {}

    /**
     * Opens the Lunar Wardrobe on the next tick: commands run while the chat screen is still
     * closing, which would close the wardrobe straight away.
     */
    public static void openWardrobe() {
        wardrobeRequest = WardrobeRequest.LAST;
    }

    /** Like {@link #openWardrobe()}, showing your Dawn account ({@code /dawnwardrobe}). */
    public static void openDawnWardrobe() {
        wardrobeRequest = WardrobeRequest.DAWN;
    }

    /** Like {@link #openWardrobe()}, showing your Essential account ({@code /essentialwardrobe}). */
    public static void openEssentialWardrobe() {
        wardrobeRequest = WardrobeRequest.ESSENTIAL;
    }

    /** The wardrobe asked for since the last call, or null. Client thread. */
    public static WardrobeRequest takeWardrobeRequest() {
        final WardrobeRequest request = wardrobeRequest;
        wardrobeRequest = null;
        return request;
    }

}
