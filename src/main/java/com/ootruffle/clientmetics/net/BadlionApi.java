package com.ootruffle.clientmetics.net;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ootruffle.clientmetics.Clientmetics;
import com.ootruffle.clientmetics.compat.ClientTagCompat;
import com.ootruffle.clientmetics.cosmetic.BadlionCosmetic;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * Badlion's cosmetic lookup. The native client talks gRPC to {@code launchermessenger.badlion.net};
 * the RPC is {@code cosmetics.CosmeticsService/HasCosmeticBulk} and both request and response wrap a
 * JSON string in protobuf field 1:
 *
 * <pre>
 * request:  gRPC frame { protobuf 1: string({"uuids":["…"]}) }
 * response: gRPC frame { protobuf 1: string({"d":[{"d":[{"i":1438,"t":"CAPE","o":{}}]}]}) }
 * </pre>
 *
 * Other paths (including {@code CheckCosmeticsBulk}) are not routed by the load balancer and come
 * back as 503.
 */
public final class BadlionApi {

    public static final String HOST = "https://launchermessenger.badlion.net";
    public static final String METHOD = "/cosmetics.CosmeticsService/HasCosmeticBulk";

    private static final Gson GSON = new GsonBuilder().create();
    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_2)
            .connectTimeout(Duration.ofSeconds(15))
            .build();

    private BadlionApi() {}

    /** Each player's outfit, in the same order as {@code uuids} (empty for players with none). */
    public static List<List<BadlionCosmetic>> outfits(UUID self, String name, List<UUID> uuids) throws Exception {
        final JsonObject response = bulk(self, name, uuids);
        final JsonArray results = response.has("d") && response.get("d").isJsonArray()
                ? response.getAsJsonArray("d") : new JsonArray();
        final List<List<BadlionCosmetic>> out = new ArrayList<>(uuids.size());
        for (int i = 0; i < uuids.size(); i++) {
            final List<BadlionCosmetic> outfit = new ArrayList<>();
            if (i < results.size() && results.get(i).isJsonObject()) {
                final JsonObject entry = results.get(i).getAsJsonObject();
                final JsonArray list = entry.has("d") && entry.get("d").isJsonArray()
                        ? entry.getAsJsonArray("d") : new JsonArray();
                for (JsonElement element : list) {
                    if (element.isJsonObject()) {
                        outfit.add(BadlionCosmetic.decode(element.getAsJsonObject()));
                    }
                }
            }
            out.add(Collections.unmodifiableList(outfit));
        }
        return out;
    }

    /** Looks up each UUID in order; the returned {@code d} entries line up with {@code uuids}. */
    public static JsonObject bulk(UUID self, String name, List<UUID> uuids) throws Exception {
        // ClientTag may already be doing this exact query for the same players; share its call.
        final JsonObject shared = ClientTagCompat.badlionOutfits(self, name, uuids);
        if (shared != null) {
            return shared;
        }
        // The gateway answers public outfits without a token, so try that first: a broken Lunar
        // session or refused JWT exchange shouldn't stop capes from showing. Sign in only if it
        // actually asks for one.
        try {
            return request(null, uuids);
        } catch (TokenRejected rejected) {
            Clientmetics.LOGGER.info("Badlion's public lookup was refused ({}); signing in", rejected.getMessage());
        }
        String token = BadlionAuth.cached();
        if (token == null) {
            token = BadlionAuth.jwt(self, name);
        }
        try {
            return request(token, uuids);
        } catch (TokenRejected rejected) {
            Clientmetics.LOGGER.info("Badlion token rejected, refreshing");
            BadlionAuth.invalidate();
            return request(BadlionAuth.jwt(self, name), uuids);
        }
    }

    private static JsonObject request(String token, List<UUID> uuids) throws Exception {
        final JsonArray list = new JsonArray();
        for (UUID uuid : uuids) {
            list.add(uuid.toString());
        }
        final JsonObject body = new JsonObject();
        body.add("uuids", list);
        final byte[] json = GSON.toJson(body).getBytes(StandardCharsets.UTF_8);

        final ByteArrayOutputStream message = new ByteArrayOutputStream();
        message.write(0x0A);
        writeVarint(message, json.length);
        message.write(json);

        final byte[] payload = message.toByteArray();
        final ByteArrayOutputStream frame = new ByteArrayOutputStream();
        frame.write(0);
        frame.write((payload.length >>> 24) & 0xFF);
        frame.write((payload.length >>> 16) & 0xFF);
        frame.write((payload.length >>> 8) & 0xFF);
        frame.write(payload.length & 0xFF);
        frame.write(payload);

        final HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(HOST + METHOD))
                .timeout(Duration.ofSeconds(20))
                .header("content-type", "application/grpc")
                .header("te", "trailers")
                .POST(HttpRequest.BodyPublishers.ofByteArray(frame.toByteArray()));
        if (token != null) {
            builder.header("authorization", "Bearer " + token);
        }
        final HttpRequest request = builder.build();
        final HttpResponse<byte[]> response = CLIENT.send(request, HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() == 401 || response.statusCode() == 403) {
            throw new TokenRejected("HTTP " + response.statusCode());
        }
        if (response.statusCode() != 200) {
            throw new IOException("Badlion lookup failed: HTTP " + response.statusCode());
        }
        final String grpcStatus = response.headers().firstValue("grpc-status").orElse("0");
        if ("16".equals(grpcStatus) || "7".equals(grpcStatus)) {
            throw new TokenRejected("grpc-status " + grpcStatus);
        }
        if (!"0".equals(grpcStatus)) {
            throw new IOException("Badlion lookup failed: grpc-status " + grpcStatus
                    + " " + response.headers().firstValue("grpc-message").orElse(""));
        }
        return parse(response.body());
    }

    private static JsonObject parse(byte[] body) throws IOException {
        if (body.length < 7 || body[0] != 0) {
            throw new IOException("Badlion lookup: not a gRPC frame (" + body.length + " bytes)");
        }
        final int frameLength = ((body[1] & 0xFF) << 24) | ((body[2] & 0xFF) << 16)
                | ((body[3] & 0xFF) << 8) | (body[4] & 0xFF);
        if (frameLength <= 0 || 5 + frameLength > body.length) {
            throw new IOException("Badlion lookup: bad frame length " + frameLength);
        }
        int index = 5;
        if (body[index] != 0x0A) {
            throw new IOException("Badlion lookup: unexpected field " + (body[index] & 0xFF));
        }
        index++;
        int length = 0;
        int shift = 0;
        while (index < body.length) {
            final int b = body[index++] & 0xFF;
            length |= (b & 0x7F) << shift;
            if ((b & 0x80) == 0) {
                break;
            }
            shift += 7;
            if (shift > 28) {
                throw new IOException("Badlion lookup: bad protobuf length");
            }
        }
        if (length < 0 || index + length > body.length) {
            throw new IOException("Badlion lookup: truncated JSON");
        }
        return JsonParser.parseString(new String(body, index, length, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private static void writeVarint(ByteArrayOutputStream out, int value) {
        int remaining = value;
        while ((remaining & ~0x7F) != 0) {
            out.write((remaining & 0x7F) | 0x80);
            remaining >>>= 7;
        }
        out.write(remaining);
    }

    /** The gateway rejected the token (401/403 or gRPC UNAUTHENTICATED/PERMISSION_DENIED). */
    private static final class TokenRejected extends IOException {
        TokenRejected(String message) {
            super(message);
        }
    }
}
