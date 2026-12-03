package com.ootruffle.clientmetics.cosmetic;

import com.google.gson.JsonObject;
import com.ootruffle.clientmetics.Clientmetics;
import com.ootruffle.clientmetics.Config;
import com.ootruffle.clientmetics.Consent;
import com.ootruffle.clientmetics.asset.LabyModCatalog;
import com.ootruffle.clientmetics.asset.LabyModFiles;
import com.ootruffle.clientmetics.platform.Game;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Tracks nearby players' equipped outfits. Only the client thread touches the world and lookup map. */
public final class LabyModCosmeticManager {
    private static final long REFRESH_MS = 5 * 60_000;
    private static final int SCAN_INTERVAL = 5;
    private static final ThreadPoolExecutor WORKERS = new ThreadPoolExecutor(0, 3, 30, TimeUnit.SECONDS,
            new SynchronousQueue<>(), task -> {
                final Thread worker = new Thread(task, "Clientmetics-LabyMod");
                worker.setDaemon(true);
                return worker;
            });
    private static final Map<UUID, CompletableFuture<Outfit>> LOOKUPS = new HashMap<>();
    private static final Set<UUID> TRACKED = new HashSet<>();
    private static final AtomicReference<OwnOutfit> OWN_OUTFIT = new AtomicReference<>();
    private static Object world;
    private static UUID account;
    private static UUID self;
    private static List<Integer> localIds;
    private static Outfit localOutfit;
    private static int ticks;

    private LabyModCosmeticManager() {}

    private record OwnOutfit(UUID account, long revision, Outfit outfit) {}

    /** Keeps a confirmed wardrobe outfit available to the world renderer after the screen closes. */
    public static void rememberOwnOutfit(UUID account, long revision, List<LabyModCatalog.Equipped> equipped) {
        final OwnOutfit update = new OwnOutfit(account, revision,
                new Outfit(List.copyOf(equipped), System.currentTimeMillis() + REFRESH_MS));
        OWN_OUTFIT.accumulateAndGet(update, (known, incoming) ->
                known == null || incoming.revision() > known.revision() ? incoming : known);
    }

    private static Outfit ownOutfit(long now) {
        final OwnOutfit own = OWN_OUTFIT.get();
        return own != null && own.account().equals(account) && now < own.outfit().refreshAt ? own.outfit() : null;
    }

    private static final class Outfit {
        final List<LabyModCatalog.Equipped> equipped;
        final long refreshAt;
        List<LabyModCatalog.Item> models;

        Outfit(List<LabyModCatalog.Equipped> equipped, long refreshAt) {
            this.equipped = equipped;
            this.refreshAt = refreshAt;
        }
    }

    public static void onClientTick(Object currentWorld) {
        final Config config = Config.get();
        final boolean publicLookups = config.labymodOn() && !LabyModFiles.offlineCatalog();
        final Object activeWorld = config.enabled && (publicLookups || LocalUnlock.ENABLED)
                && Consent.accepted() ? currentWorld : null;
        if (world != activeWorld) {
            world = activeWorld;
            LOOKUPS.clear();
            TRACKED.clear();
            self = null;
            account = null;
            ticks = 0;
        }
        if (world == null || ticks++ % SCAN_INTERVAL != 0) {
            return;
        }
        final long now = System.currentTimeMillis();
        TRACKED.clear();
        self = null;
        account = Game.get().sessionId();
        final boolean ownCached = ownOutfit(now) != null;
        boolean saturated = false;
        for (Game.Player player : Game.get().playersByDistance()) {
            final UUID uuid = player.uuid;
            if (player.self) {
                self = uuid;
            }
            if (!publicLookups) {
                if (player.self) {
                    break;
                }
                continue;
            }
            if (TRACKED.size() >= Math.max(0, config.maxPlayers)) {
                break;
            }
            final UUID lookupId = player.self && account != null ? account : uuid;
            if (uuid == null || lookupId == null || lookupId.version() != 4
                    || (!config.showOwn && player.self) || !TRACKED.add(uuid)) {
                continue;
            }
            if (player.self && (ownCached || LocalUnlock.laby() != null)) {
                LOOKUPS.remove(lookupId);
                continue;
            }
            final CompletableFuture<Outfit> lookup = LOOKUPS.get(lookupId);
            final Outfit existing = lookup == null ? null : lookup.getNow(null);
            if (!saturated && (lookup == null || existing != null && now >= existing.refreshAt)) {
                try {
                    LOOKUPS.put(lookupId, CompletableFuture.supplyAsync(() -> fetch(lookupId, player.self), WORKERS));
                } catch (RejectedExecutionException ignored) {
                    saturated = true; // No queue: try the nearest outstanding players again at the next scan.
                }
            }
        }
    }

    public static String cape(UUID uuid) {
        final Outfit outfit = outfit(uuid);
        if (outfit == null || outfit.equipped.stream().noneMatch(item -> item.id() == 0)) {
            return null;
        }
        if (outfit == localOutfit) {
            return LabyModFiles.cape(LabyModFiles.FIXTURE_CAPE);
        }
        return LabyModFiles.cape(uuid.equals(self) && account != null ? account : uuid);
    }

    public static List<LabyModCatalog.Item> models(UUID uuid) {
        final Outfit outfit = outfit(uuid);
        if (outfit == null || outfit.equipped.isEmpty()) {
            return List.of();
        }
        if (outfit.models == null) {
            if (outfit.equipped.stream().noneMatch(item -> item.id() > 0)) {
                outfit.models = List.of();
            } else {
                final LabyModCatalog catalog = LabyModCatalog.get();
                if (catalog == null) {
                    return List.of();
                }
                outfit.models = outfit.equipped.stream().filter(item -> item.id() != 0).map(catalog::resolve)
                        .filter(Objects::nonNull).toList();
            }
        }
        return outfit.models;
    }

    private static Outfit outfit(UUID uuid) {
        final Config config = Config.get();
        if (uuid == null || !config.enabled) {
            return null;
        }
        final boolean ownPlayer = uuid.equals(self);
        if (ownPlayer) {
            if (!config.showOwn) {
                return null;
            }
            final List<Integer> equipped = LocalUnlock.laby();
            if (equipped != localIds) {
                localIds = equipped;
                localOutfit = equipped == null ? null : new Outfit(equipped.stream()
                        .map(id -> new LabyModCatalog.Equipped(id, new com.google.gson.JsonArray())).toList(), Long.MAX_VALUE);
            }
            if (localOutfit != null) {
                return localOutfit;
            }
        }
        if (!config.labymodOn() || !TRACKED.contains(uuid)) {
            return null;
        }
        final long now = System.currentTimeMillis();
        final Outfit confirmed = ownPlayer ? ownOutfit(now) : null;
        if (confirmed != null) {
            return confirmed;
        }
        final UUID lookupId = ownPlayer && account != null ? account : uuid;
        final CompletableFuture<Outfit> request = LOOKUPS.get(lookupId);
        final Outfit outfit = request == null ? null : request.getNow(null);
        return outfit != null && now < outfit.refreshAt ? outfit : null;
    }

    private static Outfit fetch(UUID uuid, boolean ownPlayer) {
        try {
            final JsonObject data = ownPlayer ? LabyModFiles.freshUserdata(uuid) : LabyModFiles.userdata(uuid);
            return data == null ? new Outfit(List.of(), ownPlayer ? System.currentTimeMillis() + REFRESH_MS : Long.MAX_VALUE)
                    : new Outfit(LabyModCatalog.equipped(data), System.currentTimeMillis() + REFRESH_MS);
        } catch (Exception e) {
            if (Config.get().debug) {
                Clientmetics.LOGGER.warn("Couldn't read LabyMod outfit: {}", e.toString());
            }
            return new Outfit(List.of(), System.currentTimeMillis() + LabyModFiles.RETRY_MS);
        }
    }
}
