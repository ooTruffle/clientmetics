package com.ootruffle.clientmetics;

import com.google.gson.JsonArray;
import com.ootruffle.clientmetics.asset.EssentialCatalog;
import com.ootruffle.clientmetics.cosmetic.EssentialCosmeticManager;
import com.ootruffle.clientmetics.cosmetic.EssentialSnapshot;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;

/**
 * Dev-only check of Essential clothing while sneaking ({@code CLIENTMETICS_AUTOTEST=sneak}): wears
 * a few outfits and screenshots each standing and sneaking, from the side and the front
 * ({@code clientmetics-sneak-*}), then quits. Nothing is sent to Essential.
 */
final class SneakAutotest {

    private static final String[][][] OUTFITS = {
            {{"TOP", "HOODIE"}, {"PANTS", "SKIRT"}, {"SHOES", "BASKETBALL_SNEAKERS"}, {"EARS", "CAT_EARS"}},
            {{"FULL_BODY", "AUTUMN_DRESS"}},
            {{"TOP", "BONE_HOODIE"}},
    };
    /** Per outfit: standing side, sneaking side, standing front, sneaking front. */
    private static final String[] SHOTS = {"stand-side", "sneak-side", "stand-front", "sneak-front"};

    private static int step;
    private static int ticks;
    private static float fov = -1;

    private SneakAutotest() {}

    static void tick() {
        final Minecraft mc = Minecraft.getMinecraft();
        final Config config = Config.get();
        ticks++;
        config.termsNoticeSeen = true;
        config.essential = true;
        mc.gameSettings.pauseOnLostFocus = false;
        if (step == 0) {
            if (ticks == 1) {
                com.ootruffle.clientmetics.asset.Assets.EXECUTOR.execute(EssentialCatalog::load);
            }
            if (EssentialCatalog.get() != null && mc.currentScreen instanceof GuiMainMenu && mc.theWorld == null) {
                mc.launchIntegratedServer("clientmetics-sneak", "clientmetics-sneak",
                        new WorldSettings(1234L, WorldSettings.GameType.CREATIVE, false, false, WorldType.FLAT));
                next();
            }
            return;
        }
        if (mc.thePlayer == null) {
            return;
        }
        if (mc.getIntegratedServer() != null && mc.getIntegratedServer().worldServers != null) {
            for (net.minecraft.world.WorldServer world : mc.getIntegratedServer().worldServers) {
                if (world != null) {
                    world.setWorldTime(6000);
                }
            }
        }
        final int outfit = (step - 1) / SHOTS.length;
        final int shot = (step - 1) % SHOTS.length;
        final int sneakKey = mc.gameSettings.keyBindSneak.getKeyCode();
        if (outfit >= OUTFITS.length) {
            KeyBinding.setKeyBindState(sneakKey, false);
            if (fov >= 0) {
                mc.gameSettings.fovSetting = fov;
            }
            Clientmetics.LOGGER.info("[autotest] done, quitting");
            mc.shutdown();
            step = -1;
            return;
        }
        if (step < 0) {
            return;
        }
        final boolean sneak = SHOTS[shot].startsWith("sneak");
        final boolean side = SHOTS[shot].endsWith("side");
        KeyBinding.setKeyBindState(sneakKey, sneak);
        mc.gameSettings.hideGUI = true;
        mc.gameSettings.thirdPersonView = 2;
        if (fov < 0) {
            fov = mc.gameSettings.fovSetting;
        }
        mc.gameSettings.fovSetting = 40;
        mc.thePlayer.rotationPitch = mc.thePlayer.prevRotationPitch = -20;
        mc.thePlayer.rotationYawHead = mc.thePlayer.prevRotationYawHead = mc.thePlayer.rotationYaw;
        // Turn the body (and head) side-on to the camera for side shots.
        final float yaw = mc.thePlayer.rotationYaw + (side ? 90 : 0);
        mc.thePlayer.renderYawOffset = mc.thePlayer.prevRenderYawOffset = yaw;
        mc.thePlayer.rotationYawHead = mc.thePlayer.prevRotationYawHead = yaw;
        final int wait = step == 1 ? 400 : shot == 0 ? 120 : 30;
        if (ticks == 1 && shot == 0) {
            final Map<String, String> slots = new LinkedHashMap<>();
            for (String[] s : OUTFITS[outfit]) {
                slots.put(s[0], s[1]);
            }
            EssentialCosmeticManager.showOutfit(new EssentialSnapshot(mc.thePlayer.getUniqueID(), slots,
                    Collections.<String, JsonArray>emptyMap()));
            Clientmetics.LOGGER.info("[autotest] sneak outfit {}: {}", outfit + 1, slots);
        }
        if (ticks > wait) {
            Clientmetics.LOGGER.info("[autotest] sneaking={} (wanted {})", mc.thePlayer.isSneaking(), sneak);
            DevAutotest.screenshot(mc, "clientmetics-sneak-" + (outfit + 1) + "-" + SHOTS[shot] + ".png");
            next();
        }
    }

    private static void next() {
        step++;
        ticks = 0;
    }
}
