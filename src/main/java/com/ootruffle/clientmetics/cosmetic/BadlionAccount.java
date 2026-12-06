package com.ootruffle.clientmetics.cosmetic;

import com.ootruffle.clientmetics.Clientmetics;
import com.ootruffle.clientmetics.Config;
import com.ootruffle.clientmetics.Consent;
import com.ootruffle.clientmetics.asset.BadlionCatalog;
import com.ootruffle.clientmetics.asset.BadlionFiles;
import com.ootruffle.clientmetics.net.BadlionApi;
import com.ootruffle.clientmetics.platform.Game;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Your own Badlion outfit, for the wardrobe. Badlion's gateway answers {@code HasCosmeticBulk} for
 * any UUID, so asking about yourself returns what you're wearing. It has no way to say what you
 * <em>own</em>: its native client asks the launcher's private service for that, which isn't exposed
 * here. The wardrobe therefore shows the equipped outfit only and leaves equipping to Badlion.
 * <p>
 * The one thing that can be changed here is whether your cape shows on this client
 * ({@link Config#badlionCape}); nothing is sent to Badlion.
 */
public final class BadlionAccount {

    private static final String LOADED = "What you're wearing on Badlion. Click the cape to toggle it; other items change in Badlion's Locker.";
    private static final String EMPTY = "You aren't wearing any Badlion cosmetics. Equip them in Badlion's Locker.";

    /** An immutable snapshot of the account, swapped whole so the screen always reads a consistent one. */
    public static final class State {
        /** Equipped cosmetics, in Badlion's order. */
        public final List<BadlionCosmetic> equipped;
        /** Whether your cape shows on this client ({@link Config#badlionCape} when this was made). */
        public final boolean capeShown;

        State(List<BadlionCosmetic> equipped, boolean capeShown) {
            this.equipped = Collections.unmodifiableList(new ArrayList<>(equipped));
            this.capeShown = capeShown;
        }

        public boolean isEquipped(BadlionCosmetic cosmetic) {
            return !cosmetic.isCape() || capeShown;
        }

        /** The equipped cape's texture path, or null. */
        public String cape() {
            for (BadlionCosmetic cosmetic : equipped) {
                if (cosmetic.isCape()) {
                    return BadlionFiles.capePath(cosmetic.id);
                }
            }
            return null;
        }
    }

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        final Thread t = new Thread(r, "Clientmetics-BadlionAccount");
        t.setDaemon(true);
        return t;
    });

    private static volatile State state;
    private static volatile String status = "";
    private static volatile boolean busy;
    /** Bumped by {@link #clear()} so a lookup that finishes after the wardrobe closed is dropped. */
    private static volatile int generation;
    /** Dev-only sample data (see DevAutotest): nothing is asked of Badlion. */
    private static volatile boolean demo;

    private BadlionAccount() {}

    /** Dev only: fills the wardrobe with a sample outfit so the screen can be checked without a Badlion lookup. */
    public static void loadDemo(List<BadlionCosmetic> equipped) {
        demo = true;
        state = new State(equipped, Config.get().badlionCape);
        status = "Demo data (dev only, nothing is asked of Badlion)";
    }

    public static boolean available() {
        return Config.get().enabled && Config.get().badlionOn();
    }

    /**
     * The loaded outfit, or null before {@link #refresh()} has finished (or after the wardrobe
     * closed). Swapped for a new one when the cape setting changes, here or in the settings.
     */
    public static State state() {
        final State current = state;
        final boolean capeShown = Config.get().badlionCape;
        if (current != null && current.capeShown != capeShown) {
            state = new State(current.equipped, capeShown);
            return state;
        }
        return current;
    }

    /** A short line for the screen: what's happening or what went wrong. */
    public static String status() {
        return status;
    }

    public static boolean isBusy() {
        return busy;
    }

    /** Looks your outfit up on Badlion's gateway. */
    public static void refresh() {
        if (demo || busy) {
            return;
        }
        final String problem = unavailable();
        if (problem != null) {
            status = problem;
            return;
        }
        final Game game = Game.get();
        final UUID self = game.sessionId();
        final String name = game.sessionName();
        final int current = generation;
        busy = true;
        status = "Reading your Badlion outfit...";
        WORKER.execute(() -> {
            try {
                BadlionCatalog.load();
                final List<BadlionCosmetic> equipped = new ArrayList<>();
                for (BadlionCosmetic cosmetic : BadlionApi.outfits(self, name, Collections.singletonList(self)).get(0)) {
                    if (cosmetic.id > 0) {
                        equipped.add(cosmetic);
                    }
                }
                if (current != generation) {
                    return;
                }
                state = new State(equipped, Config.get().badlionCape);
                BadlionCosmeticManager.showOutfit(self, equipped); // So your own player shows it straight away.
                status = equipped.isEmpty() ? EMPTY : LOADED;
            } catch (Exception e) {
                if (current == generation) {
                    state = new State(Collections.<BadlionCosmetic>emptyList(), Config.get().badlionCape);
                    status = "Couldn't read your Badlion outfit: " + message(e);
                }
                Clientmetics.LOGGER.warn("Couldn't read your Badlion outfit: {}", e.toString());
            } finally {
                busy = false;
            }
        });
    }

    /** Shows or hides your Badlion cape on this client. Badlion has no way to equip from here. */
    public static void toggle(int cosmeticId) {
        final State current = state;
        if (current == null) {
            return;
        }
        BadlionCosmetic cape = null;
        for (BadlionCosmetic cosmetic : current.equipped) {
            if (cosmetic.isCape() && cosmetic.id == cosmeticId) {
                cape = cosmetic;
            }
        }
        if (cape == null) {
            status = "Only your cape can be toggled here; other items change in Badlion's Locker.";
            return;
        }
        final Config config = Config.get();
        config.badlionCape = !config.badlionCape;
        Config.save();
        status = config.badlionCape ? "Your Badlion cape shows on this client again." : "Your Badlion cape is hidden on this client.";
    }

    /** Drops the loaded outfit when the wardrobe closes, so it's looked up fresh next time. */
    public static void clear() {
        if (demo) {
            return;
        }
        generation++;
        state = null;
        status = "";
    }

    /** Why the outfit can't be read right now, or null if it can. */
    private static String unavailable() {
        if (!available()) {
            return "Badlion cosmetics are turned off in the settings.";
        }
        if (!Consent.accepted()) {
            return "Accept the first-launch warning to read your Badlion outfit.";
        }
        if (Game.get().sessionId() == null) {
            return "Sign in to Minecraft to read your Badlion outfit.";
        }
        return null;
    }

    private static String message(Exception e) {
        return e.getMessage() == null ? e.toString() : e.getMessage();
    }
}
