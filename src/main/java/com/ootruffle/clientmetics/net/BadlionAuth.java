package com.ootruffle.clientmetics.net;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ootruffle.clientmetics.Clientmetics;
import com.ootruffle.clientmetics.compat.ClientTagCompat;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Gets a Badlion JWT the same way Badlion's launcher does: ask Lunar's authenticator for a token
 * with the {@code LAUNCHER_BADLION_AUTHENTICATE} initiator, then trade it over Badlion's socket for
 * a Badlion JWT. The token is cached until it gets close to expiry.
 */
public final class BadlionAuth {

    private static final String SOCKET = "wss://owlmessenger.badlion.net/socket.io/?EIO=4&transport=websocket";
    private static final String INITIATOR = "LAUNCHER_BADLION_AUTHENTICATE";
    private static final long TTL_MS = 20L * 60L * 1000L;
    private static final long TIMEOUT_SECONDS = 20L;
    private static final Gson GSON = new GsonBuilder().create();

    private static volatile String jwt;
    private static volatile long fetchedAt;

    private BadlionAuth() {}

    /** The cached Badlion JWT, or null if there isn't one yet. */
    public static String cached() {
        final String token = jwt;
        return token != null && System.currentTimeMillis() - fetchedAt < TTL_MS ? token : null;
    }

    public static synchronized void invalidate() {
        jwt = null;
        fetchedAt = 0L;
        ClientTagCompat.badlionInvalidate();
    }

    /** Returns a Badlion JWT, refreshing it if needed. Blocking; call from a worker thread. */
    public static synchronized String jwt(UUID uuid, String name) throws Exception {
        final String cached = cached();
        if (cached != null) {
            return cached;
        }
        // If ClientTag is installed and already logged in to Badlion, reuse its JWT and join queue.
        final String shared = ClientTagCompat.badlionJwt(uuid, name);
        if (shared != null) {
            jwt = shared;
            fetchedAt = System.currentTimeMillis();
            return shared;
        }
        final String lunar = LunarAuthenticator.fetchToken(uuid, name, SessionJoins::join, INITIATOR);
        final String token = exchange(lunar);
        jwt = token;
        fetchedAt = System.currentTimeMillis();
        Clientmetics.LOGGER.info("Authenticated with Badlion");
        return token;
    }

    private static String exchange(String lunar) throws Exception {
        final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(TIMEOUT_SECONDS)).build();
        final Listener listener = new Listener();
        final WebSocket socket = client.newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(TIMEOUT_SECONDS))
                .buildAsync(URI.create(SOCKET), listener)
                .get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        final BlockingQueue<String> queue = listener.messages;

        final String open = poll(queue);
        if (open == null || !open.startsWith("0")) {
            throw new IllegalStateException("Badlion socket: unexpected engine.io open " + trim(open));
        }
        socket.sendText("40", true);
        final String namespace = poll(queue);
        if (namespace == null || !namespace.startsWith("40")) {
            throw new IllegalStateException("Badlion socket: namespace failed " + trim(namespace));
        }

        final JsonObject payload = new JsonObject();
        payload.addProperty("jwt", lunar);
        final JsonObject response = rpc(socket, queue, "auth-Auth-moonsworthAuth", payload);
        final JsonObject result = response.getAsJsonObject("payload");
        if (result == null || !result.has("success") || !result.get("success").getAsBoolean()) {
            throw new IllegalStateException("Badlion auth refused: " + trim(response.toString()));
        }
        final String badlionJwt = result.get("jwt").getAsString();
        socket.sendClose(WebSocket.NORMAL_CLOSURE, "done");
        return badlionJwt;
    }

    private static JsonObject rpc(WebSocket socket, BlockingQueue<String> queue, String event, JsonObject payload)
            throws Exception {
        final String uid = UUID.randomUUID().toString();
        final JsonObject request = new JsonObject();
        request.addProperty("event", event);
        request.addProperty("uid", uid);
        payload.addProperty("fill_ip", true);
        request.add("payload", payload);
        final JsonArray array = new JsonArray();
        array.add("grpc");
        array.add(request);
        socket.sendText("42" + GSON.toJson(array), true);

        final long deadline = System.nanoTime() + Duration.ofSeconds(TIMEOUT_SECONDS).toNanos();
        while (System.nanoTime() < deadline) {
            final long remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
            final String message = queue.poll(Math.max(1L, remaining), TimeUnit.MILLISECONDS);
            if (message == null) {
                break;
            }
            if (!message.startsWith("42")) {
                continue;
            }
            final JsonArray parsed = JsonParser.parseString(message.substring(2)).getAsJsonArray();
            if (!"grpc".equals(parsed.get(0).getAsString())) {
                continue;
            }
            final JsonObject body = parsed.get(1).getAsJsonObject();
            if (!uid.equals(body.get("uid").getAsString())) {
                continue;
            }
            return body;
        }
        throw new IllegalStateException("Badlion socket: no reply to " + event);
    }

    private static String poll(BlockingQueue<String> queue) throws InterruptedException {
        return queue.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    private static String trim(String value) {
        if (value == null) {
            return "null";
        }
        return value.length() > 300 ? value.substring(0, 300) + "..." : value;
    }

    private static final class Listener implements WebSocket.Listener {
        final BlockingQueue<String> messages = new LinkedBlockingQueue<>();
        private final StringBuilder buffer = new StringBuilder();

        @Override
        public void onOpen(WebSocket webSocket) {
            webSocket.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            buffer.append(data);
            if (last) {
                final String message = buffer.toString();
                buffer.setLength(0);
                if ("2".equals(message)) {
                    webSocket.sendText("3", true);
                } else {
                    messages.add(message);
                }
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            messages.add("ERROR " + error);
        }
    }
}
