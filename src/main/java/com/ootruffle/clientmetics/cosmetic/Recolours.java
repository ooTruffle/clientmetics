package com.ootruffle.clientmetics.cosmetic;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.ootruffle.clientmetics.Clientmetics;
import com.ootruffle.clientmetics.Config;
import com.ootruffle.clientmetics.net.RecolourApi;
import com.ootruffle.clientmetics.platform.Game;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Colours Clientmetics users pick for the cosmetics they wear, shared through the Clientmetics
 * recolour server ({@link RecolourApi}) so every Clientmetics user sees them.
 * <p>
 * A cosmetic is named by its shared colour key. The renderers look up colours for cosmetics
 * a player is wearing, so a colour never equips anything by itself.
 * <p>
 * Your own colours are kept in {@code config/clientmetics/colours.json}, and sent on the first sync
 * and after every change. While on a server the players around you are looked up as they appear,
 * and everyone again (which keeps your own presence alive) every {@link #HEARTBEAT_MS}. Network
 * work runs on one background thread.
 */
public final class Recolours {

    /** At most one request every 5 s (the server allows 30 a minute). */
    private static final int SYNC_INTERVAL_TICKS = 100;
    private static final long HEARTBEAT_MS = 30_000;
    private static final int MAX_LOOKUP = 512;
    public static final int MAX_COLOURS = 64;
    private static final long TOKEN_REFRESH_MARGIN_MS = 60_000;
    private static final long MIN_BACKOFF_MS = 10_000;
    private static final long MAX_BACKOFF_MS = 300_000;
    private static final Gson GSON = new Gson();

    /** Clientmetics users around us -> their colours (RGB) by cosmetic key. */
    private static final Map<UUID, Map<String, Integer>> REMOTE = new ConcurrentHashMap<>();
    /**
     * The bell collar and the ArkoSharks, this mod's own cosmetics, as the server names the items
     * they became. Before that, older versions wore them by these names too.
     */
    public static final String BELL_COLLAR = "bell_collar";
    public static final String ARKOSHARK = "arkoshark";
    public static final String ARKOSHARK_TECH = "arkoshark_tech";
    /** The bell collar's key for colours ({@link RecolourApi.Item#colourKey()}). */
    public static final String BELL_COLLAR_KEY = "clientmetics:" + BELL_COLLAR;

    /** Clientmetics users around us -> the cape the server gives them (see {@code ServerCapes}). */
    private static final Map<UUID, RecolourApi.Cape> REMOTE_CAPES = new ConcurrentHashMap<>();
    /** Clientmetics users around us -> the other uploaded cosmetics they wear (see {@code ServerItems}). */
    private static final Map<UUID, java.util.List<RecolourApi.Item>> REMOTE_ITEMS = new ConcurrentHashMap<>();
    /** Our own colours, by cosmetic key. Copy-on-write so the render thread never sees a half-made change. */
    private static volatile Map<String, Integer> own = load();
    private static final AtomicReference<Set<UUID>> PENDING = new AtomicReference<>();
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        final Thread t = new Thread(r, "Clientmetics-Recolours");
        t.setDaemon(true);
        return t;
    });

    /** The logged-in account, read once a tick (the session builds a new profile on every call). */
    private static volatile UUID self;

    // Client thread only.
    private static boolean wasActive;
    private static int ticks;
    private static int selfTicks;

    // Worker thread only (ownDirty is set from the client thread).
    private static RecolourApi.Token token;
    /** The account {@link #token} logged in as: a different one logs in again. */
    private static volatile String tokenAccount;
    private static final Set<UUID> looked = new HashSet<>();
    private static long lastSync;
    private static long nextAttempt;
    private static long backoff = MIN_BACKOFF_MS;
    private static volatile boolean ownDirty = true;
    /** When we last asked what we may pick outside a multiplayer world (0: not yet this launch). */
    private static volatile long lastPicksRefresh;
    private static final long PICKS_REFRESH_MS = 60_000;
    private static volatile String status = "";

    private Recolours() {}

    public static String labyModKey(int catalogId) {
        return "labymod:" + catalogId;
    }

    /** The colour (RGB) this player picked for this cosmetic, or -1 for its own colours. Any thread. */
    public static int colour(UUID uuid, String key) {
        final Config config = Config.get();
        if (uuid == null || !config.enabled || !config.recolours) {
            return -1;
        }
        final Map<String, Integer> map = uuid.equals(self) ? own : REMOTE.get(uuid);
        final Integer rgb = map == null ? null : map.get(key);
        return rgb == null ? -1 : rgb & 0xFFFFFF;
    }

    /** The cape the server gives this player, or null. Any thread. */
    public static RecolourApi.Cape serverCape(UUID uuid) {
        final Config config = Config.get();
        if (uuid == null || !config.enabled || !config.recolours) {
            return null;
        }
        return uuid.equals(self) ? ownCape() : REMOTE_CAPES.get(uuid);
    }

    /** The account logged in now, as text, or null. */
    private static String account() {
        try {
            final UUID id = Game.get().sessionId();
            return id == null ? null : id.toString();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Whether the saved capes and cosmetics you may pick are this account's (see {@link Config#serverPicksAccount}). */
    private static boolean picksAreThisAccounts() {
        // Both null only in offline dev sessions, which have no account.
        return java.util.Objects.equals(account(), Config.get().serverPicksAccount);
    }

    /** The server capes you may pick (as of the last sync of this account). */
    public static java.util.List<RecolourApi.Cape> availableCapes() {
        if (!picksAreThisAccounts()) {
            return java.util.Collections.emptyList();
        }
        final java.util.List<Config.ServerCape> saved = Config.get().serverCapes;
        final java.util.List<RecolourApi.Cape> out = new java.util.ArrayList<>();
        if (saved != null) {
            for (Config.ServerCape c : saved) {
                if (c != null && c.id != null && c.hash != null) {
                    out.add(new RecolourApi.Cape(c.id, c.name == null ? c.id : c.name, c.hash, Math.max(1, c.fps), c.variantOf, c.recolourable,
                            c.mask != null && c.mask.matches("[0-9a-f]{64}") ? c.mask : null,
                            RecolourApi.Cape.swatchOf(c.swatch), c.smooth));
                }
            }
        }
        return out;
    }

    /** The server cape you picked, if you may still wear it, or null. */
    public static RecolourApi.Cape ownCape() {
        final String id = Config.get().serverCape;
        if (id == null || id.isEmpty()) {
            return null;
        }
        for (RecolourApi.Cape cape : availableCapes()) {
            if (cape.id().equals(id)) {
                return cape;
            }
        }
        return null;
    }

    /** Picks a server cape to wear (null for none), saves it and sends it on the next sync. */
    public static void setOwnCape(String id) {
        Config.get().serverCape = id == null ? "" : id;
        Config.save();
        ownDirty = true;
    }

    /** The other uploaded cosmetics this player wears (one per slot), or an empty list. Any thread. */
    public static java.util.List<RecolourApi.Item> serverItems(UUID uuid) {
        final Config config = Config.get();
        if (uuid == null || !config.enabled || !config.recolours) {
            return java.util.Collections.emptyList();
        }
        if (uuid.equals(self)) {
            return ownItems();
        }
        final java.util.List<RecolourApi.Item> items = REMOTE_ITEMS.get(uuid);
        return items == null ? java.util.Collections.emptyList() : items;
    }

    /** The uploaded cosmetics you may pick (as of the last sync of this account). */
    public static java.util.List<RecolourApi.Item> availableItems() {
        if (!picksAreThisAccounts()) {
            return java.util.Collections.emptyList();
        }
        final java.util.List<Config.ServerItem> saved = Config.get().serverItemsAvailable;
        final java.util.List<RecolourApi.Item> out = new java.util.ArrayList<>();
        if (saved != null) {
            for (Config.ServerItem c : saved) {
                final RecolourApi.Item item = c == null ? null : c.item();
                if (item != null) {
                    out.add(item);
                }
            }
        }
        return out;
    }

    /** The uploaded cosmetics you picked that you may still wear, one per slot. */
    public static java.util.List<RecolourApi.Item> ownItems() {
        final java.util.List<String> picked = Config.get().serverItems;
        if (picked == null || picked.isEmpty()) {
            return java.util.Collections.emptyList();
        }
        final java.util.List<RecolourApi.Item> available = availableItems();
        final java.util.List<RecolourApi.Item> out = new java.util.ArrayList<>();
        final Set<String> slots = new HashSet<>();
        for (String id : picked) {
            for (RecolourApi.Item item : available) {
                if (item.id().equals(id) && slots.add(item.slot())) {
                    out.add(item);
                }
            }
        }
        return out;
    }

    /** Puts on an uploaded cosmetic (taking off whatever was in its slot), or takes it off if worn. */
    public static void toggleOwnItem(String id) {
        final Config config = Config.get();
        final java.util.List<String> next = new java.util.ArrayList<>();
        final java.util.List<RecolourApi.Item> worn = ownItems();
        RecolourApi.Item picked = null;
        for (RecolourApi.Item item : availableItems()) {
            if (item.id().equals(id)) {
                picked = item;
            }
        }
        boolean wasOn = false;
        for (RecolourApi.Item item : worn) {
            if (item.id().equals(id)) {
                wasOn = true;
            } else if (picked == null || !item.slot().equals(picked.slot())) {
                next.add(item.id());
            }
        }
        if (!wasOn && picked != null) {
            next.add(id);
        }
        config.serverItems = next;
        Config.save();
        ownDirty = true;
    }

    /** Sends what you wear (after a switch changed) on the next sync. */
    public static void wearChanged() {
        Config.save();
        ownDirty = true;
    }

    /** Your own colour for this cosmetic, or null. */
    public static Integer own(String key) {
        return own.get(key);
    }

    /**
     * Sets (or with null, clears) your colour for this cosmetic, saves it and sends it on the next
     * sync. False if you already have {@link #MAX_COLOURS} and this would be a new one.
     */
    public static synchronized boolean setOwn(String key, Integer rgb) {
        final Map<String, Integer> next = new TreeMap<>(own);
        if (rgb == null) {
            if (next.remove(key) == null) {
                return true;
            }
        } else {
            if (!next.containsKey(key) && next.size() >= MAX_COLOURS) {
                return false;
            }
            next.put(key, rgb & 0xFFFFFF);
        }
        own = Collections.unmodifiableMap(next);
        save(next);
        ownDirty = true;
        return true;
    }

    /** What the last sync did, for the wardrobe ("" while it's fine). */
    public static String status() {
        return status;
    }

    public static int knownPlayers() {
        return REMOTE.size();
    }

    /** End of every client tick. */
    public static void onClientTick() {
        final Game game = Game.get();
        final Config config = Config.get();
        // You, as the world knows you (the same as the session's account, except in offline dev worlds).
        if (game.inWorld() && (self == null || ++selfTicks % 20 == 0)) {
            UUID you = null;
            for (Game.Player player : game.playersByDistance()) {
                if (player.self) {
                    you = player.uuid;
                    break;
                }
            }
            self = you != null ? you : game.sessionId();
        } else if (self == null) {
            self = game.sessionId();
        }
        final boolean active = config.enabled && config.recolours && config.termsNoticeSeen
                && game.inWorld() && !game.singleplayer();
        if (active != wasActive) {
            wasActive = active;
            ticks = SYNC_INTERVAL_TICKS; // Sync straight away.
            WORKER.execute(active ? Recolours::reset : Recolours::leave);
        }
        if (!active && lastPicksRefresh == 0) {
            refreshPicks(); // Once a launch, so the wardrobe has them before you join a server.
        }
        if (!active || ++ticks < SYNC_INTERVAL_TICKS) {
            return;
        }
        ticks = 0;
        final Set<UUID> visible = new LinkedHashSet<>();
        for (Game.Player player : game.playersByDistance()) {
            if (visible.size() >= MAX_LOOKUP) {
                break;
            }
            // Real accounts have v4 UUIDs; server NPCs can't run the mod.
            if (!player.self && player.uuid != null && player.uuid.version() == 4) {
                visible.add(player.uuid);
            }
        }
        if (PENDING.getAndSet(visible) == null) {
            WORKER.execute(Recolours::sync);
        }
    }

    /**
     * Asks the server which capes and other cosmetics you may pick, when there's no regular sync
     * to say (the title screen, singleplayer): on launch, and when the wardrobe opens, at most once
     * a minute. Sends nothing of yours and looks nobody up. Client thread.
     */
    public static void refreshPicks() {
        final Config config = Config.get();
        final long now = System.currentTimeMillis();
        if (wasActive || !config.enabled || !config.recolours || !config.termsNoticeSeen
                || now - lastPicksRefresh < PICKS_REFRESH_MS && picksAreThisAccounts()) {
            return;
        }
        lastPicksRefresh = now;
        WORKER.execute(() -> {
            try {
                final long at = System.currentTimeMillis();
                if (token == null || token.expiresAt - TOKEN_REFRESH_MARGIN_MS < at || !java.util.Objects.equals(tokenAccount, account())) {
                    tokenAccount = account();
                    token = RecolourApi.login(Game.get().sessionName());
                    ownDirty = true;
                }
                final RecolourApi.SyncResult result = RecolourApi.sync(token, null, false, null, null,
                        Config.get().bellJingle, Collections.emptySet());
                if (result.availableItems != null) {
                    updateAvailableItems(result.availableItems);
                }
                if (result.available != null) {
                    updateAvailableCapes(result.available);
                }
            } catch (RecolourApi.Unauthorized e) {
                token = null;
            } catch (Exception e) {
                Clientmetics.LOGGER.warn("Couldn't ask the Clientmetics server what you may wear: {}", e.toString());
            }
        });
    }

    private static void reset() {
        looked.clear();
        REMOTE.clear();
        REMOTE_CAPES.clear();
        REMOTE_ITEMS.clear();
        lastSync = 0;
        ownDirty = true;
    }

    private static void leave() {
        PENDING.set(null);
        REMOTE.clear();
        REMOTE_CAPES.clear();
        REMOTE_ITEMS.clear();
        looked.clear();
        final RecolourApi.Token t = token;
        if (t != null) {
            try {
                RecolourApi.leave(t);
            } catch (Exception e) {
                // Our presence runs out on its own in a minute and a half.
            }
        }
    }

    private static void sync() {
        final Set<UUID> visible = PENDING.getAndSet(null);
        if (visible == null) {
            return;
        }
        final long now = System.currentTimeMillis();
        if (now < nextAttempt) {
            return;
        }
        final boolean newPlayers = !looked.containsAll(visible);
        if (!newPlayers && !ownDirty && now - lastSync < HEARTBEAT_MS) {
            return;
        }
        try {
            if (token == null || token.expiresAt - TOKEN_REFRESH_MARGIN_MS < now || !java.util.Objects.equals(tokenAccount, account())) {
                tokenAccount = account();
                token = RecolourApi.login(Game.get().sessionName());
                // The server keeps what we wear in memory only: a new login (say, after it
                // restarted) sends everything again.
                ownDirty = true;
            }
            // Cleared before sending: a change made while this is in flight goes out next time.
            final boolean sendOwn = ownDirty;
            ownDirty = false;
            final RecolourApi.SyncResult result;
            try {
                result = RecolourApi.sync(token, sendOwn ? own : null,
                        sendOwn, Config.get().serverCape, ownItemIds(), Config.get().bellJingle, visible);
            } catch (Exception e) {
                if (sendOwn) {
                    ownDirty = true;
                }
                throw e;
            }
            final Map<UUID, Map<String, Integer>> found = result.colours;
            // Everyone looked up is answered for: anyone missing has no colours (or stopped the mod).
            REMOTE.keySet().retainAll(visible);
            REMOTE_CAPES.keySet().retainAll(visible);
            REMOTE_ITEMS.keySet().retainAll(visible);
            for (UUID uuid : visible) {
                final Map<String, Integer> map = found.get(uuid);
                if (map == null) {
                    REMOTE.remove(uuid);
                } else {
                    REMOTE.put(uuid, Collections.unmodifiableMap(map));
                }
                final RecolourApi.Cape cape = result.capes.get(uuid);
                if (cape == null) {
                    REMOTE_CAPES.remove(uuid);
                } else {
                    REMOTE_CAPES.put(uuid, cape);
                }
                final java.util.List<RecolourApi.Item> items = result.items.get(uuid);
                if (items == null) {
                    REMOTE_ITEMS.remove(uuid);
                } else {
                    REMOTE_ITEMS.put(uuid, java.util.List.copyOf(items));
                }
            }
            if (result.availableItems != null) {
                updateAvailableItems(result.availableItems);
            }
            if (result.available != null) {
                updateAvailableCapes(result.available);
            }
            looked.clear();
            looked.addAll(visible);
            lastSync = now;
            backoff = MIN_BACKOFF_MS;
            status = "";
        } catch (RecolourApi.Unauthorized e) {
            token = null;
            nextAttempt = now + MIN_BACKOFF_MS;
        } catch (Exception e) {
            nextAttempt = now + backoff;
            if (backoff == MIN_BACKOFF_MS || Config.get().debug) {
                Clientmetics.LOGGER.warn("Recolour server sync failed, retrying in {}s: {}", backoff / 1000, e.toString());
            }
            backoff = Math.min(MAX_BACKOFF_MS, backoff * 2);
            status = "Couldn't reach the colour server; retrying.";
        }
    }

    /**
     * Marks the saved picks as the logged-in account's (the one the sync was for), starting them
     * empty if they were another's.
     */
    private static void claimPicks(Config config) {
        final String account = tokenAccount;
        if (account == null || account.equals(config.serverPicksAccount)) {
            return;
        }
        config.serverPicksAccount = account;
        config.serverCapes = new java.util.ArrayList<>();
        config.serverItemsAvailable = new java.util.ArrayList<>();
        Config.save();
    }

    /** Saves the capes the server lets us pick, and drops our pick if it's no longer one of them. */
    private static void updateAvailableCapes(java.util.List<RecolourApi.Cape> available) {
        final Config config = Config.get();
        claimPicks(config);
        if (available.equals(availableCapes())) {
            return;
        }
        final java.util.List<Config.ServerCape> saved = new java.util.ArrayList<>();
        boolean stillAllowed = false;
        for (RecolourApi.Cape cape : available) {
            final Config.ServerCape c = new Config.ServerCape();
            c.id = cape.id();
            c.name = cape.name();
            c.hash = cape.hash();
            c.fps = cape.fps();
            c.variantOf = cape.variantOf();
            c.recolourable = cape.recolourable();
            c.mask = cape.mask();
            c.swatch = cape.swatch() >= 0 ? String.format("#%06x", cape.swatch()) : null;
            c.smooth = cape.smooth();
            saved.add(c);
            stillAllowed |= cape.id().equals(config.serverCape);
        }
        config.serverCapes = saved;
        if (!stillAllowed && config.serverCape != null && !config.serverCape.isEmpty()) {
            config.serverCape = "";
        }
        Config.save();
    }

    private static java.util.List<String> ownItemIds() {
        final java.util.List<String> out = new java.util.ArrayList<>();
        for (RecolourApi.Item item : ownItems()) {
            out.add(item.id());
        }
        return out;
    }

    /** Saves the uploaded cosmetics the server lets us pick, and drops picks that are no longer among them. */
    private static void updateAvailableItems(java.util.List<RecolourApi.Item> available) {
        final Config config = Config.get();
        claimPicks(config);
        if (!config.extrasMigrated && pickOldExtras(available)) {
            return;
        }
        if (available.equals(availableItems())) {
            return;
        }
        final java.util.List<Config.ServerItem> saved = new java.util.ArrayList<>();
        final Set<String> ids = new HashSet<>();
        for (RecolourApi.Item item : available) {
            saved.add(Config.ServerItem.of(item));
            ids.add(item.id());
        }
        config.serverItemsAvailable = saved;
        if (config.serverItems != null) {
            config.serverItems = new java.util.ArrayList<>(config.serverItems);
            config.serverItems.retainAll(ids);
        }
        Config.save();
    }

    /**
     * The first time the server offers the bell collar or an ArkoShark as items, picks the ones you
     * wore before they were (their old switches), keeping what else you picked where the slot's
     * free. True if it did (and saved everything).
     */
    private static boolean pickOldExtras(java.util.List<RecolourApi.Item> available) {
        final Config config = Config.get();
        final Map<String, RecolourApi.Item> byId = new java.util.HashMap<>();
        for (RecolourApi.Item item : available) {
            byId.put(item.id(), item);
        }
        if (!byId.containsKey(BELL_COLLAR) && !byId.containsKey(ARKOSHARK) && !byId.containsKey(ARKOSHARK_TECH)) {
            return false; // An older server, or none of them is yours (yet).
        }
        final java.util.List<String> picks = new java.util.ArrayList<>();
        final Set<String> slots = new HashSet<>();
        final java.util.List<String> wanted = new java.util.ArrayList<>();
        if (config.bellCollar) {
            wanted.add(BELL_COLLAR);
        }
        if (config.arkoShark) {
            wanted.add(ARKOSHARK);
        }
        if (config.arkoSharkTech) {
            wanted.add(ARKOSHARK_TECH);
        }
        if (config.serverItems != null) {
            wanted.addAll(config.serverItems);
        }
        for (String id : wanted) {
            final RecolourApi.Item item = byId.get(id);
            if (item != null && !picks.contains(id) && slots.add(item.slot())) {
                picks.add(id);
            }
        }
        final java.util.List<Config.ServerItem> saved = new java.util.ArrayList<>();
        for (RecolourApi.Item item : available) {
            saved.add(Config.ServerItem.of(item));
        }
        config.serverItemsAvailable = saved;
        config.serverItems = picks;
        config.extrasMigrated = true;
        Config.save();
        ownDirty = true;
        return true;
    }

    // ---- colours.json ----

    private static Path file() {
        return Config.dir().resolve("colours.json");
    }

    private static Map<String, Integer> load() {
        final Path file = file();
        final Map<String, Integer> out = new TreeMap<>();
        try {
            if (Files.isRegularFile(file)) {
                try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                    final Map<String, String> read = GSON.fromJson(r, new TypeToken<LinkedHashMap<String, String>>() {}.getType());
                    if (read != null) {
                        for (Map.Entry<String, String> e : read.entrySet()) {
                            final Integer rgb = RecolourApi.parseHex(e.getValue());
                            if (rgb != null && out.size() < MAX_COLOURS) {
                                out.put(e.getKey(), rgb);
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            Clientmetics.LOGGER.warn("Couldn't read {}: {}", file, e.toString());
        }
        return Collections.unmodifiableMap(out);
    }

    private static void save(Map<String, Integer> colours) {
        final Map<String, String> out = new TreeMap<>();
        for (Map.Entry<String, Integer> e : colours.entrySet()) {
            out.put(e.getKey(), RecolourApi.hex(e.getValue()));
        }
        final Path file = file();
        try {
            Files.createDirectories(file.getParent());
            try (Writer w = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
                GSON.toJson(out, w);
            }
        } catch (Exception e) {
            Clientmetics.LOGGER.warn("Couldn't save {}: {}", file, e.toString());
        }
    }

}
