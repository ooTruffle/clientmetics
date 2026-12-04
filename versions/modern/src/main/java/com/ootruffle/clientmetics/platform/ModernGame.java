package com.ootruffle.clientmetics.platform;

import com.ootruffle.clientmetics.render.Notice;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;

/** {@link Game} for modern Fabric versions. */
public final class ModernGame implements Game {

    @Override
    public UUID sessionId() {
        return Minecraft.getInstance().getUser().getProfileId();
    }

    @Override
    public String sessionName() {
        return Minecraft.getInstance().getUser().getName();
    }

    @Override
    public String sessionToken() {
        return Minecraft.getInstance().getUser().getAccessToken();
    }

    @Override
    public void joinServer(String serverId) throws Exception {
        final Minecraft mc = Minecraft.getInstance();
        final User user = mc.getUser();
        mc.services().sessionService().joinServer(user.getProfileId(), user.getAccessToken(), serverId);
    }

    @Override
    public boolean inWorld() {
        final Minecraft mc = Minecraft.getInstance();
        return mc.level != null && mc.player != null;
    }

    @Override
    public boolean singleplayer() {
        return Minecraft.getInstance().hasSingleplayerServer();
    }

    @Override
    public Object currentScreen() {
        return Minecraft.getInstance().gui.screen();
    }

    @Override
    public boolean noticeOpen() {
        return Minecraft.getInstance().gui.screen() instanceof Notice.Screen;
    }

    @Override
    public boolean titleScreenOpen() {
        return Minecraft.getInstance().gui.screen() instanceof TitleScreen;
    }

    @Override
    public void quit() {
        Minecraft.getInstance().stop();
    }

    @Override
    public void showNotice(String title, String message, String yes, String no, int delaySeconds,
                           Consumer<Boolean> onAnswer) {
        final Minecraft mc = Minecraft.getInstance();
        final Screen previous = mc.gui.screen();
        mc.gui.setScreen(Notice.create(title, message, yes, no, delaySeconds, answer -> {
            onAnswer.accept(answer);
            mc.gui.setScreen(previous);
        }));
    }

    @Override
    public List<Game.Player> playersByDistance() {
        final Minecraft mc = Minecraft.getInstance();
        final LocalPlayer self = mc.player;
        if (mc.level == null || self == null) {
            return new ArrayList<>();
        }
        // Game.Player shadows Minecraft's here, hence AbstractClientPlayer.
        final List<AbstractClientPlayer> players = new ArrayList<>(mc.level.players());
        players.sort(Comparator.comparingDouble(p -> p.distanceToSqr(self)));
        final List<Game.Player> out = new ArrayList<>(players.size());
        for (AbstractClientPlayer player : players) {
            out.add(new Game.Player(player.getUUID(), player == self));
        }
        return out;
    }

}
