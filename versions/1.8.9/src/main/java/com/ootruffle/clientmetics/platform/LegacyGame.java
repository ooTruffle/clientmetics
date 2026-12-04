package com.ootruffle.clientmetics.platform;

import com.ootruffle.clientmetics.render.Notice;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.entity.player.EntityPlayer;

/** {@link Game} for 1.8.9. */
public final class LegacyGame implements Game {

    @Override
    public UUID sessionId() {
        return Minecraft.getMinecraft().getSession().getProfile().getId();
    }

    @Override
    public String sessionName() {
        return Minecraft.getMinecraft().getSession().getUsername();
    }

    @Override
    public String sessionToken() {
        return Minecraft.getMinecraft().getSession().getToken();
    }

    @Override
    public void joinServer(String serverId) throws Exception {
        final Minecraft mc = Minecraft.getMinecraft();
        mc.getSessionService().joinServer(mc.getSession().getProfile(), mc.getSession().getToken(), serverId);
    }

    @Override
    public boolean inWorld() {
        final Minecraft mc = Minecraft.getMinecraft();
        return mc.theWorld != null && mc.thePlayer != null;
    }

    @Override
    public boolean singleplayer() {
        return Minecraft.getMinecraft().isSingleplayer();
    }

    @Override
    public Object currentScreen() {
        return Minecraft.getMinecraft().currentScreen;
    }

    @Override
    public boolean noticeOpen() {
        return Minecraft.getMinecraft().currentScreen instanceof Notice.Screen;
    }

    @Override
    public boolean titleScreenOpen() {
        return Minecraft.getMinecraft().currentScreen instanceof GuiMainMenu;
    }

    @Override
    public void quit() {
        Minecraft.getMinecraft().shutdown();
    }

    @Override
    public void showNotice(String title, String message, String yes, String no, int delaySeconds,
                           Consumer<Boolean> onAnswer) {
        final Minecraft mc = Minecraft.getMinecraft();
        final GuiScreen previous = mc.currentScreen;
        mc.displayGuiScreen(Notice.create(title, message, yes, no, delaySeconds, answer -> {
            onAnswer.accept(answer);
            mc.displayGuiScreen(previous);
        }));
    }

    @Override
    public List<Player> playersByDistance() {
        final Minecraft mc = Minecraft.getMinecraft();
        final EntityPlayer self = mc.thePlayer;
        if (mc.theWorld == null || self == null) {
            return new ArrayList<>();
        }
        final List<EntityPlayer> players = new ArrayList<>(mc.theWorld.playerEntities);
        players.sort(Comparator.comparingDouble(p -> p.getDistanceSqToEntity(self)));
        final List<Player> out = new ArrayList<>(players.size());
        for (EntityPlayer player : players) {
            out.add(new Player(player.getUniqueID(), player == self));
        }
        return out;
    }

}
