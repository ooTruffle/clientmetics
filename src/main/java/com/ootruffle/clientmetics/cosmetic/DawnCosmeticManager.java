package com.ootruffle.clientmetics.cosmetic;

import com.ootruffle.clientmetics.Clientmetics;
import com.ootruffle.clientmetics.Config;
import com.ootruffle.clientmetics.asset.DawnCatalog;
import com.ootruffle.clientmetics.compat.ClientTagCompat;
import com.ootruffle.clientmetics.net.DawnAuthenticator;
import com.ootruffle.clientmetics.net.DawnSocket;
import com.ootruffle.clientmetics.render.CosmeticRenderer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import com.ootruffle.clientmetics.platform.Game;

/**
 * Tracks nearby players on Dawn's gateway ({@code players.tracked}) and stores the slot-to-slug
 * outfit it sends back for each one, the same way {@link CosmeticManager} does for Lunar:
 * <ol>
 *     <li>Once a second the client thread snapshots nearby players.</li>
 *     <li>The worker thread diffs that against who's tracked and sends {@code track} frames with
 *     the players to add and remove, in batches.</li>
 *     <li>Snapshots (and later equip changes) replace that player's entry, which the renderer reads.</li>
 * </ol>
 * The connection is kept across world changes (swapping lobbies), and its access token is reused
 * until it expires, so the Mojang session join that signs in to Dawn happens once per launch at
 * most. With ClientTag installed, its Dawn connection is used instead of opening a second one.
 */
public final class DawnCosmeticManager {

    private static final int SYNC_INTERVAL_TICKS = 20;
    private static final int CONNECT_RETRY_TICKS = 40;
    private static final int MAX_BATCH = 100;
    private static final long MIN_BACKOFF_MS = 30_000;
    private static final long MAX_BACKOFF_MS = 300_000;
    private static final long STABLE_CONNECTION_MS = 300_000;
    /** Re-sign-in this long before the token's own expiry rather than using it until it's refused. */
    private static final long TOKEN_REFRESH_MARGIN_MS = 60_000;

    private static final Map<UUID, DawnCosmeticSnapshot> OUTFITS = new ConcurrentHashMap<>();
    private static final AtomicReference<Set<UUID>> PENDING = new AtomicReference<>();
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        final Thread t = new Thread(r, "Clientmetics-Dawn");
        t.setDaemon(true);
        return t;
    });
    /** Written by the worker; read by the socket's thread when a snapshot arrives. */
    private static final Set<UUID> tracked = ConcurrentHashMap.newKeySet();

    // Client thread only.
    private static boolean wasWanted;
    private static boolean wasTracking;
    private static int ticks;
    private static int connectTicks;

    // Worker thread only.
    private static volatile DawnSocket socket;
    /** Whether the current tick is using ClientTag's Dawn session (read by the worker's sync). */
    private static volatile boolean sharing;
    /** Kept across world changes and reconnects so signing in again needs no Mojang session join. */
    private static volatile DawnAuthenticator.Token token;
    private static long connectedAt;
    private static long nextConnectAttempt;
    private static long backoff = MIN_BACKOFF_MS;
    private static boolean warnedOffline;

    private DawnCosmeticManager() {}

    /** The player's Dawn outfit, or null if they aren't known to be on Dawn. */
    public static DawnCosmeticSnapshot outfit(UUID uuid) {
        final DawnCosmeticSnapshot local = LocalUnlock.dawn(uuid);
        if (local != null) {
            return local;
        }
        return uuid == null ? null : OUTFITS.get(uuid);
    }

    /** Shows an outfit without the gateway (dev checks). */
    public static void showOutfit(DawnCosmeticSnapshot snapshot) {
        OUTFITS.put(snapshot.player, snapshot);
        CosmeticRenderer.preloadDawn(snapshot.equipped.values());
    }

    /** The access token the gateway connected with, or null; the wardrobe reuses it. */
    public static String token() {
        final DawnAuthenticator.Token current = token;
        return current == null ? null : current.jwt;
    }

    public static boolean isConnected() {
        final DawnSocket s = socket;
        return s != null && s.isOpen();
    }

    public static void onClientTick() {
        final Game game = Game.get();
        final Config config = Config.get();
        final boolean inWorld = game.inWorld();
        final boolean multiplayer = inWorld && !game.singleplayer();
        // Signing in only needs the catalogue and consent, not a world: the session is the
        // account's, so it can be paid for while a menu is up instead of after joining a server.
        final boolean wanted = config.enabled && config.termsNoticeSeen && config.dawnOn() && DawnCatalog.get() != null;
        final boolean tracking = wanted && inWorld && (multiplayer || config.showOwn);
        // ClientTag only tracks Dawn players on servers, so singleplayer (where "show my own"
        // can still draw you) keeps this mod's own session.
        final boolean shared = wanted && (!inWorld || multiplayer) && ClientTagCompat.dawnShared();
        // Out of a world the gateway is opened early, so its one session join is paid from a menu.
        final boolean connectable = wanted && (!inWorld || tracking) && !shared;
        sharing = shared;
        if (shared && socket != null) {
            // ClientTag's session has taken over; ours would be a duplicate. Its outfits replace
            // what we already have, so they're left alone rather than blanked.
            WORKER.execute(DawnCosmeticManager::closeSocket);
        }
        if (wanted != wasWanted) {
            wasWanted = wanted;
            connectTicks = 0;
            if (!wanted) {
                // Stop whatever it was tracking on ClientTag's session too, if this mod was using it.
                ClientTagCompat.trackDawnAlso(Collections.emptyList());
                WORKER.execute(DawnCosmeticManager::disconnect);
            }
        }
        if (connectable && (socket == null || !socket.isOpen()) && ++connectTicks >= CONNECT_RETRY_TICKS) {
            connectTicks = 0;
            WORKER.execute(DawnCosmeticManager::connectNow);
        }
        // A world change keeps the connection: only who we track is reset.
        if (tracking != wasTracking) {
            wasTracking = tracking;
            ticks = 0;
            if (!tracking) {
                OUTFITS.clear();
                if (shared) {
                    ClientTagCompat.trackDawnAlso(Collections.emptyList());
                } else {
                    WORKER.execute(DawnCosmeticManager::resetTracking);
                }
            }
        }
        if (!tracking || ++ticks < SYNC_INTERVAL_TICKS) {
            return;
        }
        ticks = 0;

        final Set<UUID> visible = new LinkedHashSet<>();
        for (Game.Player player : game.playersByDistance()) {
            if (visible.size() >= Math.max(1, config.maxPlayers)) {
                break;
            }
            final UUID uuid = player.uuid;
            // Real accounts have v4 UUIDs; server NPCs can't have a Dawn account.
            if (uuid == null || uuid.version() != 4 || (player.self && !config.showOwn)) {
                continue;
            }
            visible.add(uuid);
        }
        if (shared) {
            // Ask ClientTag's session to track our players too (self included), then read its
            // results: one Dawn session and one session join for both mods.
            ClientTagCompat.trackDawnAlso(visible);
            sharedSync(visible);
            return;
        }
        // Coalesce: if the worker is still busy (e.g. signing in), the newest snapshot wins.
        if (PENDING.getAndSet(visible) == null) {
            WORKER.execute(DawnCosmeticManager::sync);
        }
    }

    /** Copies the outfits ClientTag's Dawn session has for these players, without a second connection. */
    private static void sharedSync(Set<UUID> visible) {
        for (UUID uuid : visible) {
            final Map<String, String> equipped = ClientTagCompat.dawnEquipped(uuid);
            final DawnCosmeticSnapshot known = OUTFITS.get(uuid);
            if (equipped == null || equipped.isEmpty()) {
                if (known != null) {
                    OUTFITS.remove(uuid);
                }
                continue;
            }
            if (known != null && known.equipped.equals(equipped)) {
                continue;
            }
            final DawnCosmeticSnapshot snapshot = DawnCosmeticSnapshot.of(uuid, equipped);
            OUTFITS.put(uuid, snapshot);
            CosmeticRenderer.preloadDawn(snapshot.equipped.values());
            if (Config.get().debug) {
                Clientmetics.LOGGER.info("Dawn outfit for {} (via ClientTag): {}", uuid, equipped);
            }
        }
        OUTFITS.keySet().retainAll(visible);
    }

    private static void disconnect() {
        if (socket != null) {
            socket.close();
            socket = null;
            Clientmetics.LOGGER.info("Disconnected from Dawn");
        }
        tracked.clear();
        OUTFITS.clear();
    }

    /** Closes the gateway without dropping its outfits: ClientTag's session is taking over. */
    private static void closeSocket() {
        if (socket != null) {
            socket.close();
            socket = null;
            Clientmetics.LOGGER.info("Disconnected from Dawn (ClientTag keeps the session)");
        }
        tracked.clear();
    }

    /** Leaves the players tracked for the world we just left, without dropping the connection. */
    private static void resetTracking() {
        if (socket != null && socket.isOpen() && !tracked.isEmpty()) {
            final List<UUID> all = new ArrayList<>(tracked);
            for (int i = 0; i < all.size(); i += MAX_BATCH) {
                socket.track(Collections.<UUID>emptyList(), slice(all, i));
            }
        }
        tracked.clear();
        OUTFITS.clear();
    }

    /** Worker task: open the gateway (from the title screen too), without tracking anybody yet. */
    private static void connectNow() {
        ensureConnected();
    }

    private static void sync() {
        final Set<UUID> visible = PENDING.getAndSet(null);
        if (visible == null || sharing || !ensureConnected()) {
            return;
        }
        final List<UUID> added = new ArrayList<>();
        for (UUID uuid : visible) {
            if (!tracked.contains(uuid)) {
                added.add(uuid);
            }
        }
        final List<UUID> removed = new ArrayList<>();
        for (UUID uuid : tracked) {
            if (!visible.contains(uuid)) {
                removed.add(uuid);
            }
        }
        tracked.removeAll(removed);
        tracked.addAll(added);
        for (UUID uuid : removed) {
            OUTFITS.remove(uuid);
        }
        for (int i = 0; i < Math.max(added.size(), removed.size()); i += MAX_BATCH) {
            socket.track(slice(added, i), slice(removed, i));
        }
    }

    private static List<UUID> slice(List<UUID> list, int from) {
        return from >= list.size() ? Collections.<UUID>emptyList() : list.subList(from, Math.min(from + MAX_BATCH, list.size()));
    }

    private static void store(DawnCosmeticSnapshot snapshot) {
        if (!tracked.contains(snapshot.player)) {
            return; // Left render range (or we disconnected) before the reply arrived.
        }
        OUTFITS.put(snapshot.player, snapshot);
        CosmeticRenderer.preloadDawn(snapshot.equipped.values());
        if (Config.get().debug) {
            Clientmetics.LOGGER.info("Dawn outfit for {}: {}", snapshot.player, snapshot.equipped);
        }
    }

    private static boolean ensureConnected() {
        if (socket != null && socket.isOpen()) {
            return true;
        }
        final long now = System.currentTimeMillis();
        if (socket != null) {
            Clientmetics.LOGGER.info("Dawn socket closed");
            if (now - connectedAt >= STABLE_CONNECTION_MS) {
                backoff = MIN_BACKOFF_MS;
            }
            socket = null;
            tracked.clear();
            OUTFITS.clear();
            scheduleRetry(now);
            return false;
        }
        if (now < nextConnectAttempt) {
            return false;
        }
        final Game game = Game.get();
        final String sessionToken = game.sessionToken();
        if (game.sessionId() == null || sessionToken == null || sessionToken.length() < 32) {
            // Offline or dev accounts can't pass Mojang's session check, so don't keep trying.
            if (!warnedOffline) {
                warnedOffline = true;
                Clientmetics.LOGGER.warn("Not connecting to Dawn: this account isn't logged in to Microsoft (offline or dev session)");
            }
            nextConnectAttempt = now + MAX_BACKOFF_MS;
            return false;
        }
        final DawnAuthenticator.Token kept = token;
        final boolean reused = kept != null
                && (kept.expiresAt == 0 || System.currentTimeMillis() < kept.expiresAt - TOKEN_REFRESH_MARGIN_MS);
        try {
            final DawnAuthenticator.Token usable = reused ? kept : DawnAuthenticator.fetchToken();
            socket = DawnSocket.connect(usable.jwt, DawnCosmeticManager::store);
            token = usable;
            connectedAt = System.currentTimeMillis();
            tracked.clear();
            Clientmetics.LOGGER.info("Connected to Dawn");
            return true;
        } catch (Exception e) {
            if (reused) {
                // The token we kept was refused: sign in again next time rather than retrying it.
                token = null;
            }
            Clientmetics.LOGGER.warn("Couldn't connect to Dawn ({}), retrying in {}s", e.toString(), backoff / 1000);
            scheduleRetry(now);
            return false;
        }
    }

    private static void scheduleRetry(long now) {
        nextConnectAttempt = now + backoff;
        backoff = Math.min(backoff * 2, MAX_BACKOFF_MS);
    }

}
