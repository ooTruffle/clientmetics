package com.ootruffle.clientmetics.cosmetic;

import com.ootruffle.clientmetics.Clientmetics;
import com.ootruffle.clientmetics.Config;
import com.ootruffle.clientmetics.asset.AuroraCapes;
import com.ootruffle.clientmetics.net.AuroraApi;
import com.ootruffle.clientmetics.platform.Game;
import java.io.IOException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/** Refreshes equipped Aurora capes for nearby players and the local account. */
public final class AuroraCosmeticManager {

    private static final long REFRESH_MS = 30_000;
    private static final long RETRY_MS = 60_000;
    private static final long SCAN_MS = 2_000;
    private static final Executor WORKER = Executors.newSingleThreadExecutor(task -> {
        final Thread thread = new Thread(task, "Clientmetics-Aurora");
        thread.setDaemon(true);
        return thread;
    });

    private record Result(long generation, Map<UUID, UUID> players, Map<UUID, String> capes, boolean success) {}

    private static Object world;
    private static long generation;
    private static Map<UUID, UUID> lookedUp = Map.of();
    private static final Map<UUID, String> CAPES = new HashMap<>();
    private static CompletableFuture<Result> request;
    private static long nextScan;
    private static long nextRefresh;
    private static long retryAt;

    private AuroraCosmeticManager() {}

    public static void refresh() {
        generation++;
        nextScan = 0;
        nextRefresh = 0;
        retryAt = 0;
    }

    public static String cape(UUID uuid) {
        final String id = CAPES.get(uuid);
        return id == null ? null : AuroraCapes.PREFIX + id;
    }

    public static void onClientTick(Object currentWorld) {
        final Config config = Config.get();
        final Game game = Game.get();
        final boolean enabled = currentWorld != null && config.enabled && config.termsNoticeSeen
                && config.auroraOn() && config.showCloaks;
        final Object activeWorld = enabled ? currentWorld : null;
        if (world != activeWorld) {
            world = activeWorld;
            generation++;
            lookedUp = Map.of();
            CAPES.clear();
            nextScan = 0;
            nextRefresh = 0;
        }

        final long now = System.currentTimeMillis();
        // Snapshot ownership also changes when the same world is disabled and enabled again.
        if (request != null && request.isDone()) {
            final Result result = request.join();
            request = null;
            if (!result.success()) {
                retryAt = now + RETRY_MS;
            } else if (result.generation() == generation) {
                lookedUp = result.players();
                CAPES.clear();
                CAPES.putAll(result.capes());
                nextRefresh = now + REFRESH_MS;
                nextScan = 0;
            }
        }
        if (!enabled || now < nextScan) {
            return;
        }
        nextScan = now + SCAN_MS;
        // The local entity can have a different UUID from the signed-in Minecraft account.
        final Map<UUID, UUID> nearby = new LinkedHashMap<>();
        final boolean singleplayer = game.singleplayer();
        final UUID ownAccount = config.showOwn ? game.sessionId() : null;
        final int limit = Math.max(0, Math.min(config.maxPlayers, AuroraApi.BATCH_SIZE));
        for (Game.Player player : game.playersByDistance()) {
            if (nearby.size() >= limit) {
                break;
            }
            final UUID account = player.self ? ownAccount : singleplayer ? null : player.uuid;
            if (player.uuid != null && account != null) {
                nearby.put(player.uuid, account);
            }
        }
        CAPES.keySet().retainAll(nearby.keySet());
        if (nearby.isEmpty()) {
            lookedUp = Map.of();
        } else if (request == null && now >= retryAt && (now >= nextRefresh || !nearby.equals(lookedUp))) {
            final long requestedGeneration = generation;
            request = CompletableFuture.supplyAsync(() -> lookup(requestedGeneration, nearby), WORKER);
        }
    }

    private static Result lookup(long generation, Map<UUID, UUID> players) {
        try {
            final Map<UUID, String> equipped = AuroraApi.capes(new HashSet<>(players.values()));
            final Map<UUID, String> capes = new HashMap<>();
            players.forEach((entity, account) -> {
                final String cape = equipped.get(account);
                if (cape != null) {
                    capes.put(entity, cape);
                }
            });
            return new Result(generation, players, capes, true);
        } catch (IOException | RuntimeException e) {
            Clientmetics.LOGGER.warn("Couldn't look up Aurora capes ({}), retrying in {}s", e.toString(), RETRY_MS / 1000);
            return new Result(generation, players, Map.of(), false);
        }
    }
}
