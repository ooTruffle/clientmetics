package com.ootruffle.clientmetics.net;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ootruffle.clientmetics.Clientmetics;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

/**
 * Gala's websocket ({@code /websocket}, signed in with the bearer token from {@link GalaApi#signIn}).
 * Messages are JSON objects tagged by {@code type}, the way PolyPlus's kotlinx serialization writes them:
 * <ul>
 *     <li>out: {@code SubscribePlayers} / {@code UnsubscribePlayers} with {@code players}, dashed UUIDs;</li>
 *     <li>in: {@code SubscriptionSnapshot} ({@code equipped}: UUID to slot to cosmetic id, and
 *     {@code users}: which of them are online on Gala), {@code PlayerCosmeticEquipped} (one slot of
 *     one player changed) and {@code PlayerPresence} (a player came online on Gala or left).</li>
 * </ul>
 * Everything else Gala sends (parties, emotes, chat) is ignored.
 */
public final class GalaSocket implements WebSocket.Listener {

    /** What the socket reports, on the socket's own thread. */
    public interface Listener {
        void snapshot(Map<UUID, Map<String, Integer>> equipped, Set<UUID> users);

        void equipped(UUID player, String slot, Integer cosmetic);

        void presence(UUID player, boolean online);
    }

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private static final int MAX_MESSAGE_CHARS = 4 * 1024 * 1024;

    private final StringBuilder partial = new StringBuilder();
    private final Listener listener;
    private volatile WebSocket socket;
    private volatile boolean open;

    private GalaSocket(Listener listener) {
        this.listener = listener;
    }

    public static GalaSocket connect(String token, Listener listener) throws IOException {
        final GalaSocket socket = new GalaSocket(listener);
        final String url = GalaApi.BASE.replaceFirst("^http", "ws") + "/websocket";
        try {
            HTTP.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(10))
                    .header("Authorization", "Bearer " + token)
                    .header("User-Agent", LunarSocket.USER_AGENT)
                    .buildAsync(URI.create(url), socket).get(15, TimeUnit.SECONDS);
            return socket;
        } catch (Exception e) {
            throw new IOException("couldn't connect to Gala's websocket", e);
        }
    }

    public void subscribe(Collection<UUID> players) {
        send("SubscribePlayers", players);
    }

    public void unsubscribe(Collection<UUID> players) {
        send("UnsubscribePlayers", players);
    }

    /** Keeps the connection from idling out (PolyPlus pings every 15 seconds). */
    public synchronized void ping() {
        final WebSocket ws = socket;
        if (ws != null && open) {
            sending = sending.handle((w, e) -> null).thenCompose(ignored -> ws.sendPing(ByteBuffer.allocate(0)));
        }
    }

    public boolean isOpen() {
        final WebSocket ws = socket;
        return open && ws != null && !ws.isOutputClosed();
    }

    public void close() {
        final WebSocket ws = socket;
        open = false;
        if (ws != null) {
            ws.sendClose(WebSocket.NORMAL_CLOSURE, "").whenComplete((w, e) -> ws.abort());
        }
    }

    private CompletableFuture<WebSocket> sending = CompletableFuture.completedFuture(null);

    private synchronized void send(String type, Collection<UUID> players) {
        final WebSocket ws = socket;
        if (ws == null || players.isEmpty()) {
            return;
        }
        final JsonArray list = new JsonArray();
        for (UUID uuid : players) {
            list.add(new com.google.gson.JsonPrimitive(uuid.toString()));
        }
        final JsonObject message = new JsonObject();
        message.addProperty("type", type);
        message.add("players", list);
        final String text = message.toString();
        // The JDK rejects a send while another is still in flight, so each waits for the last.
        sending = sending.handle((w, e) -> null).thenCompose(ignored -> ws.sendText(text, true));
    }

    @Override
    public void onOpen(WebSocket ws) {
        socket = ws;
        open = true;
        ws.request(1);
    }

    @Override
    public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
        if (partial.length() + data.length() > MAX_MESSAGE_CHARS) {
            partial.setLength(0);
            open = false;
            ws.abort();
            return null;
        }
        partial.append(data);
        if (last) {
            final String text = partial.toString();
            partial.setLength(0);
            try {
                receive(text);
            } catch (RuntimeException e) {
                Clientmetics.LOGGER.warn("Ignoring a Gala message that couldn't be read ({})", e.toString());
            }
        }
        ws.request(1);
        return null;
    }

    private void receive(String text) {
        if (!(new JsonParser().parse(text) instanceof JsonObject message)) {
            return;
        }
        final String type = GalaApi.string(message, "type");
        if (type == null) {
            return;
        }
        switch (type) {
            case "SubscriptionSnapshot" -> {
                final Map<UUID, Map<String, Integer>> equipped = new HashMap<>();
                if (message.get("equipped") instanceof JsonObject players) {
                    for (var player : players.entrySet()) {
                        final UUID uuid = GalaApi.parseUuid(player.getKey());
                        if (uuid != null && player.getValue() instanceof JsonObject slots) {
                            equipped.put(uuid, slots(slots));
                        }
                    }
                }
                final Set<UUID> users = new HashSet<>();
                if (message.get("users") instanceof JsonArray online) {
                    for (JsonElement entry : online) {
                        final UUID uuid = entry.isJsonPrimitive() ? GalaApi.parseUuid(entry.getAsString()) : null;
                        if (uuid != null) {
                            users.add(uuid);
                        }
                    }
                }
                listener.snapshot(equipped, users);
            }
            case "PlayerCosmeticEquipped" -> {
                final UUID uuid = GalaApi.parseUuid(GalaApi.string(message, "player"));
                final String slot = GalaApi.string(message, "slot");
                if (uuid != null && slot != null) {
                    listener.equipped(uuid, slot.toLowerCase(Locale.ROOT), GalaApi.integer(message.get("cosmetic_id")));
                }
            }
            case "PlayerPresence" -> {
                final UUID uuid = GalaApi.parseUuid(GalaApi.string(message, "player"));
                final JsonElement online = message.get("online");
                if (uuid != null && online != null && online.isJsonPrimitive() && online.getAsJsonPrimitive().isBoolean()) {
                    listener.presence(uuid, online.getAsBoolean());
                }
            }
            case "Error" -> Clientmetics.LOGGER.warn("Gala reported an error: {} {}",
                    GalaApi.string(message, "error_code"), GalaApi.string(message, "message"));
            default -> {
                // Parties, emotes, chat and the rest aren't used here.
            }
        }
    }

    private static Map<String, Integer> slots(JsonObject slots) {
        final Map<String, Integer> out = new HashMap<>();
        for (var slot : slots.entrySet()) {
            final Integer id = GalaApi.integer(slot.getValue());
            if (id != null) {
                out.put(slot.getKey().toLowerCase(Locale.ROOT), id);
            }
        }
        return out;
    }

    @Override
    public CompletionStage<?> onClose(WebSocket ws, int code, String reason) {
        open = false;
        return null;
    }

    @Override
    public void onError(WebSocket ws, Throwable error) {
        open = false;
    }
}
