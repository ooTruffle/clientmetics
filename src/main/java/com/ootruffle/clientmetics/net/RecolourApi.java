package com.ootruffle.clientmetics.net;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * The Clientmetics recolour server (see {@code server/} in the repository), separate from
 * ClientTag's:
 * <ul>
 *     <li>{@code POST /v1/login} { name, serverId } -> { token, expiresIn }, after a Mojang session join with serverId</li>
 *     <li>{@code POST /v1/sync} { colours?, lookup } -> { colours: { uuid: { key: "#rrggbb" } } };
 *     {@code colours}, when sent, replaces all of ours</li>
 *     <li>{@code POST /v1/leave} -> drops our presence right away</li>
 * </ul>
 * The server is {@value #DEFAULT_URL} unless {@code -Dclientmetics.server=<url>} says otherwise.
 * Blocking; worker threads only.
 */
public final class RecolourApi {

    public static final String DEFAULT_URL = "https://clientmetics.fluffykiwi.net";
    public static final String URL = stripSlash(System.getProperty("clientmetics.server", DEFAULT_URL));

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private static final Duration TIMEOUT = Duration.ofSeconds(15);
    private static final String LETTERS = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ";
    private static final SecureRandom RANDOM = new SecureRandom();

    /** The server no longer accepts our token: log in again. */
    public static final class Unauthorized extends IOException {
        Unauthorized() {
            super("token rejected");
        }
    }

    /** HTTP 429. */
    public static final class RateLimited extends IOException {
        RateLimited() {
            super("rate limited");
        }
    }

    public static final class Token {
        public final String value;
        public final long expiresAt;

        Token(String value, long expiresAt) {
            this.value = value;
            this.expiresAt = expiresAt;
        }
    }

    /** A cape uploaded to the server: fetched from {@code /v1/capes/<id>.png}, checked against its SHA-256. */
    /**
     * {@code variantOf}: the id of the cape this is a variant of (they share a wardrobe card), or null.
     * {@code recolourable}: players may pick its colours, synced under {@link #colourKey(int)}.
     * {@code mask}: the SHA-256 of its recolour mask (each colour in it a section), or null to
     * recolour the whole cape as one. {@code swatch}: the colour (RGB) of its icon on a wardrobe card
     * with variants, or -1 for the average of its outside. {@code smooth}: drawn with linear
     * filtering (blended between pixels) instead of sharp pixels, for soft or glowing art.
     */
    public record Cape(String id, String name, String hash, int fps, String variantOf, boolean recolourable, String mask,
                       int swatch, boolean smooth) {
        /** The RGB of a {@code #rrggbb} icon colour, or -1. */
        public static int swatchOf(String text) {
            return text != null && text.matches("#[0-9a-fA-F]{6}") ? Integer.parseInt(text.substring(1), 16) : -1;
        }

        /** The most sections a mask has (more colours in it are left alone). */
        public static final int MAX_SECTIONS = 8;

        /**
         * The key this section's colour is synced under (the whole cape's is section 0's). It goes
         * by the main cape, so its variants share their colours.
         */
        public String colourKey(int section) {
            final String base = "cmcape:" + (variantOf != null ? variantOf : id);
            return section == 0 ? base : base + "~" + section;
        }
    }

    /**
     * Another cosmetic uploaded to the server: a Blockbench model ({@code geo}), an OBJ ({@code obj}),
     * an elytra texture ({@code elytra}), a bell collar ({@code collar}: {@code files} bell, clasp,
     * strap and sound1..4) or the ArkoShark Plush ({@code plush}). Its files are SHA-256s, fetched
     * from {@code /v1/items/<sha256>}; {@code model}, {@code texture} (a collar's) and
     * {@code animation} may be null, and {@code files} holds every one by kind. Placement is in
     * pixels and degrees (OBJ only). {@code jingle}: whether the wearer's collar jingles.
     */
    public record Item(String id, String type, String name, String slot, String attach, String model, String texture,
                       String animation, float x, float y, float z, float pitch, float yaw, float roll, float scale,
                       Map<String, String> files, boolean jingle) {

        /** One of its files by kind (bell, sound1, ...), or null. */
        public String file(String kind) {
            return files == null ? null : files.get(kind);
        }

        /** Its key for colours (the bell collar's is the one it had before it was an item). */
        public String colourKey() {
            return "clientmetics:" + id;
        }
    }

    /** What a sync found out. */
    public static final class SyncResult {
        /** Players looked up -> their colours (RGB) by cosmetic key. */
        public final Map<UUID, Map<String, Integer>> colours = new HashMap<>();
        /** Players looked up -> the cape the server gives them. */
        public final Map<UUID, Cape> capes = new HashMap<>();
        /** The cape the server gives us, or null. */
        public Cape ownCape;
        /** The capes we may pick, or null if the server didn't say. */
        public java.util.List<Cape> available;
        /** Players looked up -> the other uploaded cosmetics they wear. */
        public final Map<UUID, java.util.List<Item>> items = new HashMap<>();
        /** The uploaded cosmetics we may pick, or null if the server didn't say (an older server). */
        public java.util.List<Item> availableItems;
    }

    private RecolourApi() {}

    /** Joins Mojang's session server (through {@link SessionJoins}) and logs in with it. */
    public static Token login(String name) throws Exception {
        final String serverId = serverId();
        SessionJoins.join(serverId);
        final JsonObject body = new JsonObject();
        body.addProperty("name", name);
        body.addProperty("serverId", serverId);
        final JsonObject response = post("/v1/login", null, body);
        final JsonElement token = response.get("token");
        if (token == null || !token.isJsonPrimitive()) {
            throw new IOException("recolour server sent no token");
        }
        final JsonElement expiresIn = response.get("expiresIn");
        final long ttl = expiresIn != null && expiresIn.isJsonPrimitive() ? expiresIn.getAsLong() * 1000 : 3_600_000L;
        return new Token(token.getAsString(), System.currentTimeMillis() + ttl);
    }

    /**
     * Refreshes our presence, replaces our colours if {@code colours} isn't null and, if
     * {@code sendCape}, our cape, items and whether our collar jingles, and returns the colours,
     * capes and items of the Clientmetics users among {@code lookup}, and what we may pick.
     */
    public static SyncResult sync(Token token, Map<String, Integer> colours,
                                  boolean sendCape, String ownCape, Collection<String> ownItems, boolean jingle,
                                  Collection<UUID> lookup) throws IOException {
        final JsonObject body = new JsonObject();
        if (sendCape) {
            final JsonArray picked = new JsonArray();
            if (ownItems != null) {
                ownItems.forEach(id -> picked.add(new JsonPrimitive(id)));
            }
            body.add("items", picked);
            body.addProperty("jingle", jingle);
            if (ownCape == null || ownCape.isEmpty()) {
                body.add("cape", com.google.gson.JsonNull.INSTANCE);
            } else {
                body.addProperty("cape", ownCape);
            }
        }
        if (colours != null) {
            final JsonObject own = new JsonObject();
            for (Map.Entry<String, Integer> e : colours.entrySet()) {
                own.addProperty(e.getKey(), hex(e.getValue()));
            }
            body.add("colours", own);
        }
        final JsonArray lookupArray = new JsonArray();
        // add(JsonPrimitive), not add(String): 1.8.9 ships Gson 2.2.4.
        lookup.forEach(uuid -> lookupArray.add(new JsonPrimitive(uuid.toString())));
        body.add("lookup", lookupArray);

        final JsonObject response = post("/v1/sync", token, body);
        final SyncResult result = new SyncResult();
        final JsonElement capes = response.get("capes");
        if (capes != null && capes.isJsonObject()) {
            for (Map.Entry<String, JsonElement> player : capes.getAsJsonObject().entrySet()) {
                final UUID uuid = parseUuid(player.getKey());
                final Cape cape = parseCape(player.getValue());
                if (uuid != null && cape != null) {
                    result.capes.put(uuid, cape);
                }
            }
        }
        result.ownCape = parseCape(response.get("cape"));
        final JsonElement available = response.get("available");
        if (available != null && available.isJsonArray()) {
            result.available = new java.util.ArrayList<>();
            for (JsonElement entry : available.getAsJsonArray()) {
                final Cape parsed = parseCape(entry);
                if (parsed != null) {
                    result.available.add(parsed);
                }
            }
        }
        final JsonElement items = response.get("items");
        if (items != null && items.isJsonObject()) {
            for (Map.Entry<String, JsonElement> player : items.getAsJsonObject().entrySet()) {
                final UUID uuid = parseUuid(player.getKey());
                final java.util.List<Item> playerItems = parseItems(player.getValue());
                if (uuid != null && playerItems != null && !playerItems.isEmpty()) {
                    result.items.put(uuid, playerItems);
                }
            }
        }
        result.availableItems = parseItems(response.get("availableItems"));
        final Map<UUID, Map<String, Integer>> out = result.colours;
        final JsonElement all = response.get("colours");
        if (all == null || !all.isJsonObject()) {
            return result;
        }
        for (Map.Entry<String, JsonElement> player : all.getAsJsonObject().entrySet()) {
            final UUID uuid = parseUuid(player.getKey());
            if (uuid == null || !player.getValue().isJsonObject()) {
                continue;
            }
            final Map<String, Integer> map = new HashMap<>();
            for (Map.Entry<String, JsonElement> e : player.getValue().getAsJsonObject().entrySet()) {
                final Integer rgb = e.getValue().isJsonPrimitive() ? parseHex(e.getValue().getAsString()) : null;
                if (rgb != null) {
                    map.put(e.getKey(), rgb);
                }
            }
            if (!map.isEmpty()) {
                out.put(uuid, map);
            }
        }
        return result;
    }

    public static void leave(Token token) throws IOException {
        post("/v1/leave", token, new JsonObject());
    }

    public static String hex(int rgb) {
        return String.format("#%06x", rgb & 0xFFFFFF);
    }

    /** {@code #rrggbb} to RGB, or null. */
    public static Integer parseHex(String text) {
        if (text == null || text.length() != 7 || text.charAt(0) != '#') {
            return null;
        }
        try {
            return Integer.parseInt(text.substring(1), 16);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Cape parseCape(JsonElement element) {
        if (element == null || !element.isJsonObject()) {
            return null;
        }
        final JsonObject cape = element.getAsJsonObject();
        final JsonElement id = cape.get("id");
        final JsonElement hash = cape.get("hash");
        final JsonElement fps = cape.get("fps");
        final JsonElement name = cape.get("name");
        if (id == null || !id.isJsonPrimitive() || hash == null || !hash.isJsonPrimitive()) {
            return null;
        }
        final String idText = id.getAsString();
        final String hashText = hash.getAsString();
        if (!idText.matches("[a-z0-9_-]{1,32}") || !hashText.matches("[0-9a-f]{64}")) {
            return null;
        }
        int rate = 10;
        try {
            rate = fps != null && fps.isJsonPrimitive() ? fps.getAsInt() : 10;
        } catch (NumberFormatException e) {
            // Keep the default.
        }
        final String nameText = name != null && name.isJsonPrimitive() && !name.getAsString().isBlank()
                ? name.getAsString() : idText;
        final JsonElement variantOf = cape.get("variantOf");
        final String main = variantOf != null && variantOf.isJsonPrimitive() && variantOf.getAsString().matches("[a-z0-9_-]{1,32}")
                ? variantOf.getAsString() : null;
        final JsonElement recolourable = cape.get("recolourable");
        final JsonElement mask = cape.get("mask");
        final JsonElement swatch = cape.get("swatch");
        final JsonElement smooth = cape.get("smooth");
        return new Cape(idText, nameText.length() > 48 ? nameText.substring(0, 48) : nameText, hashText,
                Math.max(1, Math.min(60, rate)), main,
                recolourable != null && recolourable.isJsonPrimitive() && recolourable.getAsBoolean(),
                mask != null && mask.isJsonPrimitive() && mask.getAsString().matches("[0-9a-f]{64}") ? mask.getAsString() : null,
                swatch != null && swatch.isJsonPrimitive() ? Cape.swatchOf(swatch.getAsString()) : -1,
                smooth != null && smooth.isJsonPrimitive() && smooth.getAsBoolean());
    }

    private static final java.util.Set<String> ITEM_TYPES = java.util.Set.of("geo", "obj", "elytra", "collar", "plush");

    /** A JSON array of items, as the sync's {@code availableItems} (for the dev autotest). */
    public static java.util.List<Item> parseItemList(String json) {
        final java.util.List<Item> out = parseItems(new JsonParser().parse(json));
        return out == null ? java.util.Collections.emptyList() : out;
    }

    private static java.util.List<Item> parseItems(JsonElement element) {
        if (element == null || !element.isJsonArray()) {
            return null;
        }
        final java.util.List<Item> out = new java.util.ArrayList<>();
        for (JsonElement entry : element.getAsJsonArray()) {
            final Item item = parseItem(entry);
            if (item != null) {
                out.add(item);
            }
        }
        return out;
    }

    private static Item parseItem(JsonElement element) {
        if (element == null || !element.isJsonObject()) {
            return null;
        }
        final JsonObject o = element.getAsJsonObject();
        final String id = string(o, "id");
        final String type = string(o, "type");
        final String texture = hash(o, "texture");
        if (id == null || !id.matches("[a-z0-9_-]{1,32}") || !ITEM_TYPES.contains(type)) {
            return null;
        }
        final Map<String, String> files = new java.util.TreeMap<>();
        final JsonElement f = o.get("files");
        if (f != null && f.isJsonObject()) {
            for (Map.Entry<String, JsonElement> e : f.getAsJsonObject().entrySet()) {
                final String hash = hash(f.getAsJsonObject(), e.getKey());
                if (hash != null && e.getKey().matches("[a-z0-9]{1,16}")) {
                    files.put(e.getKey(), hash);
                }
            }
        }
        final String model = hash(o, "model");
        final boolean complete = switch (type) {
            case "geo", "obj" -> model != null && texture != null;
            case "collar" -> files.containsKey("bell") && files.containsKey("clasp") && files.containsKey("strap");
            default -> texture != null;
        };
        if (!complete) {
            return null;
        }
        final JsonElement jingle = o.get("jingle");
        String name = string(o, "name");
        name = name == null || name.isBlank() ? id : name.length() > 48 ? name.substring(0, 48) : name;
        final String slot = string(o, "slot");
        final String attach = string(o, "attach");
        final float[] offset = vector(o, "offset", 64);
        final float[] rotation = vector(o, "rotation", 360);
        float scale = 1;
        try {
            final JsonElement s = o.get("scale");
            scale = s != null && s.isJsonPrimitive() ? Math.max(0.05F, Math.min(16, s.getAsFloat())) : 1;
        } catch (NumberFormatException e) {
            // Keep 1.
        }
        return new Item(id, type, name, slot == null || !slot.matches("[a-z_]{1,24}") ? "other" : slot,
                attach == null ? "" : attach, model, texture, hash(o, "animation"),
                offset[0], offset[1], offset[2], rotation[0], rotation[1], rotation[2], scale,
                java.util.Collections.unmodifiableMap(files),
                jingle == null || !jingle.isJsonPrimitive() || jingle.getAsBoolean());
    }

    private static String string(JsonObject o, String key) {
        final JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : null;
    }

    private static String hash(JsonObject o, String key) {
        final String text = string(o, key);
        return text != null && text.matches("[0-9a-f]{64}") ? text : null;
    }

    private static float[] vector(JsonObject o, String key, float limit) {
        final float[] out = new float[3];
        final JsonElement e = o.get(key);
        if (e != null && e.isJsonArray() && e.getAsJsonArray().size() == 3) {
            for (int i = 0; i < 3; i++) {
                try {
                    final float v = e.getAsJsonArray().get(i).getAsFloat();
                    out[i] = Float.isFinite(v) ? Math.max(-limit, Math.min(limit, v)) : 0;
                } catch (RuntimeException ex) {
                    out[i] = 0;
                }
            }
        }
        return out;
    }

    /** Downloads one file of an uploaded cosmetic, by its SHA-256. */
    public static byte[] itemFile(String hash) throws IOException {
        return get("/v1/items/" + hash);
    }

    /** Downloads an uploaded cape's PNG. */
    public static byte[] capePng(String id) throws IOException {
        return get("/v1/capes/" + id + ".png");
    }

    /** A cape's recolour mask, from {@code /v1/capes/<id>.mask.png}. */
    public static byte[] capeMaskPng(String id) throws IOException {
        return get("/v1/capes/" + id + ".mask.png");
    }

    /** The server's own cosmetic files: name -> SHA-256. */
    public static Map<String, String> assetManifest() throws IOException {
        final JsonElement json = new JsonParser().parse(new String(get("/v1/assets"), java.nio.charset.StandardCharsets.UTF_8));
        final JsonElement files = json.isJsonObject() ? json.getAsJsonObject().get("files") : null;
        final Map<String, String> out = new HashMap<>();
        if (files != null && files.isJsonObject()) {
            for (Map.Entry<String, JsonElement> e : files.getAsJsonObject().entrySet()) {
                if (e.getValue().isJsonPrimitive()) {
                    out.put(e.getKey(), e.getValue().getAsString());
                }
            }
        }
        return out;
    }

    /** Downloads one of the server's own cosmetic files. */
    public static byte[] asset(String name) throws IOException {
        return get("/v1/assets/" + name);
    }

    private static byte[] get(String path) throws IOException {
        final HttpRequest request = HttpRequest.newBuilder(URI.create(URL + path))
                .timeout(TIMEOUT)
                .header("User-Agent", LunarSocket.USER_AGENT)
                .GET()
                .build();
        final HttpResponse<byte[]> response;
        try {
            response = HTTP.send(request, HttpResponse.BodyHandlers.ofByteArray());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", e);
        }
        if (response.statusCode() != 200) {
            throw new IOException(path + " returned HTTP " + response.statusCode());
        }
        return response.body();
    }

    private static UUID parseUuid(String text) {
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static JsonObject post(String path, Token token, JsonObject body) throws IOException {
        final HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(URL + path))
                .timeout(TIMEOUT)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .header("User-Agent", LunarSocket.USER_AGENT)
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()));
        if (token != null) {
            request.header("Authorization", "Bearer " + token.value);
        }
        final HttpResponse<String> response;
        try {
            response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", e);
        }
        if (response.statusCode() == 401) {
            throw new Unauthorized();
        }
        if (response.statusCode() == 429) {
            throw new RateLimited();
        }
        if (response.statusCode() / 100 != 2) {
            throw new IOException(path + " returned HTTP " + response.statusCode());
        }
        final String text = response.body();
        if (text == null || text.isEmpty()) {
            return new JsonObject();
        }
        final JsonElement json = new JsonParser().parse(text);
        return json.isJsonObject() ? json.getAsJsonObject() : new JsonObject();
    }

    private static String serverId() {
        final StringBuilder sb = new StringBuilder(32);
        for (int i = 0; i < 32; i++) {
            sb.append(LETTERS.charAt(RANDOM.nextInt(LETTERS.length())));
        }
        return sb.toString();
    }

    private static String stripSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

}
