package com.ootruffle.clientmetics.net;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Gala Client's backend (a rebranded PolyPlus, so the same API as PolyPlus's): the public cosmetic
 * catalogue, signing in with a Mojang session proof, and your own owned and equipped cosmetics.
 * <ul>
 *     <li>{@code POST /account/login?server_id&username}: the server checks the session join with
 *     Mojang and answers {@code {"token"}}, a bearer token for the calls below and the websocket.</li>
 *     <li>{@code GET /cosmetics}: every public group, {@code {"cosmetics":[{id,type,name,variants:[{id,
 *     name,url,hash}]}]}}. Each variant is one cosmetic: its {@code url} is a zip (or a bare PNG for
 *     a cape) whose SHA-256 is {@code hash}.</li>
 *     <li>{@code GET /cosmetics/player}: {@code {"cosmetics":[groups owned],"equipped":{slot:id}}}.</li>
 *     <li>{@code PUT /cosmetics/player} with {@code {"equipped":{slot:id|null}}}: changes only the
 *     slots named.</li>
 * </ul>
 * Unlike PolyPlus, the installed mod list isn't reported.
 */
public final class GalaApi {

    public static final String BASE = System.getProperty("clientmetics.galaApi", "https://galaclient.com/api")
            .replaceAll("/+$", "");
    private static final Pattern HASH = Pattern.compile("[a-fA-F0-9]{64}");
    private static final int MAX_JSON_BYTES = 8 * 1024 * 1024;
    private static final SecureRandom RANDOM = new SecureRandom();

    private GalaApi() {}

    /** One cosmetic: a variant of a catalogue group. */
    public record Cosmetic(int id, String type, String name, String url, String hash) {}

    /** Your account's cosmetics: what you own (by id) and what's in each slot. */
    public record Wardrobe(Map<Integer, Cosmetic> owned, Map<String, Integer> equipped) {}

    /** Signs in with a Mojang session join; the token lasts two hours. */
    public static String signIn(String username) throws Exception {
        final StringBuilder serverId = new StringBuilder();
        final String letters = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ";
        for (int i = 0; i < 32; i++) {
            serverId.append(letters.charAt(RANDOM.nextInt(letters.length())));
        }
        SessionJoins.join(serverId.toString());
        final String query = "?server_id=" + encode(serverId.toString()) + "&username=" + encode(username)
                + "&client_version=" + encode("clientmetics-" + LunarSocket.MOD_VERSION)
                + "&minecraft_version=1.8.9&loader=fabric";
        final JsonObject reply = json("POST", "/account/login" + query, null, null);
        final String token = string(reply, "token");
        if (token == null || token.isBlank()) {
            throw new IOException("Gala returned no session token");
        }
        return token;
    }

    /** Every public cosmetic, by id. */
    public static Map<Integer, Cosmetic> catalogue() throws IOException {
        return cosmetics(json("GET", "/cosmetics", null, null));
    }

    public static Wardrobe wardrobe(String token) throws IOException {
        final JsonObject reply = json("GET", "/cosmetics/player", token, null);
        final Map<String, Integer> equipped = new LinkedHashMap<>();
        if (reply.get("equipped") instanceof JsonObject slots) {
            for (var entry : slots.entrySet()) {
                final Integer id = integer(entry.getValue());
                if (id != null) {
                    equipped.put(entry.getKey().toLowerCase(Locale.ROOT), id);
                }
            }
        }
        return new Wardrobe(cosmetics(reply), Collections.unmodifiableMap(equipped));
    }

    /** Puts a cosmetic in a slot, or empties it for null. */
    public static void equip(String token, String slot, Integer id) throws IOException {
        final JsonObject slots = new JsonObject();
        slots.addProperty(slot, id);
        final JsonObject body = new JsonObject();
        body.add("equipped", slots);
        request("PUT", BASE + "/cosmetics/player", token, body, MAX_JSON_BYTES);
    }

    /** Downloads a cosmetic's file and checks it against the catalogue's hash. */
    public static byte[] download(Cosmetic cosmetic, int maxBytes) throws IOException {
        if (cosmetic.url() == null || !cosmetic.url().startsWith("https://")) {
            throw new IOException("Gala cosmetic " + cosmetic.id() + " has no https download");
        }
        if (cosmetic.hash() == null || !HASH.matcher(cosmetic.hash()).matches()) {
            throw new IOException("Gala cosmetic " + cosmetic.id() + " has no usable hash");
        }
        final byte[] bytes = request("GET", cosmetic.url(), null, null, maxBytes);
        final String actual;
        try {
            actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
        if (!actual.equalsIgnoreCase(cosmetic.hash())) {
            throw new IOException("Gala cosmetic " + cosmetic.id() + " doesn't match its hash");
        }
        return bytes;
    }

    /** Flattens {@code {"cosmetics":[group]}} into its variants, by id. */
    private static Map<Integer, Cosmetic> cosmetics(JsonObject reply) {
        final Map<Integer, Cosmetic> out = new LinkedHashMap<>();
        if (!(reply.get("cosmetics") instanceof JsonArray groups)) {
            return out;
        }
        for (JsonElement element : groups) {
            if (!(element instanceof JsonObject group)) {
                continue;
            }
            final String type = lower(string(group, "type"));
            final String groupName = string(group, "name");
            final List<JsonObject> variants = new ArrayList<>();
            if (group.get("variants") instanceof JsonArray entries) {
                for (JsonElement entry : entries) {
                    if (entry instanceof JsonObject variant) {
                        variants.add(variant);
                    }
                }
            }
            for (JsonObject variant : variants) {
                final Integer id = integer(variant.get("id"));
                if (id == null || type == null) {
                    continue;
                }
                final String variantName = string(variant, "name");
                final String name = groupName == null ? variantName
                        : variants.size() > 1 && variantName != null && !variantName.equals(groupName)
                        ? groupName + " (" + variantName + ")" : groupName;
                out.put(id, new Cosmetic(id, type, name == null ? "Cosmetic " + id : name,
                        string(variant, "url"), string(variant, "hash")));
            }
        }
        return out;
    }

    static String string(JsonObject object, String key) {
        final JsonElement value = object.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                ? value.getAsString() : null;
    }

    static Integer integer(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            return null;
        }
        try {
            return value.getAsInt();
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String lower(String value) {
        return value == null ? null : value.toLowerCase(Locale.ROOT);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static JsonObject json(String method, String path, String token, JsonObject body) throws IOException {
        final byte[] data = request(method, BASE + path, token, body, MAX_JSON_BYTES);
        try {
            if (new JsonParser().parse(new String(data, StandardCharsets.UTF_8)) instanceof JsonObject object) {
                return object;
            }
        } catch (RuntimeException e) {
            throw new IOException("invalid Gala JSON", e);
        }
        throw new IOException("Gala JSON reply is not an object");
    }

    private static byte[] request(String method, String url, String token, JsonObject body, int maxBytes) throws IOException {
        final var request = (HttpURLConnection) URI.create(url).toURL().openConnection();
        // Downloads may sit behind a CDN redirect; signed-in calls never follow one with the token.
        request.setInstanceFollowRedirects(token == null);
        request.setConnectTimeout(10_000);
        request.setReadTimeout(30_000);
        request.setRequestMethod(method);
        request.setRequestProperty("User-Agent", LunarSocket.USER_AGENT);
        request.setRequestProperty("Accept", "application/json");
        try {
            if (token != null) {
                request.setRequestProperty("Authorization", "Bearer " + token);
            }
            if (body != null) {
                final byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
                request.setRequestProperty("Content-Type", "application/json");
                request.setDoOutput(true);
                request.setFixedLengthStreamingMode(bytes.length);
                try (var out = request.getOutputStream()) {
                    out.write(bytes);
                }
            } else if ("POST".equals(method)) {
                request.setDoOutput(true);
                request.setFixedLengthStreamingMode(0);
                request.getOutputStream().close();
            }
            final int status = request.getResponseCode();
            if (status / 100 != 2) {
                throw new IOException("Gala HTTP " + status + " for " + URI.create(url).getPath());
            }
            if (request.getContentLengthLong() > maxBytes) {
                throw new IOException("oversized Gala response");
            }
            try (InputStream in = request.getInputStream()) {
                final byte[] bytes = in.readNBytes(maxBytes + 1);
                if (bytes.length > maxBytes) {
                    throw new IOException("oversized Gala response");
                }
                return bytes;
            }
        } finally {
            request.disconnect();
        }
    }

    /** A UUID in the dashed form Gala's websocket uses, or null for anything else. */
    public static UUID parseUuid(String raw) {
        return VeloApi.parseUuid(raw);
    }
}
