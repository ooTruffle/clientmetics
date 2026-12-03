package com.ootruffle.clientmetics.net;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonPrimitive;
import com.ootruffle.clientmetics.platform.Game;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Reads and edits the owned cosmetics on the same signed-in LabyConnect socket. */
public final class LabyModAccountApi implements AutoCloseable {
    public record Cosmetic(int id, int catalogId, String name, boolean enabled, JsonArray data) {}

    private static final long IDLE_NANOS = TimeUnit.SECONDS.toNanos(45);
    private static final int MAX_ITEMS = 10_000;
    private final LabyModAuthenticator.Session session;
    private long lastExchange = System.nanoTime();
    private int requestId;

    LabyModAccountApi(LabyModAuthenticator.Session session) {
        this.session = session;
    }

    public static LabyModAccountApi connect(UUID uuid, String name) throws Exception {
        return new LabyModAccountApi(LabyModAuthenticator.authenticate(uuid, name, hash -> {
            if (!uuid.equals(Game.get().sessionId())) {
                throw new IOException("Minecraft account changed during Laby sign-in");
            }
            SessionJoins.join(hash);
        }));
    }

    public boolean reusable() {
        return !session.socket().isClosed() && System.nanoTime() - lastExchange < IDLE_NANOS;
    }

    public Map<Integer, Cosmetic> cosmetics() throws IOException {
        session.send("user_items_request", out -> {});
        final var result = readInventory(session.expect("user_items"));
        lastExchange = System.nanoTime();
        return result;
    }

    public void setEnabled(int id, boolean enabled) throws IOException {
        final int expected = ++requestId;
        session.send("cosmetic_toggle", out -> {
            LabyModAuthenticator.writeVarInt(out, expected);
            LabyModAuthenticator.writeVarInt(out, id);
            out.writeBoolean(enabled);
        });
        final var response = session.expect("user_item_change_response");
        if (LabyModAuthenticator.readPacketInt(response) != expected) {
            throw new IOException("LabyConnect returned a response for a different change");
        }
        if (!response.readBoolean()) {
            throw new IOException("LabyConnect declined the wardrobe change");
        }
        lastExchange = System.nanoTime();
    }

    static Map<Integer, Cosmetic> readInventory(DataInputStream data) throws IOException {
        final Map<Integer, Cosmetic> items = new LinkedHashMap<>();
        final int cosmeticCount = arrayLength(data);
        for (int i = 0; i < cosmeticCount; i++) {
            if (!data.readBoolean()) {
                continue;
            }
            final int id = LabyModAuthenticator.readPacketInt(data);
            final int catalogId = LabyModAuthenticator.readPacketInt(data);
            final String name = readString(data);
            readStrings(data); // Available options
            final JsonArray settings = readStrings(data);
            final boolean enabled = data.readBoolean();
            LabyModAuthenticator.readPacketInt(data); // Group
            readString(data); // Category
            readString(data); // Added at
            if (id >= 0 && catalogId >= 0) {
                items.putIfAbsent(id, new Cosmetic(id, catalogId, name, enabled, settings));
            }
        }
        final int emoteCount = arrayLength(data);
        for (int i = 0; i < emoteCount; i++) {
            if (data.readBoolean()) {
                LabyModAuthenticator.readPacketInt(data);
                LabyModAuthenticator.readPacketInt(data);
                readString(data);
                LabyModAuthenticator.readPacketInt(data);
                data.readBoolean();
            }
        }
        final int optionCount = arrayLength(data);
        for (int i = 0; i < optionCount; i++) {
            if (data.readBoolean()) {
                readString(data);
                readString(data);
                readString(data);
            }
        }
        if (readString(data) != null) {
            throw new IOException("LabyConnect declined the wardrobe inventory request");
        }
        return Collections.unmodifiableMap(items);
    }

    private static int arrayLength(DataInputStream in) throws IOException {
        final int size = in.readBoolean() ? in.readInt() : 0;
        if (size < 0 || size > MAX_ITEMS) {
            throw new IOException("Invalid LabyConnect inventory array length");
        }
        return size;
    }

    private static JsonArray readStrings(DataInputStream in) throws IOException {
        final int size = arrayLength(in);
        final JsonArray values = new JsonArray();
        for (int i = 0; i < size; i++) {
            final String value = readString(in);
            values.add(value == null ? JsonNull.INSTANCE : new JsonPrimitive(value));
        }
        return values;
    }

    private static String readString(DataInputStream in) throws IOException {
        if (!in.readBoolean()) {
            return null;
        }
        final int length = in.readInt();
        if (length < 0 || length > 64 * 1024) {
            throw new IOException("Invalid LabyConnect inventory field length");
        }
        final byte[] bytes = in.readNBytes(length);
        if (bytes.length != length) {
            throw new EOFException("Incomplete LabyConnect inventory field");
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    @Override
    public void close() {
        try {
            session.socket().close();
        } catch (IOException ignored) {
            // The session cannot be reused.
        }
    }
}
