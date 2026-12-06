package com.ootruffle.clientmetics;

import com.ootruffle.clientmetics.cosmetic.Recolours;
import com.ootruffle.clientmetics.net.RecolourApi;
import com.ootruffle.clientmetics.render.WardrobeSource;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;

/**
 * Dev-only check of the other cosmetics uploaded to the Clientmetics server
 * ({@code CLIENTMETICS_AUTOTEST=items}), against a local server ({@code -Dclientmetics.server=...}).
 * {@code CLIENTMETICS_TEST_ITEMS} is a JSON file holding what a sync's {@code availableItems} would
 * (standing in for a sync, which needs a real Mojang login). Puts each on through the wardrobe's
 * Clientmetics tab, checks one per slot, screenshots the tab and the player from the front and
 * behind, standing and sneaking, then puts the config back.
 */
final class ServerItemAutotest {

    private static int step;
    private static int ticks;
    private static List<String> savedItems;
    private static List<Config.ServerItem> savedAvailable;

    private ServerItemAutotest() {}

    static void tick() {
        final Minecraft mc = Minecraft.getMinecraft();
        final Config config = Config.get();
        ticks++;
        config.termsNoticeSeen = true; // In memory only.
        mc.gameSettings.pauseOnLostFocus = false;
        switch (step) {
            case 0 -> {
                if (mc.currentScreen instanceof GuiMainMenu && mc.theWorld == null) {
                    mc.launchIntegratedServer("clientmetics-items", "clientmetics-items",
                            new WorldSettings(1234L, WorldSettings.GameType.CREATIVE, false, false, WorldType.FLAT));
                    step++;
                }
            }
            case 1 -> {
                if (mc.thePlayer != null && ticks > 80) {
                    savedItems = config.serverItems;
                    savedAvailable = config.serverItemsAvailable;
                    final List<Config.ServerItem> available = new ArrayList<>();
                    for (RecolourApi.Item item : load()) {
                        available.add(Config.ServerItem.of(item));
                    }
                    config.serverItemsAvailable = available;
                    config.serverItems = new ArrayList<>();
                    Clientmetics.LOGGER.info("[autotest] {} item(s) available, tab shown: {}", available.size(),
                            WardrobeSource.all().contains(WardrobeSource.CLIENTMETICS));
                    for (WardrobeSource.Item item : WardrobeSource.CLIENTMETICS.owned()) {
                        if (item.key.startsWith(com.ootruffle.clientmetics.asset.ServerItems.KEY_PREFIX)) {
                            WardrobeSource.CLIENTMETICS.toggle(item);
                        }
                    }
                    final List<String> worn = new ArrayList<>();
                    for (RecolourApi.Item item : Recolours.ownItems()) {
                        worn.add(item.id() + "@" + item.slot());
                    }
                    Clientmetics.LOGGER.info("[autotest] wearing {}", worn);
                    WardrobeSource.select(WardrobeSource.CLIENTMETICS);
                    mc.displayGuiScreen(Clientmetics.wardrobeScreen());
                    step++;
                    ticks = 0;
                }
            }
            case 2 -> {
                if (ticks == 200) {
                    DevAutotest.screenshot(mc, "clientmetics-items-wardrobe.png");
                    mc.displayGuiScreen(null);
                    mc.gameSettings.hideGUI = true;
                    mc.gameSettings.thirdPersonView = 2; // In front.
                    step++;
                    ticks = 0;
                }
            }
            case 3 -> {
                if (ticks == 60) {
                    DevAutotest.screenshot(mc, "clientmetics-items-front.png");
                    mc.gameSettings.thirdPersonView = 1; // Behind.
                } else if (ticks == 100) {
                    DevAutotest.screenshot(mc, "clientmetics-items-back.png");
                    mc.thePlayer.movementInput.sneak = true;
                    mc.thePlayer.setSneaking(true);
                } else if (ticks == 120) {
                    mc.thePlayer.setSneaking(true);
                    DevAutotest.screenshot(mc, "clientmetics-items-back-sneak.png");
                    mc.thePlayer.setSneaking(false);
                    config.serverItems = savedItems;
                    config.serverItemsAvailable = savedAvailable;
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

    static List<RecolourApi.Item> load() {
        final String file = System.getenv("CLIENTMETICS_TEST_ITEMS");
        try {
            return RecolourApi.parseItemList(new String(Files.readAllBytes(Paths.get(file)), StandardCharsets.UTF_8));
        } catch (Exception e) {
            Clientmetics.LOGGER.warn("[autotest] couldn't read CLIENTMETICS_TEST_ITEMS {}: {}", file, e.toString());
            return new ArrayList<>();
        }
    }

}
