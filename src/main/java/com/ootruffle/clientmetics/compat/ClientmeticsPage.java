package com.ootruffle.clientmetics.compat;

import com.ootruffle.clientmetics.Clientmetics;
import com.ootruffle.clientmetics.Config;
import com.ootruffle.clientmetics.asset.Assets;
import com.ootruffle.clientmetics.asset.Catalog;
import org.polyfrost.oneconfig.api.commands.v1.CommandManager;
import org.polyfrost.oneconfig.api.config.v1.annotations.Button;
import org.polyfrost.oneconfig.api.config.v1.annotations.Dropdown;
import org.polyfrost.oneconfig.api.config.v1.annotations.Slider;
import org.polyfrost.oneconfig.api.config.v1.annotations.Switch;
import org.polyfrost.oneconfig.api.config.v1.annotations.Text;
import org.polyfrost.oneconfig.utils.v1.dsl.ScreensKt;

/**
 * The OneConfig settings page. Only loaded through {@link OneConfigCompat} when OneConfig is
 * installed. Each field mirrors one in {@link Config}; {@link #sync()} copies changes across and
 * saves {@code config.json}, so the mod reads its settings from one place either way.
 */
public final class ClientmeticsPage extends org.polyfrost.oneconfig.api.config.v1.Config {

    private static final String[] SOURCES = {"auto", "install", "download"};
    /** {@link Config#preferredCapeClient} for each option of {@link #preferredCape}. */
    private static final String[] CAPE_CLIENTS = {"", "Badlion", "Lunar", "Dawn", "Essential", "Velo", "Gala", "LabyMod", "Aurora"};

    static final ClientmeticsPage INSTANCE = new ClientmeticsPage();

    @Switch(title = "Enabled", description = "Master switch for all cosmetic providers.", subcategory = "General")
    public boolean enabled = true;

    @Button(title = "Wardrobe", description = "Open the wardrobe for your Lunar, Dawn, Essential, LabyMod, Badlion, Aurora and Gala cosmetics.", text = "Open", subcategory = "General")
    public void openWardrobe() {
        Clientmetics.openWardrobe(); // Next tick, replacing this screen.
    }

    @Switch(title = "Show My Own Cosmetics", description = "Show your own equipped cosmetics in third person.", subcategory = "General")
    public boolean showOwn = true;

    @Switch(title = "Hide Other Players' Cosmetics", description = "Hide other players' cosmetics and capes from other clients (Lunar, Dawn, Essential, LabyMod, Badlion, Velo, Aurora, Gala). Yours, and everyone's Clientmetics cosmetics, still show.", subcategory = "General")
    public boolean hideOthers = false;

    @Switch(title = "Lunar Cosmetics", description = "Show the Lunar Client cosmetics other players have equipped. Off by itself in Lunar Client, which shows them already.", category = "Clients")
    public boolean lunar = true;

    @Switch(title = "Dawn Cosmetics", description = "Also show the Dawn Client cosmetics other players have equipped. Off by itself with Dawn Client, which shows them already.", category = "Clients")
    public boolean dawn = true;

    @Switch(title = "Essential Cosmetics", description = "Show Essential Mod cosmetics and the wardrobe tab. Unofficial: Essential doesn't document or permit this. Off by itself with Essential installed.",
            category = "Clients")
    public boolean essential = true;

    @Switch(title = "Velo Capes", description = "Show the capes Velo Client users wear. Reads Velo's public list of online players (no sign-in). Off by itself with Velo Client installed.",
            category = "Clients")
    public boolean velo = true;

    @Switch(title = "Badlion Cosmetics", description = "Show Badlion Client cosmetics other players have equipped, and the wardrobe's Badlion outfit tab. Unofficial: talks to Badlion's gateway with a Badlion JWT obtained from your Lunar session.",
            category = "Clients")
    public boolean badlion = true;

    @Switch(title = "Badlion Cape", description = "Show your own Badlion cape in game. The cape card in the Badlion wardrobe toggles the same setting; your other Badlion cosmetics stay read-only.",
            subcategory = "Badlion")
    public boolean badlionCape = true;

    @Switch(title = "LabyMod Cosmetics", description = "Look up nearby players by Minecraft UUID on LabyMod's CDN to show their equipped capes and cosmetics. Opening the wardrobe signs in to Laby with your Minecraft session to manage your items.",
            category = "Clients")
    public boolean labymod = false;

    @Switch(title = "Aurora Capes", description = "Show Aurora capes and enable the Aurora wardrobe tab. Opening that tab signs in with your Minecraft session to manage your cape.",
            category = "Clients", subcategory = "Other Clients")
    public boolean aurora = false;

    @Switch(title = "Gala Capes", description = "Show Gala Client capes and enable the Gala wardrobe tab. Signs in to Gala with your Minecraft session and sends nearby players' UUIDs to Gala's server. Off by itself in Gala Client.",
            category = "Clients", subcategory = "Other Clients")
    public boolean gala = false;

    @Switch(title = "Cosmetic Colours", description = "Show the colours other Clientmetics users picked for their cosmetics, and share yours (pick them in the wardrobe). Uses the Clientmetics colour server.",
            subcategory = "General")
    public boolean recolours = true;

    @Slider(title = "Max Players", description = "How many of the nearest players get cosmetics.", min = 10, max = 500, step = 10, subcategory = "General")
    public int maxPlayers = 200;

    @Slider(title = "Bell Collar Volume", description = "How loud bell collars jingle for you (yours and other players'). 0 mutes them. Only affects what you hear.",
            min = 0, max = 100, step = 5, subcategory = "General")
    public int bellVolume = 100;

    @Switch(title = "Cloaks", subcategory = "Cosmetic Types")
    public boolean showCloaks = true;

    @Switch(title = "Cloaks Over PolyPlus Capes", description = "With PolyPlus, show Clientmetics cloaks even on players with a PolyPlus cape. Off: PolyPlus's cape order decides. Does nothing while Clientmetics is turned off in that order.",
            subcategory = "Cosmetic Types")
    public boolean overPolyPlusCapes = false;

    @Dropdown(title = "Your Cape", description = "Which client's cape shows on you when several have one. Usual Order is Clientmetics, then the rest as listed. If the one you pick has no cape for you, the usual order is used.",
            options = {"Usual Order", "Badlion", "Lunar", "Dawn", "Essential", "Velo", "Gala", "LabyMod", "Aurora"}, subcategory = "Cosmetic Types")
    public int preferredCape = 0;

    @Switch(title = "Hats, Masks and Glasses", subcategory = "Cosmetic Types")
    public boolean showHats = true;

    @Switch(title = "Bodywear and Backpacks", subcategory = "Cosmetic Types")
    public boolean showBodywear = true;

    @Switch(title = "Pets, Wings, Suits and Shoes", description = "Also controls LabyMod auras and underglows.", subcategory = "Cosmetic Types")
    public boolean showGeckolib = true;

    @Switch(title = "Animations", subcategory = "Cosmetic Types")
    public boolean animate = true;

    @Dropdown(title = "Catalogue Source", description = "Where the list of cosmetics comes from. Auto uses a Lunar install if there is one, otherwise downloads it.",
            options = {"Auto", "Lunar install only", "Download only"}, category = "Lunar")
    public int catalogueSource = 0;

    @Text(title = "Lunar Folder", description = "Your Lunar data folder. Leave empty for the default (.lunarclient in your home folder).",
            placeholder = "~/.lunarclient", category = "Lunar")
    public String lunarDirectory = "";

    @Switch(title = "Download Missing Cosmetics", description = "Fetch cosmetic models and textures from Lunar's CDN when they aren't cached.", category = "Lunar")
    public boolean downloadMissingAssets = true;

    @Switch(title = "Check for Updates", description = "Look for a newer Clientmetics on GitHub when the game starts, and offer to install it. Always off while ModUpdateChecker is installed.", subcategory = "Advanced")
    public boolean checkForUpdates = true;

    @Switch(title = "Debug Logging", description = "Log every outfit and asset load.", subcategory = "Advanced")
    public boolean debug = false;

    private ClientmeticsPage() {
        super("clientmetics.json", "/assets/clientmetics/oneconfig_icon.svg", "Clientmetics", Category.VISUALS);
    }

    /** Opens this page (from the wardrobe's sidebar). */
    static void openSettings() {
        ScreensKt.openUI(INSTANCE);
    }

    /** Opens OneConfig's mod list (from the wardrobe's sidebar and back button). */
    static void openMods() {
        org.polyfrost.oneconfig.api.ui.v1.OneConfigUI.INSTANCE.open();
    }

    static void init() {
        // Start from config.json, so settings made before OneConfig was installed carry over.
        INSTANCE.copyFrom(Config.get());
        INSTANCE.preload();
        // OneConfig takes these before EntityPlayerSPMixin sees them, so every subcommand it handles
        // without OneConfig has to be here too. /cm is short for /clientmetics.
        CommandManager.INSTANCE.register(withSubcommands(ScreensKt.addDefaultCommand(INSTANCE, "clientmetics")));
        CommandManager.INSTANCE.register(withSubcommands(ScreensKt.addDefaultCommand(INSTANCE, "cm")));
        sync();
    }

    /**
     * Adds {@code wardrobe [dawn|essential|labymod]}, {@code cosmetics [player]}, {@code hideothers [on|off]}
     * and {@code essential}
     * to a root command. Generic because the command source type is OneConfig's.
     */
    private static <S> com.mojang.brigadier.builder.LiteralArgumentBuilder<S> withSubcommands(
            com.mojang.brigadier.builder.LiteralArgumentBuilder<S> root) {
        return root
                .then(com.mojang.brigadier.builder.LiteralArgumentBuilder.<S>literal("wardrobe")
                        .executes(context -> {
                            Clientmetics.openWardrobe();
                            return 1;
                        })
                        .then(com.mojang.brigadier.builder.LiteralArgumentBuilder.<S>literal("dawn").executes(context -> {
                            Clientmetics.openDawnWardrobe();
                            return 1;
                        }))
                        .then(com.mojang.brigadier.builder.LiteralArgumentBuilder.<S>literal("essential").executes(context -> {
                            Clientmetics.openEssentialWardrobe();
                            return 1;
                        }))
                        .then(com.mojang.brigadier.builder.LiteralArgumentBuilder.<S>literal("labymod").executes(context -> {
                            Clientmetics.openLabyModWardrobe();
                            return 1;
                        })))
                .then(com.mojang.brigadier.builder.LiteralArgumentBuilder.<S>literal("cosmetics")
                        .executes(context -> {
                            com.ootruffle.clientmetics.cosmetic.CosmeticList.run("");
                            return 1;
                        })
                        .then(com.mojang.brigadier.builder.RequiredArgumentBuilder.<S, String>argument("player",
                                        com.mojang.brigadier.arguments.StringArgumentType.word())
                                .executes(context -> {
                                    com.ootruffle.clientmetics.cosmetic.CosmeticList.run(
                                            com.mojang.brigadier.arguments.StringArgumentType.getString(context, "player"));
                                    return 1;
                                })))
                .then(com.mojang.brigadier.builder.LiteralArgumentBuilder.<S>literal("hideothers")
                        .executes(context -> {
                            Clientmetics.hideOthersCommand("");
                            return 1;
                        })
                        .then(com.mojang.brigadier.builder.LiteralArgumentBuilder.<S>literal("on").executes(context -> {
                            Clientmetics.hideOthersCommand("on");
                            return 1;
                        }))
                        .then(com.mojang.brigadier.builder.LiteralArgumentBuilder.<S>literal("off").executes(context -> {
                            Clientmetics.hideOthersCommand("off");
                            return 1;
                        })))
                .then(com.mojang.brigadier.builder.LiteralArgumentBuilder.<S>literal("essential")
                        .executes(context -> {
                            com.ootruffle.clientmetics.cosmetic.EssentialDiagnostics.report();
                            return 1;
                        }));
    }

    /** Sets the page's Hide Other Players' Cosmetics switch (after /clientmetics hideothers), so a later sync keeps it. */
    static void setHideOthers(boolean hide) {
        INSTANCE.hideOthers = hide;
    }

    /** Shows a cape picked on PolyPlus's Capes page in the Your Cape setting, so a later sync keeps it. */
    static void setPreferredCapeClient(String client) {
        INSTANCE.preferredCape = Math.max(0, java.util.Arrays.asList(CAPE_CLIENTS).indexOf(client));
    }

    /** Copies the page's values into {@link Config}, saving and reloading what changed. */
    static void sync() {
        final Config c = Config.get();
        final String source = SOURCES[Math.max(0, Math.min(SOURCES.length - 1, INSTANCE.catalogueSource))];
        final String dir = INSTANCE.lunarDirectory == null ? "" : INSTANCE.lunarDirectory.trim();
        final String capeClient = CAPE_CLIENTS[Math.max(0, Math.min(CAPE_CLIENTS.length - 1, INSTANCE.preferredCape))];
        final boolean catalogueChanged = !source.equals(c.catalogueSource) || !dir.equals(c.lunarDirectory);
        final boolean lunarTurnedOn = INSTANCE.lunar && !c.lunar;
        final boolean dawnTurnedOn = INSTANCE.dawn && !c.dawn;
        final boolean essentialTurnedOn = INSTANCE.essential && !c.essential;
        final boolean changed = catalogueChanged
                || c.enabled != INSTANCE.enabled
                || c.lunar != INSTANCE.lunar
                || c.showOwn != INSTANCE.showOwn
                || c.hideOthers != INSTANCE.hideOthers
                || c.dawn != INSTANCE.dawn
                || c.essential != INSTANCE.essential
                || c.velo != INSTANCE.velo
                || c.badlion != INSTANCE.badlion
                || c.badlionCape != INSTANCE.badlionCape
                || c.labymod != INSTANCE.labymod
                || c.aurora != INSTANCE.aurora
                || c.gala != INSTANCE.gala
                || c.recolours != INSTANCE.recolours
                || c.maxPlayers != INSTANCE.maxPlayers
                || c.bellVolume != INSTANCE.bellVolume
                || c.showCloaks != INSTANCE.showCloaks
                || c.overPolyPlusCapes != INSTANCE.overPolyPlusCapes
                || !capeClient.equals(c.preferredCapeClient)
                || c.showHats != INSTANCE.showHats
                || c.showBodywear != INSTANCE.showBodywear
                || c.showGeckolib != INSTANCE.showGeckolib
                || c.animate != INSTANCE.animate
                || c.downloadMissingAssets != INSTANCE.downloadMissingAssets
                || c.checkForUpdates != INSTANCE.checkForUpdates
                || c.debug != INSTANCE.debug;
        if (!changed) {
            return;
        }
        c.enabled = INSTANCE.enabled;
        c.lunar = INSTANCE.lunar;
        c.showOwn = INSTANCE.showOwn;
        c.hideOthers = INSTANCE.hideOthers;
        c.dawn = INSTANCE.dawn;
        c.essential = INSTANCE.essential;
        c.velo = INSTANCE.velo;
        c.badlion = INSTANCE.badlion;
        c.badlionCape = INSTANCE.badlionCape;
        c.labymod = INSTANCE.labymod;
        c.aurora = INSTANCE.aurora;
        c.gala = INSTANCE.gala;
        c.recolours = INSTANCE.recolours;
        c.maxPlayers = INSTANCE.maxPlayers;
        c.bellVolume = INSTANCE.bellVolume;
        c.showCloaks = INSTANCE.showCloaks;
        c.overPolyPlusCapes = INSTANCE.overPolyPlusCapes;
        c.preferredCapeClient = capeClient;
        c.showHats = INSTANCE.showHats;
        c.showBodywear = INSTANCE.showBodywear;
        c.showGeckolib = INSTANCE.showGeckolib;
        c.animate = INSTANCE.animate;
        c.catalogueSource = source;
        c.lunarDirectory = dir;
        c.downloadMissingAssets = INSTANCE.downloadMissingAssets;
        c.debug = INSTANCE.debug;
        c.checkForUpdates = INSTANCE.checkForUpdates;
        Config.save();
        if (!c.lunarOn()) {
            if (Catalog.get() != null) {
                Assets.EXECUTOR.execute(Catalog::unload);
            }
        } else if (catalogueChanged && Catalog.get() != null) {
            Clientmetics.LOGGER.info("Catalogue setting changed; reloading the Lunar catalogue");
            Assets.EXECUTOR.execute(Catalog::load);
        } else if (lunarTurnedOn && c.termsNoticeSeen && Catalog.get() == null) {
            Assets.EXECUTOR.execute(Catalog::load);
        }
        if (dawnTurnedOn && c.dawnOn() && c.termsNoticeSeen && com.ootruffle.clientmetics.asset.DawnCatalog.get() == null) {
            Assets.EXECUTOR.execute(com.ootruffle.clientmetics.asset.DawnCatalog::load);
        }
        if (essentialTurnedOn && c.essentialOn() && c.termsNoticeSeen && com.ootruffle.clientmetics.asset.EssentialCatalog.get() == null) {
            Assets.EXECUTOR.execute(com.ootruffle.clientmetics.asset.EssentialCatalog::load);
        }
    }

    private void copyFrom(Config c) {
        enabled = c.enabled;
        lunar = c.lunar;
        showOwn = c.showOwn;
        hideOthers = c.hideOthers;
        dawn = c.dawn;
        essential = c.essential;
        velo = c.velo;
        badlion = c.badlion;
        badlionCape = c.badlionCape;
        labymod = c.labymod;
        aurora = c.aurora;
        gala = c.gala;
        recolours = c.recolours;
        maxPlayers = c.maxPlayers;
        bellVolume = c.bellVolume;
        showCloaks = c.showCloaks;
        overPolyPlusCapes = c.overPolyPlusCapes;
        preferredCape = Math.max(0, java.util.Arrays.asList(CAPE_CLIENTS).indexOf(c.preferredCapeClient));
        showHats = c.showHats;
        showBodywear = c.showBodywear;
        showGeckolib = c.showGeckolib;
        animate = c.animate;
        catalogueSource = 0;
        for (int i = 0; i < SOURCES.length; i++) {
            if (SOURCES[i].equalsIgnoreCase(c.catalogueSource)) {
                catalogueSource = i;
            }
        }
        lunarDirectory = c.lunarDirectory == null ? "" : c.lunarDirectory;
        downloadMissingAssets = c.downloadMissingAssets;
        debug = c.debug;
        checkForUpdates = c.checkForUpdates;
    }

}
