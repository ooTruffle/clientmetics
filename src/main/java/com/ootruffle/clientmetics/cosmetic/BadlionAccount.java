package com.ootruffle.clientmetics.cosmetic;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.ootruffle.clientmetics.Clientmetics;
import com.ootruffle.clientmetics.Config;
import com.ootruffle.clientmetics.Consent;
import com.ootruffle.clientmetics.asset.Assets;
import com.ootruffle.clientmetics.asset.BadlionCatalog;
import com.ootruffle.clientmetics.asset.BadlionFiles;
import com.ootruffle.clientmetics.net.BadlionApi;
import com.ootruffle.clientmetics.platform.Game;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Your own Badlion outfit, for the wardrobe. Badlion's gateway answers {@code HasCosmeticBulk} for
 * any UUID, so asking about yourself returns what you're wearing. It has no way to say what you
 * <em>own</em>: its native client asks the launcher's private service for that, which isn't exposed
 * here. The wardrobe therefore shows the equipped outfit only and leaves equipping to Badlion.
 */
public final class BadlionAccount {

    /** One lookup's result: the equipped cosmetics, and a line for the wardrobe to show. */
    public static final class State {
        public final List<BadlionCosmetic> equipped;
        public final String message;

        State(List<BadlionCosmetic> equipped, String message) {
            this.equipped = equipped;
            this.message = message;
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

    private static volatile State state;
    private static volatile CompletableFuture<State> request;
    private static volatile UUID requestedFor;
    private static volatile long generation;

    private BadlionAccount() {}

    public static boolean available() {
        return Config.get().enabled && Config.get().badlionOn();
    }

    /** The last loaded outfit, or null while it's loading (or after the wardrobe closed). */
    public static State state() {
        return state;
    }

    public static String status() {
        final State loaded = state;
        if (loaded != null) {
            return loaded.message;
        }
        if (!Consent.accepted()) {
            return "Accept the first-launch warning to read your Badlion outfit.";
        }
        if (Game.get().sessionId() == null) {
            return "Sign in to Minecraft to read your Badlion outfit.";
        }
        return busy() ? "Reading your Badlion outfit..." : "";
    }

    public static boolean busy() {
        final CompletableFuture<State> pending = request;
        return pending != null && requestedFor != null && requestedFor.equals(Game.get().sessionId())
                && !pending.isDone();
    }

    /** Looks your outfit up again. Blocking work happens on the asset threads. */
    public static void refresh() {
        if (!available() || !Consent.accepted() || busy()) {
            return;
        }
        final UUID self = Game.get().sessionId();
        if (self == null) {
            return;
        }
        final String name = Game.get().sessionName();
        final long current = ++generation;
        requestedFor = self;
        request = CompletableFuture.supplyAsync(() -> fetch(self, name), Assets.EXECUTOR)
                .thenApply(result -> {
                    if (current == generation) {
                        state = result;
                    }
                    return result;
                });
    }

    /** Drops the cached outfit when the wardrobe closes. */
    public static void clear() {
        generation++;
        request = null;
        requestedFor = null;
        state = null;
    }

    /** Dev only: pretend Badlion answered with this outfit, for the wardrobe autotest. */
    public static void loadDemo(List<BadlionCosmetic> equipped) {
        generation++;
        request = null;
        requestedFor = null;
        state = new State(Collections.unmodifiableList(new ArrayList<>(equipped)),
                "What you're wearing on Badlion. Click the cape to toggle it; other items change in Badlion's Locker.");
    }

    private static State fetch(UUID self, String name) {
        BadlionCatalog.load();
        try {
            final JsonObject response = BadlionApi.bulk(self, name, Collections.singletonList(self));
            final List<BadlionCosmetic> equipped = new ArrayList<>();
            final JsonArray results = response.has("d") ? response.getAsJsonArray("d") : new JsonArray();
            if (results.size() > 0 && results.get(0).isJsonObject()) {
                final JsonObject entry = results.get(0).getAsJsonObject();
                final JsonArray cosmetics = entry.has("d") ? entry.getAsJsonArray("d") : new JsonArray();
                for (JsonElement element : cosmetics) {
                    if (!element.isJsonObject()) {
                        continue;
                    }
                    final BadlionCosmetic cosmetic = BadlionCosmetic.decode(element.getAsJsonObject());
                    if (cosmetic.id > 0) {
                        equipped.add(cosmetic);
                    }
                }
            }
            return new State(Collections.unmodifiableList(equipped), equipped.isEmpty()
                    ? "You aren't wearing any Badlion cosmetics. Equip them in Badlion's Locker."
                    : "What you're wearing on Badlion. Click the cape to toggle it; other items change in Badlion's Locker.");
        } catch (Exception e) {
            Clientmetics.LOGGER.warn("Couldn't read your Badlion outfit: {}", e.toString());
            return new State(Collections.emptyList(),
                    "Couldn't read your Badlion outfit: " + e.getMessage());
        }
    }
}
