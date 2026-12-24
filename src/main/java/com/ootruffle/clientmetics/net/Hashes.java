package com.ootruffle.clientmetics.net;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Lowercase hex digests, for checking downloads against the hashes their index lists. */
public final class Hashes {

    private Hashes() {}

    public static String sha1(byte[] data) {
        return hex("SHA-1", data);
    }

    public static String sha256(byte[] data) {
        return hex("SHA-256", data);
    }

    /** {@code algorithm}'s digest of {@code data}; every Java runtime has SHA-1, SHA-256 and MD5. */
    public static String hex(String algorithm, byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance(algorithm).digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
