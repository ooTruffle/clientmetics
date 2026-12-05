package com.ootruffle.clientmetics.net;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Aurora's public cosmetics lookup and authenticated cape settings. */
public final class AuroraApi {

    public static final int BATCH_SIZE = 200;
    private static final String BASE = System.getProperty("clientmetics.auroraApi", "https://auroraclient.gg")
            .replaceAll("/+$", "");
    private static final Pattern CAPE_ID = Pattern.compile("[a-z0-9_.-]{1,64}");
    private static final Pattern SHA256 = Pattern.compile("[a-f0-9]{64}");
    private static final List<String> OTHER_SLOTS = List.of("hat", "wings", "trail", "chatTag",
            "killEffect", "maceEffect", "hitEffect", "pet", "emote");

    private AuroraApi() {}

    public static Map<UUID, String> capes(Set<UUID> players) throws IOException {
        if (players.isEmpty() || players.size() > BATCH_SIZE) {
            throw new IllegalArgumentException("invalid Aurora lookup batch size");
        }
        final JsonObject outfits = outfits(players, null);
        final Map<UUID, String> capes = new HashMap<>();
        for (var entry : outfits.entrySet()) {
            final UUID uuid = VeloApi.parseUuid(entry.getKey());
            if (uuid == null || !players.contains(uuid) || !(entry.getValue() instanceof JsonObject outfit)) {
                continue;
            }
            final String cape = capeId(string(outfit, "cape"));
            if (cape != null) {
                capes.put(uuid, cape);
            }
        }
        return capes;
    }

    private static JsonObject outfits(Set<UUID> players, String token) throws IOException {
        final String uuids = players.stream().map(UUID::toString).collect(Collectors.joining(","));
        if (json("/api/cosmetics?uuids=" + uuids, token, null).get("players") instanceof JsonObject outfits) {
            return outfits;
        }
        throw new IOException("Aurora lookup has no players object");
    }

    public record Cape(String id, String label, boolean drawable) {}

    public record Wardrobe(Map<String, Cape> capes, String equipped) {}

    public static Account signIn(UUID uuid, String username) throws Exception {
        final String serverId = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1")
                .digest(UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8)));
        SessionJoins.join(serverId);
        final JsonObject proof = new JsonObject();
        proof.addProperty("username", username);
        proof.addProperty("serverId", serverId);
        final JsonObject reply = json("/api/auth", null, proof);
        final String token = string(reply, "token");
        if (!uuid.equals(VeloApi.parseUuid(string(reply, "uuid"))) || token == null || token.isBlank()) {
            throw new IOException("Aurora returned an invalid session");
        }
        return new Account(uuid, token);
    }

    public static final class Account {
        private final UUID uuid;
        private final String token;

        private Account(UUID uuid, String token) {
            this.uuid = uuid;
            this.token = token;
        }

        public Wardrobe wardrobe() throws IOException {
            final JsonObject outfit = ownOutfit();
            final JsonObject manifest = json("/api/cosmetics/manifest?uuid=" + uuid.toString().replace("-", ""), token, null);
            return wardrobe(outfit, manifest, catalogue());
        }

        public Wardrobe toggle(String id, String expectedEquipped) throws IOException {
            final JsonObject outfit = ownOutfit();
            final JsonObject manifest = json("/api/cosmetics/manifest?uuid=" + uuid.toString().replace("-", ""), token, null);
            final JsonObject catalogue = catalogue();
            final Wardrobe current = wardrobe(outfit, manifest, catalogue);
            if (!Objects.equals(expectedEquipped, current.equipped())) {
                throw new IOException("Your Aurora outfit changed. Refresh it and try again.");
            }
            if (!current.capes().containsKey(id)) {
                throw new IOException("That cape is no longer available on your Aurora account");
            }
            final String next = id.equals(current.equipped()) ? null : id;
            final JsonObject change = new JsonObject();
            change.addProperty("token", token);
            change.addProperty("cape", next == null ? "-none-" : next);
            change.addProperty("capeUrl", "");
            // Aurora's write can carry the whole outfit. Preserve every other saved slot.
            for (String slot : OTHER_SLOTS) {
                final String value = string(outfit, slot);
                if (value != null) {
                    change.addProperty(slot, value);
                }
            }
            request("/api/cosmetics/set", 2 * 1024 * 1024, null, change);
            final Wardrobe saved = wardrobe(ownOutfit(), manifest, catalogue);
            if (!Objects.equals(next, saved.equipped())) {
                throw new IOException("Aurora has not confirmed the cape change. Refresh to check your outfit.");
            }
            return saved;
        }

        private JsonObject ownOutfit() throws IOException {
            for (var entry : outfits(Set.of(uuid), token).entrySet()) {
                if (uuid.equals(VeloApi.parseUuid(entry.getKey())) && entry.getValue() instanceof JsonObject outfit) {
                    return outfit;
                }
            }
            return new JsonObject();
        }

        private Wardrobe wardrobe(JsonObject outfit, JsonObject manifest, JsonObject catalogue) {
            final Set<String> owned = new HashSet<>();
            if (manifest.get("owned") instanceof JsonArray entries) {
                for (var entry : entries) {
                    if (entry.isJsonPrimitive() && entry.getAsJsonPrimitive().isString()) {
                        owned.add(entry.getAsString());
                    }
                }
            }
            final String equipped = capeId(string(outfit, "cape"));
            final Map<String, Cape> capes = new LinkedHashMap<>();
            for (String group : List.of("capes", "capesFx")) {
                if (!(catalogue.get(group) instanceof JsonArray entries)) {
                    continue;
                }
                for (var entry : entries) {
                    if (!(entry instanceof JsonObject cape)) {
                        continue;
                    }
                    final String id = capeId(string(cape, "id"));
                    if (id == null) {
                        continue;
                    }
                    final boolean available = owned.contains("cape:" + id) || "aurora".equals(id);
                    if (!id.equals(equipped) && (!available || blocked(manifest, "disabled", id))) {
                        continue;
                    }
                    final String name = string(cape, "label");
                    capes.putIfAbsent(id, new Cape(id, name == null ? id : name, string(cape, "pack") != null));
                }
            }
            if (equipped != null) {
                capes.putIfAbsent(equipped, new Cape(equipped, "Equipped cape", false));
            }
            return new Wardrobe(Collections.unmodifiableMap(capes), equipped);
        }
    }

    private static boolean blocked(JsonObject manifest, String key, String id) {
        if (manifest.get(key) instanceof JsonObject byCategory && byCategory.get("cape") instanceof JsonArray capes) {
            for (var cape : capes) {
                if (cape.isJsonPrimitive() && id.equals(cape.getAsString())) {
                    return true;
                }
            }
        }
        return false;
    }

    public static String capeId(String name) {
        if (name == null || name.isBlank() || name.length() > 64 || "-none-".equals(name)) {
            return null;
        }
        final String id = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_.-]", "_");
        return CAPE_ID.matcher(id).matches() ? id : null;
    }

    public static JsonObject catalogue() throws IOException {
        final JsonObject reply = json("/api/cosmetics/content");
        if (reply.get("content") instanceof JsonObject content) {
            return content;
        }
        throw new IOException("Aurora catalogue has no content object");
    }

    public static byte[] capePack(String sha) throws IOException {
        if (!SHA256.matcher(sha).matches()) {
            throw new IOException("invalid Aurora cape pack digest");
        }
        return request("/cosmetics/u/capepack-" + sha + ".zip", 16 * 1024 * 1024, null, null);
    }

    public static String string(JsonObject object, String key) {
        final var value = object.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                ? value.getAsString() : null;
    }

    private static JsonObject json(String path) throws IOException {
        return json(path, null, null);
    }

    private static JsonObject json(String path, String token, JsonObject body) throws IOException {
        final byte[] data = request(path, 2 * 1024 * 1024, token, body);
        try {
            final var reply = new JsonParser().parse(new String(data, StandardCharsets.UTF_8));
            if (reply instanceof JsonObject object) {
                return object;
            }
        } catch (RuntimeException e) {
            throw new IOException("invalid Aurora JSON", e);
        }
        throw new IOException("Aurora JSON reply is not an object");
    }

    private static byte[] request(String path, int maxBytes, String token, JsonObject body) throws IOException {
        final var request = (HttpURLConnection) URI.create(BASE + path).toURL().openConnection();
        request.setInstanceFollowRedirects(false);
        request.setConnectTimeout(5_000);
        request.setReadTimeout(10_000);
        request.setRequestProperty("User-Agent", LunarSocket.USER_AGENT);
        try {
            if (token != null) {
                request.setRequestProperty("Authorization", "Bearer " + token);
            }
            if (body != null) {
                final byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
                request.setRequestMethod("POST");
                request.setRequestProperty("Content-Type", "application/json");
                request.setDoOutput(true);
                request.setFixedLengthStreamingMode(bytes.length);
                try (var out = request.getOutputStream()) {
                    out.write(bytes);
                }
            }
            final int status = request.getResponseCode();
            if (status / 100 != 2) {
                throw new IOException("Aurora HTTP " + status);
            }
            try (InputStream in = request.getInputStream()) {
                final byte[] bytes = in.readNBytes(maxBytes + 1);
                if (bytes.length > maxBytes) {
                    throw new IOException("oversized Aurora response");
                }
                return bytes;
            }
        } finally {
            request.disconnect();
        }
    }
}
