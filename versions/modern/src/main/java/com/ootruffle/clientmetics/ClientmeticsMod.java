package com.ootruffle.clientmetics;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.CommandDispatcher;
import com.ootruffle.clientmetics.asset.GpuTextures;
import com.ootruffle.clientmetics.asset.MemoryJanitor;
import com.ootruffle.clientmetics.compat.ClientTagCompat;
import com.ootruffle.clientmetics.compat.EssentialCompat;
import com.ootruffle.clientmetics.compat.HostClients;
import com.ootruffle.clientmetics.compat.OneConfigCompat;
import com.ootruffle.clientmetics.cosmetic.CosmeticManager;
import com.ootruffle.clientmetics.cosmetic.DawnCosmeticManager;
import com.ootruffle.clientmetics.cosmetic.EssentialCosmeticManager;
import com.ootruffle.clientmetics.cosmetic.EssentialDiagnostics;
import com.ootruffle.clientmetics.cosmetic.LocalUnlock;
import com.ootruffle.clientmetics.cosmetic.Recolours;
import com.ootruffle.clientmetics.cosmetic.VeloCosmeticManager;
import com.ootruffle.clientmetics.platform.Game;
import com.ootruffle.clientmetics.platform.ModernGame;
import com.ootruffle.clientmetics.render.BellCollar;
import com.ootruffle.clientmetics.render.CosmeticRenderer;
import com.ootruffle.clientmetics.render.WardrobeSource;
import com.ootruffle.clientmetics.update.Updater;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.LivingEntityRenderLayerRegistrationCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.network.chat.Component;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

/**
 * The modern Fabric entrypoint: sets up the shared code (see {@link Clientmetics}) on this
 * version, adds the cosmetics layer to the player renderers, registers the wardrobe commands and
 * runs the client tick.
 */
public final class ClientmeticsMod implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        Game.set(new ModernGame());
        Config.load();
        OneConfigCompat.init();
        ClientTagCompat.init();
        EssentialCompat.init();
        HostClients.init();
        // Both player renderers (wide and slim arms), and mannequins, which draw the same way but
        // never wear anything (CosmeticRenderer only draws for players it has data for).
        LivingEntityRenderLayerRegistrationCallback.EVENT.register((type, renderer, helper, context) -> {
            if (renderer instanceof AvatarRenderer<?> avatar) {
                helper.register(new CosmeticRenderer(avatar));
            }
        });
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registry) -> registerCommands(dispatcher));
        ClientTickEvents.END_CLIENT_TICK.register(mc -> onClientTick());
        // The catalogues are loaded once the first-launch warning has been accepted (see Consent).
        Clientmetics.LOGGER.info("Clientmetics initialised");
        if (LocalUnlock.ENABLED) {
            Clientmetics.LOGGER.warn("Local unlock is on (-D{}=true): every cosmetic can be worn, but only this client sees it."
                    + " Outfit changes are not sent to Lunar, Dawn or Essential.", LocalUnlock.PROPERTY);
        }
    }

    /**
     * {@code /lunarwardrobe}, {@code /dawnwardrobe}, {@code /essentialwardrobe} and
     * {@code /essentialdebug}: client commands, never sent to the server. Work without OneConfig.
     * {@code /clientmetics} is OneConfig's (see {@code ClientmeticsPage}), so its wardrobe
     * subcommands are only here when OneConfig isn't.
     */
    private static void registerCommands(CommandDispatcher<FabricClientCommandSource> dispatcher) {
        dispatcher.register(literal("lunarwardrobe").executes(ctx -> run(Clientmetics::openWardrobe)));
        dispatcher.register(literal("dawnwardrobe").executes(ctx -> run(Clientmetics::openDawnWardrobe)));
        dispatcher.register(literal("essentialwardrobe").executes(ctx -> run(Clientmetics::openEssentialWardrobe)));
        // Prints what Essential support actually has, so a log answers "why is this empty?".
        dispatcher.register(literal("essentialdebug").executes(ctx -> run(EssentialDiagnostics::report)));
        if (!OneConfigCompat.isActive()) {
            dispatcher.register(literal("clientmetics")
                    .then(literal("wardrobe").executes(ctx -> run(Clientmetics::openWardrobe))
                            .then(literal("dawn").executes(ctx -> run(Clientmetics::openDawnWardrobe)))
                            .then(literal("essential").executes(ctx -> run(Clientmetics::openEssentialWardrobe))))
                    .then(literal("essential").executes(ctx -> run(EssentialDiagnostics::report))));
        }
    }

    private static int run(Runnable action) {
        action.run();
        return Command.SINGLE_SUCCESS;
    }

    /** The wardrobe screen (drawn with PolyCompose). */
    public static Screen wardrobeScreen() {
        return com.ootruffle.clientmetics.compat.compose.ComposeWardrobe.create();
    }

    /**
     * Opens the wardrobe. If PolyCompose can't make or open it (say, a version this mod wasn't
     * built against), says so in the log and chat instead of taking the game down from the client
     * tick.
     */
    private static void openWardrobeScreen() {
        final Minecraft mc = Minecraft.getInstance();
        try {
            mc.gui.setScreen(wardrobeScreen());
        } catch (Throwable t) {
            Clientmetics.LOGGER.error("Couldn't open the wardrobe (PolyCompose {} is installed; Clientmetics needs 3.0 or newer)",
                    FabricLoader.getInstance().getModContainer("polycompose")
                            .map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("?"), t);
            if (!(mc.gui.screen() instanceof TitleScreen)) {
                mc.gui.setScreen(null);
            }
            if (mc.player != null) {
                mc.player.sendSystemMessage(Component.literal(
                        "§c[Clientmetics] Couldn't open the wardrobe: " + t + ". See the log for details."));
            }
        }
    }

    /** End of every client tick. */
    public static void onClientTick() {
        DevAutotest.onClientTick();
        final Clientmetics.WardrobeRequest request = Clientmetics.takeWardrobeRequest();
        if (request != null) {
            if (Consent.accepted()) {
                if (request == Clientmetics.WardrobeRequest.DAWN && WardrobeSource.DAWN.available()) {
                    WardrobeSource.select(WardrobeSource.DAWN);
                } else if (request == Clientmetics.WardrobeRequest.ESSENTIAL && WardrobeSource.ESSENTIAL.available()) {
                    WardrobeSource.select(WardrobeSource.ESSENTIAL);
                }
                openWardrobeScreen();
            } else {
                // The wardrobe talks to Lunar: ask the first-launch question (again) instead.
                Consent.askAgain();
            }
        }
        // Nothing is loaded or connects anywhere until the first-launch warning has been accepted.
        Consent.onClientTick();
        Updater.onClientTick();
        GpuTextures.onTick();
        MemoryJanitor.onClientTick();
        OneConfigCompat.onClientTick();
        CosmeticManager.onClientTick();
        DawnCosmeticManager.onClientTick();
        EssentialCosmeticManager.onClientTick();
        VeloCosmeticManager.onClientTick();
        Recolours.onClientTick();
        BellCollar.onClientTick();
    }

}
