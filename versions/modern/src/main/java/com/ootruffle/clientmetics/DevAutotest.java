package com.ootruffle.clientmetics;

import com.ootruffle.clientmetics.asset.AssetFiles;
import com.ootruffle.clientmetics.asset.Catalog;
import com.ootruffle.clientmetics.asset.GpuTextures;
import com.ootruffle.clientmetics.asset.MemoryJanitor;
import com.ootruffle.clientmetics.cosmetic.LunarAccount;
import com.ootruffle.clientmetics.render.WardrobeDev;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.util.FileUtil;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.presets.WorldPresets;

/**
 * Dev-only smoke test, the 26.2 counterpart of 1.8.9's default autotest. With
 * {@code CLIENTMETICS_AUTOTEST=1} a dev run opens a new test world, wears sample cosmetics that are
 * cached locally, opens the wardrobe, then shows the player from the front and the back, takes
 * screenshots of each, frees and reloads everything and quits. The other 1.8.9 modes aren't here yet.
 */
public final class DevAutotest {

    private static final boolean ENABLED = FabricLoader.getInstance().isDevelopmentEnvironment()
            && "1".equals(System.getenv("CLIENTMETICS_AUTOTEST"));
    private static final String[] CATEGORIES = {"cloak", "hat", "mask", "bandanna", "pet", "dragon_wings", "backpack", "bodywear", "suits", "shoes"};

    private static int step;
    private static int ticks;

    private DevAutotest() {}

    public static void onClientTick() {
        if (!ENABLED) {
            return;
        }
        final Minecraft mc = Minecraft.getInstance();
        ticks++;
        Config.get().termsNoticeSeen = true; // In memory only: nothing loads until the warning is accepted.
        switch (step) {
            case 0:
                // Any menu will do: on a fresh run directory 26.2 opens its accessibility screen
                // in front of the title screen, and nothing here closes it.
                if (Catalog.get() != null && mc.level == null && mc.gui.overlay() == null && mc.gui.screen() != null) {
                    Clientmetics.LOGGER.info("[autotest] opening a test world");
                    openTestWorld(mc);
                    next();
                }
                break;
            case 1:
                if (mc.player != null && mc.gui.screen() == null && ticks > 60) {
                    final List<Integer> owned = sampleIds();
                    Clientmetics.LOGGER.info("[autotest] {} sample cosmetics", owned.size());
                    LunarAccount.loadDemo(owned);
                    final Catalog catalog = Catalog.get();
                    for (String category : new String[]{"cloak", "mask", "pet"}) {
                        for (int id : owned) {
                            if (category.equals(catalog.entry(id).category)) {
                                LunarAccount.toggle(id);
                                break;
                            }
                        }
                    }
                    mc.gui.setScreen(ClientmeticsMod.wardrobeScreen());
                    next();
                }
                break;
            case 2:
                if (ticks > 240) { // Let models and textures load.
                    screenshot(mc, "clientmetics-wardrobe-all.png");
                    mc.gui.setScreen(null);
                    mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT);
                    next();
                }
                break;
            case 3:
                if (ticks > 40) {
                    screenshot(mc, "clientmetics-world-front.png");
                    mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                    next();
                }
                break;
            case 4:
                if (ticks > 40) {
                    screenshot(mc, "clientmetics-world-back.png");
                    mc.options.setCameraType(CameraType.FIRST_PERSON);
                    // Memory: free everything, then check it all loads and draws again.
                    final int before = GpuTextures.uploadedFrames();
                    MemoryJanitor.sweepAll();
                    Clientmetics.LOGGER.info("[autotest] freed everything: {} texture frames before, {} after",
                            before, GpuTextures.uploadedFrames());
                    mc.gui.setScreen(ClientmeticsMod.wardrobeScreen());
                    next();
                }
                break;
            case 5:
                if (ticks > 200) {
                    Clientmetics.LOGGER.info("[autotest] after reload: {} texture frames", GpuTextures.uploadedFrames());
                    if (mc.gui.screen() instanceof WardrobeDev dev) {
                        dev.devSelectEquipped(-1);
                    }
                    screenshot(mc, "clientmetics-wardrobe-reloaded.png");
                    next();
                }
                break;
            case 6:
                Clientmetics.LOGGER.info("[autotest] done, quitting");
                mc.stop();
                next();
                break;
            default:
                break;
        }
    }

    /** A new flat survival world each run (1.8.9 reuses one; making one fresh is simpler here). */
    private static void openTestWorld(Minecraft mc) {
        final LevelSettings settings = new LevelSettings("clientmetics-test", GameType.SURVIVAL,
                LevelSettings.DifficultySettings.DEFAULT, false, WorldDataConfiguration.DEFAULT);
        try {
            final String folder = FileUtil.findAvailableName(mc.getLevelSource().getBaseDir(), "clientmetics-test", "");
            mc.createWorldOpenFlows().createFreshLevel(folder, settings, SelectWorldScreen.TEST_OPTIONS,
                    WorldPresets::createTestWorldDimensions, new TitleScreen());
        } catch (IOException e) {
            Clientmetics.LOGGER.error("[autotest] FAIL couldn't make the test world", e);
            mc.stop();
        }
    }

    private static void next() {
        step++;
        ticks = 0;
    }

    private static void screenshot(Minecraft mc, String name) {
        Screenshot.grab(mc.gameDirectory, name, mc.gameRenderer.mainRenderTarget(), 1, message -> {});
        Clientmetics.LOGGER.info("[autotest] saved screenshots/{}", name);
    }

    /** Up to four cosmetics per category whose files are already on disk, so they render offline. */
    private static List<Integer> sampleIds() {
        final Catalog catalog = Catalog.get();
        final List<Integer> out = new ArrayList<>();
        for (String category : CATEGORIES) {
            int found = 0;
            for (Catalog.Entry e : catalog.entries()) {
                if (found >= 4 || !category.equals(e.category) || !AssetFiles.existsLocally(e.resource)) {
                    continue;
                }
                if (!e.geckolib && e.modelName != null) {
                    final Catalog.ModelSettings s = catalog.model(e.modelName);
                    if (s == null || !AssetFiles.existsLocally(s.objPath())) {
                        continue;
                    }
                }
                out.add(e.id);
                found++;
            }
        }
        return out;
    }

}
