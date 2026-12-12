package com.ootruffle.clientmetics.cosmetic;

import com.ootruffle.clientmetics.Clientmetics;
import com.ootruffle.clientmetics.Config;
import com.ootruffle.clientmetics.asset.GalaCapes;
import com.ootruffle.clientmetics.net.GalaApi;
import com.ootruffle.clientmetics.net.GalaSocket;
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
 * Gala Client cosmetics for nearby players, over Gala's websocket (see {@link GalaSocket}), the way
 * {@link DawnCosmeticManager} does it for Dawn:
 * <ol>
 *     <li>Once a second the client thread snapshots nearby players (real v4 UUIDs only).</li>
 *     <li>The worker diffs that against who's subscribed and sends {@code SubscribePlayers} /
 *     {@code UnsubscribePlayers}, at most {@link #MAX_SUBSCRIPTIONS} players, as Gala allows.</li>
 *     <li>Gala answers with each Gala user's equipped cosmetics, and pushes changes after that.</li>
 * </ol>
 * Signing in takes a Mojang session join; its token is kept for its two hours (less a margin)
 * across reconnects and world changes, so that happens at most every two hours.
 * Only capes are drawn for now ({@link #cape}); other slots are kept for {@code /cm cosmetics}.
 */
public final class GalaCosmeticManager {

    public static final String CAPE_SLOT = "cape";
    private static final int MAX_SUBSCRIPTIONS = 512;
    private static final int MAX_BATCH = 100;
    private static final int SYNC_INTERVAL_TICKS = 20;
    private static final int CONNECT_RETRY_TICKS = 40;
    private static final long PING_MS = 15_000;
    private static final long TOKEN_LIFETIME_MS = 2 * 60 * 60_000L - 5 * 60_000L;
    private static final long MIN_BACKOFF_MS = 30_000;
    private static final long MAX_BACKOFF_MS = 300_000;
    private static final long STABLE_CONNECTION_MS = 300_000;

    /** Each Gala user's slots (cape, hat, wings...) to cosmetic ids. */
    private static final Map<UUID, Map<String, Integer>> OUTFITS = new ConcurrentHashMap<>();
    /** Subscribed players Gala says are online on it. */
    private static final Set<UUID> USERS = ConcurrentHashMap.newKeySet();
    private static final AtomicReference<Set<UUID>> PENDING = new AtomicReference<>();
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        final Thread t = new Thread(r, "Clientmetics-Gala");
        t.setDaemon(true);
        return t;
    });
    private static final Set<UUID> subscribed = ConcurrentHashMap.newKeySet();

    // Client thread only.
    private static boolean wasWanted;
    private static boolean wasTracking;
    private static int ticks;
    private static int connectTicks;

    // Worker thread only.
    private static volatile GalaSocket socket;
    private static volatile String token;
    private static volatile long tokenExpires;
    private static volatile UUID tokenFor;
    private static long connectedAt;
    private static long lastPing;
    private static long nextConnectAttempt;
    private static long backoff = MIN_BACKOFF_MS;
    private static boolean warnedOffline;

    private GalaCosmeticManager() {}

    /** The texture path of this player's Gala cape, or null. */
    public static String cape(UUID uuid) {
        final Integer id = slot(uuid, CAPE_SLOT);
        return id == null ? null : GalaCapes.path(id);
    }

    /** The cosmetic id in one of this player's Gala slots, or null. */
    public static Integer slot(UUID uuid, String slot) {
        final Map<String, Integer> outfit = uuid == null ? null : OUTFITS.get(uuid);
        return outfit == null ? null : outfit.get(slot);
    }

    /** This player's Gala slots, for listing; empty if they aren't known to be on Gala. */
    public static Map<String, Integer> outfit(UUID uuid) {
        final Map<String, Integer> outfit = uuid == null ? null : OUTFITS.get(uuid);
        return outfit == null ? Collections.emptyMap() : Collections.unmodifiableMap(outfit);
    }

    /** Whether Gala says this player is online on Gala right now. */
    public static boolean isGalaUser(UUID uuid) {
        return uuid != null && USERS.contains(uuid);
    }

    /** A token for the wardrobe to reuse, or null if there's none still good. */
    public static String token() {
        final UUID account = Game.get().sessionId();
        return token != null && account != null && account.equals(tokenFor)
                && System.currentTimeMillis() < tokenExpires ? token : null;
    }

    /** Keeps a token the wardrobe signed in with, so the websocket doesn't need its own session join. */
    public static void shareToken(String newToken) {
        final UUID account = Game.get().sessionId();
        if (newToken != null && account != null) {
            token = newToken;
            tokenFor = account;
            tokenExpires = System.currentTimeMillis() + TOKEN_LIFETIME_MS;
        }
    }

    /** Your own equip in the wardrobe: shown at once, before Gala echoes it back. */
    public static void showOwn(String slot, Integer id) {
        final UUID self = Game.get().sessionId();
        if (self == null) {
            return;
        }
        final Map<String, Integer> outfit = new HashMap<>(OUTFITS.getOrDefault(self, Map.of()));
        if (id == null) {
            outfit.remove(slot);
        } else {
            outfit.put(slot, id);
        }
        OUTFITS.put(self, outfit);
    }

    public static void onClientTick() {
        final Game game = Game.get();
        final Config config = Config.get();
        final boolean inWorld = game.inWorld();
        final boolean multiplayer = inWorld && !game.singleplayer();
        final boolean wanted = config.enabled && config.termsNoticeSeen && config.galaOn();
        final boolean tracking = wanted && inWorld && (multiplayer || config.showOwn);
        if (wanted != wasWanted) {
            wasWanted = wanted;
            connectTicks = 0;
            if (!wanted) {
                WORKER.execute(GalaCosmeticManager::disconnect);
            }
        }
        if (tracking && (socket == null || !socket.isOpen()) && ++connectTicks >= CONNECT_RETRY_TICKS) {
            connectTicks = 0;
            WORKER.execute(GalaCosmeticManager::ensureConnected);
        }
        if (tracking != wasTracking) {
            wasTracking = tracking;
            ticks = 0;
            if (!tracking) {
                // Left the world: keep the token, drop the connection (Gala only knows who we see).
                WORKER.execute(GalaCosmeticManager::disconnect);
            }
        }
        if (!tracking || ++ticks < SYNC_INTERVAL_TICKS) {
            return;
        }
        ticks = 0;
        final Set<UUID> visible = new LinkedHashSet<>();
        final int limit = Math.max(1, Math.min(config.maxPlayers, MAX_SUBSCRIPTIONS));
        final UUID ownAccount = game.sessionId();
        for (Game.Player player : game.playersByDistance()) {
            if (visible.size() >= limit) {
                break;
            }
            if (player.self) {
                // The local entity can have another UUID from the signed-in account (offline servers).
                if (config.showOwn && ownAccount != null) {
                    visible.add(ownAccount);
                }
                continue;
            }
            if (player.uuid != null && player.uuid.version() == 4 && !game.singleplayer()) {
                visible.add(player.uuid);
            }
        }
        if (PENDING.getAndSet(visible) == null) {
            WORKER.execute(GalaCosmeticManager::sync);
        }
    }

    private static void sync() {
        final Set<UUID> visible = PENDING.getAndSet(null);
        if (visible == null || !ensureConnected()) {
            return;
        }
        final long now = System.currentTimeMillis();
        if (now - lastPing >= PING_MS) {
            lastPing = now;
            socket.ping();
        }
        final List<UUID> added = new ArrayList<>();
        for (UUID uuid : visible) {
            if (!subscribed.contains(uuid)) {
                added.add(uuid);
            }
        }
        final List<UUID> removed = new ArrayList<>();
        for (UUID uuid : subscribed) {
            if (!visible.contains(uuid)) {
                removed.add(uuid);
            }
        }
        subscribed.removeAll(removed);
        for (UUID uuid : removed) {
            OUTFITS.remove(uuid);
            USERS.remove(uuid);
        }
        for (int i = 0; i < removed.size(); i += MAX_BATCH) {
            socket.unsubscribe(removed.subList(i, Math.min(i + MAX_BATCH, removed.size())));
        }
        subscribed.addAll(added);
        for (int i = 0; i < added.size(); i += MAX_BATCH) {
            socket.subscribe(added.subList(i, Math.min(i + MAX_BATCH, added.size())));
        }
    }

    private static boolean ensureConnected() {
        if (socket != null && socket.isOpen()) {
            return true;
        }
        final long now = System.currentTimeMillis();
        if (socket != null) {
            Clientmetics.LOGGER.info("Gala socket closed");
            if (now - connectedAt >= STABLE_CONNECTION_MS) {
                backoff = MIN_BACKOFF_MS;
            }
            socket = null;
            clearPlayers();
            scheduleRetry(now);
            return false;
        }
        if (now < nextConnectAttempt) {
            return false;
        }
        final Game game = Game.get();
        final String sessionToken = game.sessionToken();
        final String username = game.sessionName();
        if (game.sessionId() == null || username == null || sessionToken == null || sessionToken.length() < 32) {
            if (!warnedOffline) {
                warnedOffline = true;
                Clientmetics.LOGGER.warn("Not connecting to Gala: this account isn't logged in to Microsoft (offline or dev session)");
            }
            nextConnectAttempt = now + MAX_BACKOFF_MS;
            return false;
        }
        final String kept = token();
        try {
            if (kept == null) {
                shareToken(GalaApi.signIn(username));
            }
            socket = GalaSocket.connect(token, new GalaSocket.Listener() {
                @Override public void snapshot(Map<UUID, Map<String, Integer>> equipped, Set<UUID> users) {
                    GalaCosmeticManager.snapshot(equipped, users);
                }

                @Override public void equipped(UUID player, String slot, Integer cosmetic) {
                    GalaCosmeticManager.equipped(player, slot, cosmetic);
                }

                @Override public void presence(UUID player, boolean online) {
                    GalaCosmeticManager.presence(player, online);
                }
            });
            connectedAt = System.currentTimeMillis();
            lastPing = connectedAt;
            clearPlayers();
            Clientmetics.LOGGER.info("Connected to Gala");
            return true;
        } catch (Exception e) {
            if (kept != null) {
                token = null; // Refused: sign in again next time.
            }
            Clientmetics.LOGGER.warn("Couldn't connect to Gala ({}), retrying in {}s", e.toString(), backoff / 1000);
            scheduleRetry(now);
            return false;
        }
    }

    private static void snapshot(Map<UUID, Map<String, Integer>> equipped, Set<UUID> users) {
        for (UUID uuid : users) {
            if (subscribed.contains(uuid)) {
                USERS.add(uuid);
            }
        }
        for (Map.Entry<UUID, Map<String, Integer>> entry : equipped.entrySet()) {
            if (!subscribed.contains(entry.getKey())) {
                continue; // Left range before the reply arrived.
            }
            if (entry.getValue().isEmpty()) {
                OUTFITS.remove(entry.getKey());
            } else {
                OUTFITS.put(entry.getKey(), new HashMap<>(entry.getValue()));
            }
            if (Config.get().debug) {
                Clientmetics.LOGGER.info("Gala outfit for {}: {}", entry.getKey(), entry.getValue());
            }
        }
    }

    private static void equipped(UUID player, String slot, Integer cosmetic) {
        if (!subscribed.contains(player)) {
            return;
        }
        OUTFITS.compute(player, (uuid, old) -> {
            final Map<String, Integer> outfit = old == null ? new HashMap<>() : new HashMap<>(old);
            if (cosmetic == null) {
                outfit.remove(slot);
            } else {
                outfit.put(slot, cosmetic);
            }
            return outfit.isEmpty() ? null : outfit;
        });
    }

    private static void presence(UUID player, boolean online) {
        if (online && subscribed.contains(player)) {
            USERS.add(player);
        } else if (!online) {
            USERS.remove(player);
        }
    }

    private static void disconnect() {
        if (socket != null) {
            socket.close();
            socket = null;
            Clientmetics.LOGGER.info("Disconnected from Gala");
        }
        clearPlayers();
    }

    private static void clearPlayers() {
        subscribed.clear();
        OUTFITS.clear();
        USERS.clear();
    }

    private static void scheduleRetry(long now) {
        nextConnectAttempt = now + backoff;
        backoff = Math.min(backoff * 2, MAX_BACKOFF_MS);
    }
}
