package com.ootruffle.clientmetics.net;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.IvParameterSpec;

/** The login subset of LabyConnect protocol 9. The Minecraft access token stays with Mojang. */
final class LabyModAuthenticator {
    private static final int PROTOCOL = 9;
    private static final int CLIENT_DEVICE = 0;
    private static final int MAX_FRAME = (1 << 21) - 1;

    @FunctionalInterface
    interface SessionJoin {
        void join(String hash) throws Exception;
    }

    private LabyModAuthenticator() {}

    static Session authenticate(UUID uuid, String name, SessionJoin join) throws Exception {
        final Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress("play.laby.net", 30336), 5_000);
            return authenticate(socket, uuid, name, join);
        } catch (Exception e) {
            try {
                socket.close();
            } catch (IOException closeFailure) {
                e.addSuppressed(closeFailure);
            }
            throw e;
        }
    }

    static Session authenticate(Socket socket, UUID uuid, String name, SessionJoin join) throws Exception {
        socket.setSoTimeout(8_000);
        final var out = new DataOutputStream(socket.getOutputStream());
        final var in = new DataInputStream(socket.getInputStream());
        send(out, null, "handshake", body -> {
            writeVarInt(body, PROTOCOL);
            body.writeBoolean(true);
            body.writeInt(CLIENT_DEVICE);
            writeString(body, "Clientmetics");
        });
        final Packet challenge = receive(in, null);
        if (!challenge.name().equals("encryption_request")) {
            throw new IOException("LabyConnect did not offer Minecraft authentication");
        }
        final String serverId = readString(challenge.data(), 256);
        final byte[] encodedKey = readValue(challenge.data(), 4096);
        final byte[] verify = readValue(challenge.data(), 512);
        final PublicKey serverKey = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(encodedKey));
        final KeyGenerator aes = KeyGenerator.getInstance("AES");
        aes.init(128);
        final SecretKey secret = aes.generateKey();
        final MessageDigest digest = MessageDigest.getInstance("SHA-1");
        digest.update(serverId.getBytes(StandardCharsets.ISO_8859_1));
        digest.update(secret.getEncoded());
        digest.update(serverKey.getEncoded());
        final String hash = new BigInteger(digest.digest()).toString(16);

        final Cipher rsa = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        rsa.init(Cipher.ENCRYPT_MODE, serverKey);
        final byte[] encryptedSecret = rsa.doFinal(secret.getEncoded());
        if (verify.length < 4) {
            throw new IOException("Invalid LabyConnect verification token");
        }
        // The encrypted challenge response carries the four-byte nonce in an eleven-byte field.
        final byte[] challengeResponse = new byte[11];
        System.arraycopy(verify, 0, challengeResponse, 0, 4);
        final byte[] encryptedVerify = rsa.doFinal(challengeResponse);
        send(out, null, "encryption_response", body -> {
            writeValue(body, encryptedSecret);
            writeValue(body, encryptedVerify);
        });

        final Cipher decrypt = streamCipher(Cipher.DECRYPT_MODE, secret);
        final Cipher encrypt = streamCipher(Cipher.ENCRYPT_MODE, secret);
        if (!receive(in, decrypt).name().equals("handshake_complete")) {
            throw new IOException("LabyConnect did not complete its encrypted handshake");
        }
        try {
            join.join(hash);
        } catch (Exception e) {
            throw new IOException("Mojang session join for LabyConnect failed: " + e, e);
        }
        send(out, encrypt, "authenticate_mojang", body -> {
            writeString(body, name);
            body.writeBoolean(true);
            body.writeLong(uuid.getMostSignificantBits());
            body.writeLong(uuid.getLeastSignificantBits());
            writeString(body, hash);
        });

        final Session session = new Session(socket, in, out, decrypt, encrypt);
        final var data = session.expect("authenticate_result");
        final int status = data.readBoolean() ? data.readInt() : -1;
        if (status != 0) {
            final String reason = switch (status) {
                case 1 -> "invalid token";
                case 2 -> "invalid UUID";
                case 3 -> "account locked";
                default -> "unknown result " + status;
            };
            throw new IOException("LabyConnect rejected the Minecraft session (" + reason + ")");
        }
        if (!data.readBoolean() || !uuid.equals(new UUID(data.readLong(), data.readLong()))) {
            throw new IOException("LabyConnect returned a different or missing account UUID");
        }
        return session;
    }

    record Session(Socket socket, DataInputStream in, DataOutputStream out, Cipher decrypt, Cipher encrypt) {
        DataInputStream expect(String expected) throws IOException {
            final long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(8);
            for (int i = 0; i < 256; i++) {
                final long remaining = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
                if (remaining <= 0) {
                    break;
                }
                socket.setSoTimeout((int) remaining);
                final Packet reply = receive(in, decrypt);
                if (reply.name().equals(expected)) {
                    return reply.data();
                }
            }
            throw new IOException("LabyConnect did not send " + expected);
        }

        void send(String name, Payload payload) throws IOException {
            LabyModAuthenticator.send(out, encrypt, name, payload);
        }
    }

    private static Cipher streamCipher(int mode, SecretKey key) throws Exception {
        final Cipher cipher = Cipher.getInstance("AES/CFB8/NoPadding");
        cipher.init(mode, key, new IvParameterSpec(key.getEncoded()));
        return cipher;
    }

    private record Packet(String name, DataInputStream data) {}

    @FunctionalInterface
    interface Payload {
        void write(DataOutputStream output) throws IOException;
    }

    private static void send(DataOutputStream out, Cipher encrypt, String name, Payload payload) throws IOException {
        final var bytes = new ByteArrayOutputStream();
        final var body = new DataOutputStream(bytes);
        body.writeByte('P');
        writeIdentifier(body, "laby");
        writeIdentifier(body, name);
        payload.write(body);
        final byte[] data = bytes.toByteArray();
        writeVarInt(out, data.length);
        out.write(encrypt == null ? data : encrypt.update(data));
        out.flush();
    }

    private static Packet receive(DataInputStream in, Cipher decrypt) throws IOException {
        final byte[] data = readBytes(in, readVarInt(in), MAX_FRAME);
        final var body = new DataInputStream(new ByteArrayInputStream(decrypt == null ? data : decrypt.update(data)));
        if (body.readUnsignedByte() != 'P') {
            throw new IOException("Invalid LabyConnect frame");
        }
        final String namespace = readIdentifier(body);
        final String name = readIdentifier(body);
        if ("laby".equals(namespace) && "disconnect".equals(name)) {
            throw new IOException("LabyConnect closed the session");
        }
        return new Packet("laby".equals(namespace) ? name : "", body);
    }

    private static String readIdentifier(DataInputStream in) throws IOException {
        return new String(readBytes(in, readVarInt(in), 128), StandardCharsets.UTF_8);
    }

    private static void writeIdentifier(DataOutputStream out, String value) throws IOException {
        final byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        writeVarInt(out, bytes.length);
        out.write(bytes);
    }

    private static byte[] readValue(DataInputStream in, int limit) throws IOException {
        if (!in.readBoolean()) {
            throw new IOException("Missing LabyConnect field");
        }
        return readBytes(in, in.readInt(), limit);
    }

    private static String readString(DataInputStream in, int limit) throws IOException {
        return new String(readValue(in, limit), StandardCharsets.UTF_8);
    }

    private static void writeString(DataOutputStream out, String value) throws IOException {
        writeValue(out, value.getBytes(StandardCharsets.UTF_8));
    }

    private static void writeValue(DataOutputStream out, byte[] bytes) throws IOException {
        out.writeBoolean(true);
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private static byte[] readBytes(DataInputStream in, int size, int limit) throws IOException {
        if (size < 0 || size > limit) {
            throw new IOException("Invalid LabyConnect field length");
        }
        final byte[] bytes = in.readNBytes(size);
        if (bytes.length != size) {
            throw new EOFException("Incomplete LabyConnect frame");
        }
        return bytes;
    }

    static int readPacketInt(DataInputStream in) throws IOException {
        return readVarInt(in, 5);
    }

    private static int readVarInt(DataInputStream in) throws IOException {
        return readVarInt(in, 3);
    }

    private static int readVarInt(DataInputStream in, int maxBytes) throws IOException {
        int result = 0;
        for (int shift = 0; shift < maxBytes * 7; shift += 7) {
            final int next = in.readUnsignedByte();
            result |= (next & 127) << shift;
            if ((next & 128) == 0) {
                return result;
            }
        }
        throw new IOException("LabyConnect VarInt exceeds " + maxBytes + " bytes");
    }

    static void writeVarInt(DataOutputStream out, int value) throws IOException {
        while (value > 127) {
            out.writeByte((value & 127) | 128);
            value >>>= 7;
        }
        out.writeByte(value);
    }
}
