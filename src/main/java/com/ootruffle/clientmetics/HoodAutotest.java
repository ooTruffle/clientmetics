package com.ootruffle.clientmetics;

import com.google.gson.JsonArray;
import com.ootruffle.clientmetics.asset.EssentialCatalog;
import com.ootruffle.clientmetics.cosmetic.EssentialCosmeticManager;
import com.ootruffle.clientmetics.cosmetic.EssentialSnapshot;
import com.ootruffle.clientmetics.render.CapeShape;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;

/**
 * Dev-only check that a cape pushes a hood ({@code CLIENTMETICS_AUTOTEST=hood}): wears each hood with
 * a cape, standing, running, sneaking and in a chestplate, and screenshots it with the push on and off
 * ({@code clientmetics-hood-<cape renderer>-*}), then quits. Load a cape mod with
 * {@code -Pclientmetics.devMods=<jar>} to check its capes; otherwise it's the vanilla cape.
 */
final class HoodAutotest {

    /** What to wear, as Essential slot=cosmetic: {@code CLIENTMETICS_CAPE_ITEMS} (comma separated), or the hoods. */
    private static final String[] HOODS = System.getenv().getOrDefault("CLIENTMETICS_CAPE_ITEMS",
            "TOP=HOODIE,TOP=BONE_HOODIE,TOP=CAMO_HOODIE").split(",");
    private static final String[] SHOTS = {"stand-side", "run-side", "run-side-off", "run-back", "run-back-off", "sneak-side",
            "run-side-armour"};

    private static int step;
    private static int ticks;
    private static float fov;
    private static float yaw;
    private static boolean loaded;
    private static Boolean essentialBefore;

    private HoodAutotest() {}

    static void tick() {
        final Minecraft mc = Minecraft.getMinecraft();
        final Config config = Config.get();
        ticks++;
        // In memory only.
        config.termsNoticeSeen = true;
        if (essentialBefore == null) {
            essentialBefore = config.essential;
        }
        if (step < 0) {
            return;
        }
        essentialOn(config, true);
        mc.gameSettings.pauseOnLostFocus = false;
        if (step == 0) {
            if (ticks == 1) {
                com.ootruffle.clientmetics.asset.Assets.EXECUTOR.execute(EssentialCatalog::load);
            }
            if (EssentialCatalog.get() != null && mc.currentScreen instanceof GuiMainMenu && mc.theWorld == null) {
                fov = mc.gameSettings.fovSetting;
                mc.launchIntegratedServer("clientmetics-hood", "clientmetics-hood",
                        new WorldSettings(1234L, WorldSettings.GameType.CREATIVE, false, false, WorldType.FLAT));
                next();
            }
            return;
        }
        if (mc.thePlayer == null) {
            ticks = 0;
            return;
        }
        if (mc.currentScreen != null) {
            mc.displayGuiScreen(null);
        }
        for (net.minecraft.world.WorldServer world : mc.getIntegratedServer().worldServers) {
            if (world != null) {
                world.setWorldTime(6000);
            }
        }
        final int hood = (step - 1) / SHOTS.length;
        final int sneakKey = mc.gameSettings.keyBindSneak.getKeyCode();
        if (hood >= HOODS.length) {
            KeyBinding.setKeyBindState(sneakKey, false);
            mc.gameSettings.fovSetting = fov;
            essentialOn(config, essentialBefore);
            Clientmetics.LOGGER.info("[autotest] done, quitting");
            mc.shutdown();
            step = -1;
            return;
        }
        final String shot = SHOTS[(step - 1) % SHOTS.length];
        final boolean side = shot.contains("side");
        KeyBinding.setKeyBindState(sneakKey, shot.startsWith("sneak"));
        CapeShape.enabled = !shot.endsWith("off");
        mc.gameSettings.hideGUI = true;
        mc.gameSettings.thirdPersonView = 1;
        mc.gameSettings.fovSetting = 30;
        mc.thePlayer.rotationPitch = mc.thePlayer.prevRotationPitch = 5;
        // The camera stays behind the look direction; the body turns side-on to it and runs that way.
        mc.thePlayer.rotationYaw = mc.thePlayer.prevRotationYaw = 0;
        yaw = side ? 90 : 0;
        mc.thePlayer.renderYawOffset = mc.thePlayer.prevRenderYawOffset = yaw;
        mc.thePlayer.rotationYawHead = mc.thePlayer.prevRotationYawHead = yaw;
        mc.thePlayer.inventory.armorInventory[2] = shot.endsWith("armour")
                ? new net.minecraft.item.ItemStack(net.minecraft.init.Items.iron_chestplate) : null;
        final double speed = shot.startsWith("run") ? 0.32 : shot.startsWith("sneak") ? 0.2 : 0;
        mc.thePlayer.motionX = -Math.sin(Math.toRadians(yaw)) * speed;
        mc.thePlayer.motionZ = Math.cos(Math.toRadians(yaw)) * speed;
        if (ticks == 1 && shot.equals(SHOTS[0])) {
            final Map<String, String> slots = new LinkedHashMap<>();
            slots.put(HOODS[hood].split("=")[0], HOODS[hood].split("=")[1]);
            slots.put("CAPE", "ESSENTIAL_DISCORD_CAPE");
            EssentialCosmeticManager.showOutfit(new EssentialSnapshot(mc.thePlayer.getUniqueID(), slots,
                    Collections.<String, JsonArray>emptyMap()));
        }
        if (step == 1 && ticks < 1200 && !loaded) {
            // Downloading or decoding: start timing once a cape is drawn.
            loaded = !CapeShape.source.isEmpty();
            if (loaded) {
                ticks = 1;
            }
            return;
        }
        if (ticks > (step == 1 ? 60 : 25)) {
            Clientmetics.LOGGER.info("[autotest] {} {}: cape from {}, hood pushed {} degrees, leaning {}, widened {}, moved {}", HOODS[hood], shot,
                    CapeShape.source, Math.round(CapeShape.lastLift),
                    CapeShape.lastLean, CapeShape.lastWiden, CapeShape.lastPush());
            DevAutotest.screenshot(mc, "clientmetics-hood-" + CapeShape.source + "-" + HOODS[hood].split("=")[1] + "-" + shot + ".png");
            next();
        }
    }

    /** Also sets OneConfig's settings page, which otherwise turns Essential off again every second. */
    private static void essentialOn(Config config, boolean on) {
        config.essential = on;
        if (!net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("oneconfigv1")) {
            return;
        }
        try {
            final Class<?> page = Class.forName("com.ootruffle.clientmetics.compat.ClientmeticsPage");
            final java.lang.reflect.Field instance = page.getDeclaredField("INSTANCE");
            instance.setAccessible(true);
            page.getField("essential").setBoolean(instance.get(null), on);
        } catch (ReflectiveOperationException e) {
            Clientmetics.LOGGER.warn("[autotest] couldn't set the OneConfig page", e);
        }
    }

    private static void next() {
        step++;
        ticks = 0;
    }
}
