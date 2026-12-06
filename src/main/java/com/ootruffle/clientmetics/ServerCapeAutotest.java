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
 * {@code CLIENTMETICS_TEST_CAPES} (comma-separated ids, default {@code blue_flash,kiwi}). Stands in
 * for a sync by filling in the capes you may pick, equips the first through the wardrobe's
 * Clientmetics tab, screenshots the tab and the cape in the world, then puts the config back.
 */
final class ServerCapeAutotest {

    private static int step;
    private static int ticks;
    private static String savedCape;
    private static List<Config.ServerCape> savedCapes;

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
                    final WardrobeSource.Item first = WardrobeSource.CLIENTMETICS.owned().stream()
                            .filter(i -> "cape".equals(i.category)).findFirst().orElse(null);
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
                if (ticks == 160) {
                    DevAutotest.screenshot(mc, "clientmetics-capes-wardrobe.png");
                    mc.displayGuiScreen(null);
                    mc.gameSettings.hideGUI = true;
                    mc.gameSettings.thirdPersonView = 1; // From behind.
                    step++;
                    ticks = 0;
                }
            }
            case 3 -> {
                if (ticks == 60) {
                    DevAutotest.screenshot(mc, "clientmetics-capes-world.png");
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
        for (String id : ids.split(",")) {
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
                out.add(cape);
            } catch (Exception e) {
                Clientmetics.LOGGER.warn("[autotest] couldn't fetch cape {}: {}", id, e.toString());
            }
        }
        return out;
    }

}
