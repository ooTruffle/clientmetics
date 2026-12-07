package com.ootruffle.clientmetics;

import com.ootruffle.clientmetics.cosmetic.Recolours;
import com.ootruffle.clientmetics.net.RecolourApi;
import com.ootruffle.clientmetics.render.WardrobeSource;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;

/**
 * Dev-only check of Clientmetics server capes ({@code CLIENTMETICS_AUTOTEST=capes}), against a local
 * server ({@code -Dclientmetics.server=...}) that has the capes named in
 * {@code CLIENTMETICS_TEST_CAPES} (comma-separated ids, default {@code blue_flash,kiwi}; {@code id>main}
 * makes one a variant of another; {@code id>main>#rrggbb} or {@code id>>#rrggbb} also gives its icon a colour). Stands in for a sync by filling in the capes you may pick, equips
 * the first through the wardrobe's Clientmetics tab, opens its settings (the variant picker, if it
 * has variants), screenshots the tab, switches to its last variant and screenshots the cape in the
 * world, then puts the config back. A cape whose id ends in {@code *} is recolourable, and
 * {@code id*mask} also has a mask (the sha256 the local server gives): the worn one, if so, has
 * its first section coloured blue and its second green for the world screenshot.
 */
final class ServerCapeAutotest {

    private static int step;
    private static int ticks;
    private static String savedCape;
    private static List<Config.ServerCape> savedCapes;
    private static WardrobeSource.Item first;
    private static Integer[] savedColours;

    private ServerCapeAutotest() {}

    static void tick() {
        final Minecraft mc = Minecraft.getMinecraft();
        final Config config = Config.get();
        ticks++;
        config.termsNoticeSeen = true; // In memory only.
        mc.gameSettings.pauseOnLostFocus = false;
        switch (step) {
            case 0 -> {
                if (mc.currentScreen instanceof GuiMainMenu && mc.theWorld == null) {
                    mc.launchIntegratedServer("clientmetics-capes", "clientmetics-capes",
                            new WorldSettings(1234L, WorldSettings.GameType.CREATIVE, false, false, WorldType.FLAT));
                    step++;
                }
            }
            case 1 -> {
                if (mc.thePlayer != null && ticks > 80) {
                    savedCape = config.serverCape;
                    savedCapes = config.serverCapes;
                    config.serverCapes = fetchCapes();
                    config.serverCape = "";
                    Clientmetics.LOGGER.info("[autotest] {} server cape(s) available, tab shown: {}",
                            config.serverCapes.size(), WardrobeSource.all().contains(WardrobeSource.CLIENTMETICS));
                    // Another account's saved capes aren't offered.
                    final String account = config.serverPicksAccount;
                    config.serverPicksAccount = "00000000-0000-4000-8000-000000000000";
                    WardrobeSource.CLIENTMETICS.refresh();
                    Clientmetics.LOGGER.info("[autotest] another account's capes: cards {}, available {}",
                            WardrobeSource.CLIENTMETICS.owned().stream().filter(i -> "cape".equals(i.category)).count(),
                            Recolours.availableCapes().size());
                    config.serverPicksAccount = account;
                    WardrobeSource.CLIENTMETICS.refresh();
                    first = WardrobeSource.CLIENTMETICS.owned().stream()
                            .filter(i -> "cape".equals(i.category)).findFirst().orElse(null);
                    Clientmetics.LOGGER.info("[autotest] cape cards: {}", WardrobeSource.CLIENTMETICS.owned().stream()
                            .filter(i -> "cape".equals(i.category)).map(i -> i.name).toList());
                    if (first != null) {
                        WardrobeSource.CLIENTMETICS.toggle(first);
                        Clientmetics.LOGGER.info("[autotest] equipped {} -> serverCape={}, own cape {}",
                                first.name, config.serverCape, Recolours.ownCape());
                    }
                    WardrobeSource.select(WardrobeSource.CLIENTMETICS);
                    mc.displayGuiScreen(Clientmetics.wardrobeScreen());
                    step++;
                    ticks = 0;
                }
            }
            case 2 -> {
                if (ticks == 60 && first != null && mc.currentScreen instanceof com.ootruffle.clientmetics.render.WardrobeDev dev) {
                    dev.devSelect(first.key);
                }
                if (ticks == 160) {
                    DevAutotest.screenshot(mc, "clientmetics-capes-wardrobe.png");
                    final List<RecolourApi.Cape> variants = first == null ? List.of() : WardrobeSource.capeVariants(first);
                    if (variants.size() > 1) {
                        WardrobeSource.pickCapeVariant(variants.get(variants.size() - 1));
                        Clientmetics.LOGGER.info("[autotest] variants {}, now wearing {}", variants.stream().map(RecolourApi.Cape::id).toList(),
                                Recolours.ownCape().id());
                        // A variant picked on another card changes that card only.
                        for (WardrobeSource.Item other : WardrobeSource.CLIENTMETICS.owned()) {
                            final List<RecolourApi.Cape> otherVariants = WardrobeSource.capeVariants(other);
                            if ("cape".equals(other.category) && !otherVariants.isEmpty() && !otherVariants.equals(variants)) {
                                WardrobeSource.pickCapeVariant(otherVariants.get(otherVariants.size() - 1));
                                Clientmetics.LOGGER.info("[autotest] picked {} on the {} card: still wearing {}",
                                        otherVariants.get(otherVariants.size() - 1).id(), other.name, Recolours.ownCape().id());
                            }
                        }
                        Clientmetics.LOGGER.info("[autotest] cards now show {}", WardrobeSource.CLIENTMETICS.owned().stream()
                                .filter(i -> "cape".equals(i.category)).map(i -> i.name + "=" + i.key.split("@")[0] + (i.equipped ? " (worn)" : "")).toList());
                    }
                    final RecolourApi.Cape worn = Recolours.ownCape();
                    if (worn != null && worn.recolourable()) {
                        savedColours = new Integer[]{Recolours.own(worn.colourKey(0)), Recolours.own(worn.colourKey(1))};
                        Recolours.setOwn(worn.colourKey(0), 0x2060FF);
                        Recolours.setOwn(worn.colourKey(1), 0x20C040);
                        Clientmetics.LOGGER.info("[autotest] {} is recolourable ({} section(s)): texture {}", worn.id(),
                                com.ootruffle.clientmetics.asset.ServerCapes.sections(worn),
                                com.ootruffle.clientmetics.asset.ServerCapes.path(worn, mc.thePlayer.getUniqueID()));
                    }
                    mc.displayGuiScreen(null);
                    mc.gameSettings.hideGUI = true;
                    mc.gameSettings.thirdPersonView = 1; // From behind.
                    step++;
                    ticks = 0;
                }
            }
            case 3 -> {
                final List<RecolourApi.Cape> variants = first == null ? List.of() : WardrobeSource.capeVariants(first);
                if (ticks == 60) {
                    DevAutotest.screenshot(mc, "clientmetics-capes-world.png");
                    if (variants.size() > 1) {
                        // The same colours on the cape's first variant (they share them).
                        WardrobeSource.pickCapeVariant(variants.get(0));
                        Clientmetics.LOGGER.info("[autotest] now wearing {} for the second screenshot", Recolours.ownCape().id());
                    }
                }
                if (ticks == 120 && variants.size() > 1) {
                    DevAutotest.screenshot(mc, "clientmetics-capes-world-2.png");
                }
                if (ticks == 120) {
                    final RecolourApi.Cape worn = Recolours.ownCape();
                    if (worn != null && worn.recolourable()) {
                        Recolours.setOwn(worn.colourKey(0), savedColours[0]);
                        Recolours.setOwn(worn.colourKey(1), savedColours[1]);
                    }
                    config.serverCape = savedCape;
                    config.serverCapes = savedCapes;
                    Config.save();
                    mc.gameSettings.hideGUI = false;
                    mc.gameSettings.thirdPersonView = 0;
                    step++;
                    ticks = 0;
                }
            }
            case 4 -> {
                if (ticks == 20) {
                    Clientmetics.LOGGER.info("[autotest] done, quitting");
                    mc.shutdown();
                }
            }
            default -> {}
        }
    }

    /** The test capes as a sync would list them, hashed from what the local server serves. */
    private static List<Config.ServerCape> fetchCapes() {
        final List<Config.ServerCape> out = new ArrayList<>();
        final String ids = System.getenv().getOrDefault("CLIENTMETICS_TEST_CAPES", "blue_flash,kiwi");
        for (String entry : ids.split(",")) {
            final String[] parts = entry.trim().split(">");
            final int star = parts[0].indexOf('*');
            final boolean recolourable = star >= 0;
            final String id = recolourable ? parts[0].substring(0, star) : parts[0];
            final String mask = recolourable && star + 1 < parts[0].length() ? parts[0].substring(star + 1) : null;
            try {
                final byte[] png = RecolourApi.capePng(id.trim());
                final StringBuilder hex = new StringBuilder();
                for (byte b : MessageDigest.getInstance("SHA-256").digest(png)) {
                    hex.append(String.format("%02x", b));
                }
                final Config.ServerCape cape = new Config.ServerCape();
                cape.id = id.trim();
                cape.name = "Test " + id.trim();
                cape.hash = hex.toString();
                cape.fps = 4;
                cape.variantOf = parts.length > 1 && !parts[1].isEmpty() ? parts[1] : null;
                cape.recolourable = recolourable;
                cape.mask = mask;
                cape.swatch = parts.length > 2 ? parts[2] : null;
                out.add(cape);
            } catch (Exception e) {
                Clientmetics.LOGGER.warn("[autotest] couldn't fetch cape {}: {}", id, e.toString());
            }
        }
        return out;
    }

}
