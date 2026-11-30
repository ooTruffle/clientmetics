package com.ootruffle.clientmetics.cosmetic;

import com.ootruffle.clientmetics.platform.Game;
import java.util.List;
import java.util.UUID;

/**
 * Local unlock mode, turned on with the JVM launch argument {@code -Dclientmetics.unlockAll=true}.
 *
 * <p>While it is on, the wardrobe offers every cosmetic in each supported catalogue (Lunar, Dawn,
 * Essential), not only the ones the account owns. Anything equipped this way is <b>only drawn on
 * this client</b>: no outfit change or cosmetic setting is sent to Lunar, Dawn or Essential, so the
 * account is left exactly as it was and nobody else sees the change. Your outfit is still read from
 * those services, as the starting point.
 *
 * <p>The outfit picked here overrides what the services push for your own player until the game
 * closes (it isn't saved anywhere).
 */
public final class LocalUnlock {

    public static final String PROPERTY = "clientmetics.unlockAll";
    public static final boolean ENABLED = Boolean.getBoolean(PROPERTY);

    /** Appended to wardrobe messages so it's clear nothing was saved. */
    static final String NOTE = " (local only, not synced)";

    // Your own outfit as last picked in the wardrobe, per source; null until something is changed.
    private static volatile Own<List<EquippedCosmetic>> lunar;
    private static volatile DawnCosmeticSnapshot dawn;
    private static volatile EssentialSnapshot essential;

    private static final class Own<T> {
        final UUID player;
        final T value;

        Own(UUID player, T value) {
            this.player = player;
            this.value = value;
        }
    }

    private LocalUnlock() {}

    static void setLunar(UUID self, List<EquippedCosmetic> outfit) {
        lunar = self == null ? null : new Own<>(self, outfit);
    }

    static void setDawn(DawnCosmeticSnapshot snapshot) {
        dawn = snapshot;
    }

    static void setEssential(EssentialSnapshot snapshot) {
        essential = snapshot;
    }

    /** The locally picked Lunar outfit if {@code uuid} is you, else null. */
    static List<EquippedCosmetic> lunar(UUID uuid) {
        final Own<List<EquippedCosmetic>> own = lunar;
        return own != null && own.player.equals(uuid) && isSelf(uuid) ? own.value : null;
    }

    static DawnCosmeticSnapshot dawn(UUID uuid) {
        final DawnCosmeticSnapshot own = dawn;
        return own != null && own.player.equals(uuid) && isSelf(uuid) ? own : null;
    }

    static EssentialSnapshot essential(UUID uuid) {
        final EssentialSnapshot own = essential;
        return own != null && own.player.equals(uuid) && isSelf(uuid) ? own : null;
    }

    private static boolean isSelf(UUID uuid) {
        return uuid != null && uuid.equals(Game.get().sessionId());
    }

}
