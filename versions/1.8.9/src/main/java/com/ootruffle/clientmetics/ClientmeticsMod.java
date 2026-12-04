package com.ootruffle.clientmetics;

import com.ootruffle.clientmetics.asset.MemoryJanitor;
import com.ootruffle.clientmetics.asset.GpuTextures;
import com.ootruffle.clientmetics.compat.ClientTagCompat;
import com.ootruffle.clientmetics.compat.EssentialCompat;
import com.ootruffle.clientmetics.compat.OneConfigCompat;
import com.ootruffle.clientmetics.cosmetic.CosmeticManager;
import com.ootruffle.clientmetics.cosmetic.DawnCosmeticManager;
import com.ootruffle.clientmetics.platform.LegacyGame;
import net.minecraft.client.Minecraft;
import net.ornithemc.osl.entrypoints.api.ModInitializer;

/**
 * The 1.8.9 entrypoint: sets up the shared code (see {@link Clientmetics}) on this version and
 * runs the client tick.
 */
public final class ClientmeticsMod implements ModInitializer {

    @Override
    public void init() {
        com.ootruffle.clientmetics.platform.Game.set(new LegacyGame());
        Config.load();
        OneConfigCompat.init();
        ClientTagCompat.init();
        EssentialCompat.init();
        com.ootruffle.clientmetics.compat.HostClients.init();
        // The catalogues are loaded once the first-launch warning has been accepted (see Consent).
        Clientmetics.LOGGER.info("Clientmetics initialised");
        if (com.ootruffle.clientmetics.cosmetic.LocalUnlock.ENABLED) {
            Clientmetics.LOGGER.warn("Local unlock is on (-D{}=true): every cosmetic can be worn, but only this client sees it."
                    + " Outfit changes are not sent to Lunar, Dawn or Essential.", com.ootruffle.clientmetics.cosmetic.LocalUnlock.PROPERTY);
        }
    }

    /** The wardrobe screen (drawn with PolyCompose). */
    public static net.minecraft.client.gui.GuiScreen wardrobeScreen() {
        return com.ootruffle.clientmetics.compat.compose.ComposeWardrobe.create();
    }

    /**
     * Opens the wardrobe. If PolyCompose can't make or open it (say, a version this mod wasn't
     * built against), says so in the log and chat instead of taking the game down from the client
     * tick. ({@code -Dpolycompose.ui.disable} doesn't land here: PolyCompose refuses the screen
     * itself, with its own chat message.)
     */
    private static void openWardrobeScreen() {
        final Minecraft mc = Minecraft.getMinecraft();
        try {
            mc.displayGuiScreen(wardrobeScreen());
        } catch (Throwable t) {
            Clientmetics.LOGGER.error("Couldn't open the wardrobe (PolyCompose {} is installed; Clientmetics needs 3.0 or newer)",
                    net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer("polycompose")
                            .map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("?"), t);
            if (!(mc.currentScreen instanceof net.minecraft.client.gui.GuiMainMenu)) {
                mc.displayGuiScreen(null);
            }
            if (mc.thePlayer != null) {
                mc.thePlayer.addChatMessage(new net.minecraft.util.ChatComponentText(
                        "§c[Clientmetics] Couldn't open the wardrobe: " + t + ". See the log for details."));
            }
        }
    }

    /** End of every client tick (see {@code MinecraftMixin}). */
    public static void onClientTick() {
        final Clientmetics.WardrobeRequest request = Clientmetics.takeWardrobeRequest();
        if (request != null) {
            final boolean dawn = request == Clientmetics.WardrobeRequest.DAWN;
            final boolean essential = request == Clientmetics.WardrobeRequest.ESSENTIAL;
            if (Consent.accepted()) {
                if (dawn && com.ootruffle.clientmetics.render.WardrobeSource.DAWN.available()) {
                    com.ootruffle.clientmetics.render.WardrobeSource.select(com.ootruffle.clientmetics.render.WardrobeSource.DAWN);
                } else if (essential && com.ootruffle.clientmetics.render.WardrobeSource.ESSENTIAL.available()) {
                    com.ootruffle.clientmetics.render.WardrobeSource.select(com.ootruffle.clientmetics.render.WardrobeSource.ESSENTIAL);
                }
                openWardrobeScreen();
            } else {
                // The wardrobe talks to Lunar: ask the first-launch question (again) instead.
                Consent.askAgain();
            }
        }
        DevAutotest.onClientTick();
        // Nothing is loaded or connects anywhere until the first-launch warning has been accepted.
        Consent.onClientTick();
        com.ootruffle.clientmetics.update.Updater.onClientTick();
        GpuTextures.onTick();
        MemoryJanitor.onClientTick();
        OneConfigCompat.onClientTick();
        CosmeticManager.onClientTick();
        DawnCosmeticManager.onClientTick();
        com.ootruffle.clientmetics.cosmetic.EssentialCosmeticManager.onClientTick();
        com.ootruffle.clientmetics.cosmetic.VeloCosmeticManager.onClientTick();
        com.ootruffle.clientmetics.cosmetic.Recolours.onClientTick();
        com.ootruffle.clientmetics.render.BellCollar.onClientTick();
    }

}
