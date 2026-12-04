package com.ootruffle.clientmetics;

import com.ootruffle.clientmetics.cosmetic.LunarAccount;
import java.util.Arrays;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;

/**
 * Dev-only check of Lunar's Mini Me cosmetics ({@code CLIENTMETICS_AUTOTEST=minime}): wears the Mini
 * Me Balloon and Mini Me Hat from demo data and screenshots them, which should show the wearer's own
 * head, not the placeholder in their texture. Set {@code CLIENTMETICS_TEST_SKIN} to a skin that
 * doesn't look like Steve to tell them apart.
 */
final class MiniMeAutotest {

    private static final int BALLOON = 9949;
    private static final int HAT = 9950;

    private static int step;
    private static int ticks;

    private MiniMeAutotest() {}

    static void tick() {
        final Minecraft mc = Minecraft.getMinecraft();
        ticks++;
        Config.get().termsNoticeSeen = true; // In memory only.
        mc.gameSettings.pauseOnLostFocus = false;
        if (step == 0) {
            if (com.ootruffle.clientmetics.asset.Catalog.get() != null && mc.currentScreen instanceof GuiMainMenu && mc.theWorld == null) {
                mc.launchIntegratedServer("clientmetics-minime", "clientmetics-minime",
                        new WorldSettings(1234L, WorldSettings.GameType.CREATIVE, false, false, WorldType.FLAT));
                next();
            }
            return;
        }
        if (mc.thePlayer == null) {
            return;
        }
        switch (step) {
            case 1:
                if (ticks == 20) {
                    CollarAutotest.useTestSkin(mc);
                    LunarAccount.loadDemo(Arrays.asList(BALLOON, HAT));
                }
                if (ticks == 25) {
                    LunarAccount.toggle(BALLOON);
                }
                if (ticks == 35) {
                    LunarAccount.toggle(HAT);
                }
                if (ticks == 60) {
                    mc.gameSettings.hideGUI = true;
                    mc.gameSettings.thirdPersonView = 2;
                    mc.gameSettings.fovSetting = 50;
                    mc.thePlayer.rotationPitch = 0;
                }
                if (ticks == 240) { // Let the models, textures and skin load.
                    Clientmetics.LOGGER.info("[autotest] equipped: {}", LunarAccount.state().equipped.size());
                    DevAutotest.screenshot(mc, "clientmetics-minime-front.png");
                    mc.thePlayer.rotationYaw += 140;
                }
                if (ticks == 270) {
                    DevAutotest.screenshot(mc, "clientmetics-minime-side.png");
                    mc.gameSettings.hideGUI = false;
                    mc.gameSettings.thirdPersonView = 0;
                    mc.displayGuiScreen(ClientmeticsMod.wardrobeScreen());
                    next();
                }
                break;
            case 2:
                if (ticks > 160) {
                    DevAutotest.screenshot(mc, "clientmetics-minime-wardrobe.png");
                    Clientmetics.LOGGER.info("[autotest] done, quitting");
                    mc.shutdown();
                    next();
                }
                break;
            default:
                break;
        }
    }

    private static void next() {
        step++;
        ticks = 0;
    }

}
