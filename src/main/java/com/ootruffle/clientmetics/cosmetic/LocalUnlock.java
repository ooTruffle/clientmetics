package com.ootruffle.clientmetics.cosmetic;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ootruffle.clientmetics.Clientmetics;
import com.ootruffle.clientmetics.Config;
import com.ootruffle.clientmetics.net.ProtoMessage;
import com.ootruffle.clientmetics.platform.Game;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Local unlock mode, turned on with the JVM launch argument {@code -Dclientmetics.unlockAll=true}.
 *
 * <p>While it is on, the wardrobe offers every cosmetic in each supported catalogue (Lunar, Dawn,
 * Essential and LabyMod). Anything equipped this way is drawn on this client only. Lunar, Dawn
 * and Essential can use the account outfit as a starting point. LabyMod uses the public catalogue
 * and saves selections locally.
 *
 * <p>The outfit picked here overrides what the services push for your own player. It is saved per
 * Minecraft account in {@code config/clientmetics/local-unlock.json} after every change, so it is
 * back the next time the game starts.
 */
public final class LocalUnlock {

    public static final String PROPERTY = "clientmetics.unlockAll";
    public static final boolean ENABLED = Boolean.getBoolean(PROPERTY);

    /** Appended to wardrobe messages so it's clear nothing was synced. */
    static final String NOTE = " (local only, not synced)";

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor(r -> {
        final Thread t = new Thread(r, "Clientmetics-LocalUnlock");
        t.setDaemon(true);
        return t;
    });

    /** One account's local outfits; null fields mean "nothing picked here for that client yet". */
    private static final class Own {
        List<byte[]> lunarRaw;
        List<EquippedCosmetic> lunar;
        Map<String, String> dawnSlots;
        DawnCosmeticSnapshot dawn;
        EssentialSnapshot essential;
        List<Integer> laby;
    }

    static {
        // Finish a save still queued when the game closes.
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            WRITER.shutdown();
            try {
                WRITER.awaitTermination(3, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }, "Clientmetics-LocalUnlock-Flush"));
    }

    /** Guarded by the class lock; loaded from disk on first use. */
    private static Map<UUID, Own> accounts;

    private LocalUnlock() {}

    // ---- Lunar ----

    /** The raw cosmetics last picked here for {@code self}, or null. */
    static synchronized List<byte[]> lunarRaw(UUID self) {
        final Own own = own(self, false);
        return own == null ? null : own.lunarRaw;
    }

    static void setLunar(UUID self, List<byte[]> raw) {
        if (self == null) {
            return;
        }
        synchronized (LocalUnlock.class) {
            final Own own = own(self, true);
            own.lunarRaw = Collections.unmodifiableList(new ArrayList<>(raw));
            own.lunar = decodeLunar(own.lunarRaw);
        }
        save();
    }

    /** The locally picked Lunar outfit if {@code uuid} is you, else null. */
    static synchronized List<EquippedCosmetic> lunar(UUID uuid) {
        final Own own = isSelf(uuid) ? own(uuid, false) : null;
        return own == null ? null : own.lunar;
    }

    // ---- Dawn ----

    /** The slots (slot to slug) last picked here for {@code self}, or null. */
    static synchronized Map<String, String> dawnSlots(UUID self) {
        final Own own = own(self, false);
        return own == null ? null : own.dawnSlots;
    }

    static void setDawn(UUID self, Map<String, String> slots) {
        if (self == null) {
            return;
        }
        synchronized (LocalUnlock.class) {
            final Own own = own(self, true);
            own.dawnSlots = Collections.unmodifiableMap(new LinkedHashMap<>(slots));
            own.dawn = DawnAccount.snapshotOf(self, own.dawnSlots);
        }
        save();
    }

    static synchronized DawnCosmeticSnapshot dawn(UUID uuid) {
        final Own own = isSelf(uuid) ? own(uuid, false) : null;
        return own == null ? null : own.dawn;
    }

    // ---- Essential ----

    static void setEssential(EssentialSnapshot snapshot) {
        if (snapshot == null || snapshot.player == null) {
            return;
        }
        synchronized (LocalUnlock.class) {
            own(snapshot.player, true).essential = snapshot;
        }
        save();
    }

    static synchronized EssentialSnapshot essential(UUID uuid) {
        final Own own = isSelf(uuid) ? own(uuid, false) : null;
        return own == null ? null : own.essential;
    }

    // ---- LabyMod ----

    public static synchronized List<Integer> laby() {
        final Own own = own(accountId(), false);
        return own == null ? null : own.laby;
    }

    public static synchronized void toggleLaby(int id) {
        if (!ENABLED || id < 0) {
            return;
        }
        final Own own = own(accountId(), true);
        if (own == null) {
            return;
        }
        final List<Integer> equipped = own.laby == null ? new ArrayList<>() : new ArrayList<>(own.laby);
        if (!equipped.remove(Integer.valueOf(id))) {
            equipped.add(id);
        }
        own.laby = List.copyOf(equipped);
        save();
    }

    /** The local outfit's owner, including the vanilla profile ID for an offline session. */
    static UUID accountId() {
        if (!ENABLED) {
            return null;
        }
        final Game game = Game.get();
        final UUID account = game.sessionId();
        if (account != null) {
            return account;
        }
        final String name = game.sessionName();
        return name == null || name.isBlank() ? null
                : UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
    }

    // ---- Storage ----

    private static boolean isSelf(UUID uuid) {
        return uuid != null && uuid.equals(accountId());
    }

    /** Caller holds the class lock. */
    private static Own own(UUID uuid, boolean create) {
        if (!ENABLED || uuid == null) {
            return null;
        }
        if (accounts == null) {
            accounts = load();
        }
        Own own = accounts.get(uuid);
        if (own == null && create) {
            own = new Own();
            accounts.put(uuid, own);
        }
        return own;
    }

    private static Path file() {
        return Config.dir().resolve("local-unlock.json");
    }

    private static List<EquippedCosmetic> decodeLunar(List<byte[]> raw) {
        final List<EquippedCosmetic> out = new ArrayList<>();
        for (byte[] r : raw) {
            out.add(EquippedCosmetic.decode(ProtoMessage.parse(r)));
        }
        return Collections.unmodifiableList(out);
    }

    private static Map<UUID, Own> load() {
        final Map<UUID, Own> out = new LinkedHashMap<>();
        final Path file = file();
        if (!Files.isRegularFile(file)) {
            return out;
        }
        try {
            final JsonObject root = new JsonParser().parse(new String(Files.readAllBytes(file), StandardCharsets.UTF_8)).getAsJsonObject();
            for (Map.Entry<String, JsonElement> account : root.entrySet()) {
                try {
                    final UUID uuid = UUID.fromString(account.getKey());
                    final JsonObject json = account.getValue().getAsJsonObject();
                    final Own own = new Own();
                    if (json.has("lunar")) {
                        final List<byte[]> raw = new ArrayList<>();
                        for (JsonElement e : json.getAsJsonArray("lunar")) {
                            raw.add(Base64.getDecoder().decode(e.getAsString()));
                        }
                        own.lunarRaw = Collections.unmodifiableList(raw);
                        own.lunar = decodeLunar(raw);
                    }
                    if (json.has("dawn")) {
                        own.dawnSlots = Collections.unmodifiableMap(strings(json.getAsJsonObject("dawn")));
                        own.dawn = DawnAccount.snapshotOf(uuid, own.dawnSlots);
                    }
                    if (json.has("essential")) {
                        final JsonObject essential = json.getAsJsonObject("essential");
                        final Map<String, JsonArray> settings = new LinkedHashMap<>();
                        if (essential.has("settings")) {
                            for (Map.Entry<String, JsonElement> s : essential.getAsJsonObject("settings").entrySet()) {
                                settings.put(s.getKey(), s.getValue().getAsJsonArray());
                            }
                        }
                        own.essential = new EssentialSnapshot(uuid,
                                essential.has("equipped") ? strings(essential.getAsJsonObject("equipped")) : new LinkedHashMap<>(),
                                settings);
                    }
                    if (json.get("laby") instanceof JsonArray laby) {
                        final List<Integer> equipped = new ArrayList<>();
                        for (JsonElement item : laby) {
                            if (item.isJsonPrimitive() && item.getAsJsonPrimitive().isNumber()) {
                                final int id = item.getAsInt();
                                if (id >= 0 && !equipped.contains(id)) {
                                    equipped.add(id);
                                }
                            }
                        }
                        own.laby = List.copyOf(equipped);
                    }
                    out.put(uuid, own);
                } catch (RuntimeException e) {
                    Clientmetics.LOGGER.warn("Skipping a broken local unlock outfit ({}): {}", account.getKey(), e.toString());
                }
            }
        } catch (IOException | RuntimeException e) {
            Clientmetics.LOGGER.warn("Couldn't read {}: {}", file, e.toString());
        }
        return out;
    }

    private static Map<String, String> strings(JsonObject json) {
        final Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> e : json.entrySet()) {
            out.put(e.getKey(), e.getValue().getAsString());
        }
        return out;
    }

    /** Writes every account's local outfits, off the calling thread. */
    private static void save() {
        final JsonObject root = new JsonObject();
        synchronized (LocalUnlock.class) {
            if (accounts == null) {
                return;
            }
            for (Map.Entry<UUID, Own> account : accounts.entrySet()) {
                final Own own = account.getValue();
                final JsonObject json = new JsonObject();
                if (own.lunarRaw != null) {
                    final JsonArray lunar = new JsonArray();
                    for (byte[] raw : own.lunarRaw) {
                        lunar.add(new com.google.gson.JsonPrimitive(Base64.getEncoder().encodeToString(raw)));
                    }
                    json.add("lunar", lunar);
                }
                if (own.dawnSlots != null) {
                    json.add("dawn", GSON.toJsonTree(own.dawnSlots));
                }
                if (own.essential != null) {
                    final JsonObject essential = new JsonObject();
                    essential.add("equipped", GSON.toJsonTree(own.essential.equipped));
                    final JsonObject settings = new JsonObject();
                    for (Map.Entry<String, JsonArray> s : own.essential.settings.entrySet()) {
                        settings.add(s.getKey(), s.getValue());
                    }
                    essential.add("settings", settings);
                    json.add("essential", essential);
                }
                if (own.laby != null) {
                    json.add("laby", GSON.toJsonTree(own.laby));
                }
                root.add(account.getKey().toString(), json);
            }
        }
        final String text = GSON.toJson(root);
        WRITER.execute(() -> {
            final Path file = file();
            try {
                Files.createDirectories(file.getParent());
                final Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
                Files.write(tmp, text.getBytes(StandardCharsets.UTF_8));
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException e) {
                Clientmetics.LOGGER.warn("Couldn't save {}: {}", file, e.toString());
            }
        });
    }

}
