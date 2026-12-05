package com.ootruffle.clientmetics.cosmetic;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.ootruffle.clientmetics.Clientmetics;
import com.ootruffle.clientmetics.Config;
import com.ootruffle.clientmetics.asset.BadlionFiles;
import com.ootruffle.clientmetics.net.BadlionApi;
import com.ootruffle.clientmetics.platform.Game;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Badlion outfits. Every few seconds the client thread snapshots nearby players and a worker asks
 * Badlion's gateway for their cosmetics in one bulk call. Badlion answers with the same
 * {@code {"d":[{"d":[{"i","t","o","h"}]}]}} shape its native client uses.
 */
public final class BadlionCosmeticManager {

    private static final int SYNC_INTERVAL_TICKS = 200;
    private static final long STALE_MS = 15_000L;
    private static final long MIN_BACKOFF_MS = 10_000L;
    private static final long MAX_BACKOFF_MS = 300_000L;

    private static final Map<UUID, List<BadlionCosmetic>> OUTFITS = new ConcurrentHashMap<>();
    private static final AtomicReference<Set<UUID>> PENDING = new AtomicReference<>();
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        final Thread thread = new Thread(r, "Clientmetics-Badlion");
        thread.setDaemon(true);
        return thread;
    });

    // Client thread only.
    private static boolean active;
    private static int ticks;
    private static Set<UUID> lastVisible = Collections.emptySet();
    private static long lastRequestAt;

    // Worker thread only.
    private static long nextAttempt;
    private static long backoff = MIN_BACKOFF_MS;
    private static volatile int generation;

    private BadlionCosmeticManager() {}

    public static List<BadlionCosmetic> outfit(UUID uuid) {
        final List<BadlionCosmetic> outfit = uuid == null ? null : OUTFITS.get(uuid);
        return outfit == null ? Collections.<BadlionCosmetic>emptyList() : outfit;
    }

    /** The cape cosmetic for this player, or null. */
    public static BadlionCosmetic capeCosmetic(UUID uuid) {
        if (uuid != null && !Config.get().badlionCape && isSelf(uuid)) {
            return null;
        }
        for (BadlionCosmetic cosmetic : outfit(uuid)) {
            if (cosmetic.isCape()) {
                return cosmetic;
            }
        }
        return null;
    }

    private static boolean isSelf(UUID uuid) {
        final net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getMinecraft();
        if (mc.thePlayer != null) {
            return uuid.equals(mc.thePlayer.getUniqueID());
        }
        return uuid.equals(Game.get().sessionId());
    }

    /** The cape texture path for this player, or null. Render thread only. */
    public static String cape(UUID uuid) {
        final BadlionCosmetic cape = capeCosmetic(uuid);
        return cape == null ? null : BadlionFiles.capePath(cape.id);
    }

    /**
     * This player's Badlion nametag icon ({@code BLC_NAMETAG_ICON} or {@code INSIDER_NAMETAG_ICON}),
     * or null. For ClientTag; see {@code docs/clienttag-badlion-nametag-icons.md}.
     */
    public static BadlionCosmetic icon(UUID uuid) {
        for (BadlionCosmetic cosmetic : outfit(uuid)) {
            if ("BLC_NAMETAG_ICON".equals(cosmetic.type) || "INSIDER_NAMETAG_ICON".equals(cosmetic.type)) {
                return cosmetic;
            }
        }
        return null;
    }

    public static int knownPlayers() {
        return OUTFITS.size();
    }

    /** Dev only: seed the outfit cache, so the cape autotest needs no Badlion lookup. */
    public static void remember(UUID uuid, List<BadlionCosmetic> outfit) {
        OUTFITS.put(uuid, Collections.unmodifiableList(new ArrayList<>(outfit)));
        for (BadlionCosmetic cosmetic : outfit) {
            com.ootruffle.clientmetics.render.BadlionCapeRenderer.preload(cosmetic);
        }
    }

    public static void onClientTick() {
        final Config config = Config.get();
        final Game game = Game.get();
        final boolean inWorld = game.inWorld();
        final boolean enabled = config.enabled && config.badlionOn() && config.termsNoticeSeen && inWorld
                && (!game.singleplayer() || config.showOwn);
        if (!enabled) {
            if (active) {
                active = false;
                generation++;
                OUTFITS.clear();
                lastVisible = Collections.emptySet();
                PENDING.set(null);
            }
            return;
        }
        active = true;
        if (++ticks < SYNC_INTERVAL_TICKS) {
            return;
        }
        ticks = 0;

        final Set<UUID> visible = new LinkedHashSet<>();
        for (Game.Player player : game.playersByDistance()) {
            if (visible.size() >= Math.max(1, config.maxPlayers)) {
                break;
            }
            final UUID uuid = player.uuid;
            if (uuid == null || uuid.version() != 4 || (player.self && !config.showOwn)) {
                continue;
            }
            visible.add(uuid);
        }
        final long now = System.currentTimeMillis();
        if (visible.equals(lastVisible) && now - lastRequestAt < STALE_MS) {
            return;
        }
        lastVisible = visible;
        lastRequestAt = now;
        if (PENDING.getAndSet(visible) == null) {
            WORKER.execute(BadlionCosmeticManager::sync);
        }
    }

    private static void sync() {
        final Set<UUID> visible = PENDING.getAndSet(null);
        if (visible == null || visible.isEmpty()) {
            return;
        }
        final long now = System.currentTimeMillis();
        if (now < nextAttempt) {
            return;
        }
        final int gen = generation;
        final List<UUID> ordered = new ArrayList<>(visible);
        try {
            final JsonObject response = BadlionApi.bulk(Game.get().sessionId(), Game.get().sessionName(), ordered);
            if (gen != generation) {
                return;
            }
            final JsonArray results = response.has("d") ? response.getAsJsonArray("d") : new JsonArray();
            final Map<UUID, List<BadlionCosmetic>> next = new HashMap<>();
            for (int i = 0; i < ordered.size(); i++) {
                final List<BadlionCosmetic> cosmetics = new ArrayList<>();
                if (i < results.size() && results.get(i).isJsonObject()) {
                    final JsonObject entry = results.get(i).getAsJsonObject();
                    final JsonArray list = entry.has("d") ? entry.getAsJsonArray("d") : new JsonArray();
                    for (int j = 0; j < list.size(); j++) {
                        if (!list.get(j).isJsonObject()) {
                            continue;
                        }
                        final BadlionCosmetic cosmetic = BadlionCosmetic.decode(list.get(j).getAsJsonObject());
                        cosmetics.add(cosmetic);
                        if (cosmetic.isCape()) {
                            final String path = BadlionFiles.capePath(cosmetic.id);
                            if (path != null) {
                                com.ootruffle.clientmetics.asset.Textures.preload(path,
                                        com.ootruffle.clientmetics.asset.Textures.Kind.CLOAK);
                            }
                            com.ootruffle.clientmetics.render.BadlionCapeRenderer.preload(cosmetic);
                        }
                    }
                }
                next.put(ordered.get(i), Collections.unmodifiableList(cosmetics));
            }
            OUTFITS.keySet().retainAll(visible);
            OUTFITS.putAll(next);
            backoff = MIN_BACKOFF_MS;
            nextAttempt = 0L;
            if (Config.get().debug) {
                Clientmetics.LOGGER.info("Badlion: {} players, {} outfits", ordered.size(), next.size());
            }
        } catch (Exception e) {
            Clientmetics.LOGGER.warn("Badlion lookup failed ({}), retrying in {}s", e.toString(), backoff / 1000);
            nextAttempt = now + backoff;
            backoff = Math.min(backoff * 2, MAX_BACKOFF_MS);
        }
    }
}
