package com.ootruffle.clientmetics;

import com.ootruffle.clientmetics.cosmetic.CosmeticManager;
import com.ootruffle.clientmetics.cosmetic.EquippedCosmetic;
import java.lang.reflect.Method;
import java.util.Arrays;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiChat;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;

/**
 * Dev-only check of the chat commands ({@code CLIENTMETICS_AUTOTEST=commands}, best with
 * {@code -Pclientmetics.devOneConfig=true}, since OneConfig takes {@code /clientmetics} first): types
 * {@code /clientmetics cosmetics} and {@code /cm cosmetics <you>} into the chat screen and presses
 * Enter, as a player would, then screenshots the chat. Each should list the demo Lunar outfit, and
 * neither should reach the server ("Unknown command").
 */
final class CommandAutotest {

    private static final String[] COMMANDS = {"/clientmetics cosmetics", "/cm cosmetics %s", "/cm hideothers on", "/clientmetics hideothers off"};

    private static int step;
    private static int ticks;

    private CommandAutotest() {}

    static void tick() {
        final Minecraft mc = Minecraft.getMinecraft();
        ticks++;
        Config.get().termsNoticeSeen = true; // In memory only.
        mc.gameSettings.pauseOnLostFocus = false;
        if (step == 0) {
            if (mc.currentScreen instanceof GuiMainMenu && mc.theWorld == null) {
                mc.launchIntegratedServer("clientmetics-commands", "clientmetics-commands",
                        new WorldSettings(1234L, WorldSettings.GameType.CREATIVE, false, false, WorldType.FLAT));
                step++;
                ticks = 0;
            }
            return;
        }
        if (mc.thePlayer == null || step > COMMANDS.length) {
            return;
        }
        if (ticks == 40) {
            CosmeticManager.showOutfit(mc.thePlayer.getUniqueID(),
                    Arrays.asList(EquippedCosmetic.preview(9949), EquippedCosmetic.preview(9950)));
            final String command = String.format(COMMANDS[step - 1], mc.thePlayer.getName());
            Clientmetics.LOGGER.info("[autotest] typing {}", command);
            mc.displayGuiScreen(new GuiChat(command));
        }
        if (ticks == 45) {
            try {
                final Method keyTyped = GuiScreen.class.getDeclaredMethod("keyTyped", char.class, int.class);
                keyTyped.setAccessible(true);
                keyTyped.invoke(mc.currentScreen, '\r', 28); // Enter
            } catch (ReflectiveOperationException e) {
                Clientmetics.LOGGER.error("[autotest] couldn't press Enter", e);
            }
        }
        if (ticks == 80) {
            DevAutotest.screenshot(mc, "clientmetics-commands-" + step + ".png");
            step++;
            ticks = 0;
            if (step > COMMANDS.length) {
                Clientmetics.LOGGER.info("[autotest] done, quitting");
                mc.shutdown();
            }
        }
    }

}
