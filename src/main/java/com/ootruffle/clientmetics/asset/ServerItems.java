package com.ootruffle.clientmetics.asset;

import com.ootruffle.clientmetics.Clientmetics;
import com.ootruffle.clientmetics.Config;
import com.ootruffle.clientmetics.net.RecolourApi;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Files of the other cosmetics uploaded to the Clientmetics server (Blockbench models, OBJs,
 * textures and a collar's sounds; see {@link RecolourApi.Item}). Each is named by its SHA-256:
 * {@code cmitem:<sha256>.png|json|obj|ogg}, read through {@link AssetFiles} and {@link Textures} like any
 * other path. They're kept in {@code config/clientmetics/server-items/<sha256>} and checked against
 * the hash, both on download and when read back, so a re-uploaded file is simply a new path.
 */
public final class ServerItems {

    public static final String PREFIX = "cmitem:";
    /** Wardrobe keys ({@link #key}), which aren't files. */
    public static final String KEY_PREFIX = PREFIX + "item/";
    /** Model keys for {@code GeoCosmetic.load} ({@link #geoKey}). */
    public static final String GEO_PREFIX = PREFIX + "geo/";
    /** A download that failed is tried again after this long. */
    public static final long RETRY_MS = 60_000;
    private static final Pattern FILE = Pattern.compile("cmitem:([0-9a-f]{64})\\.(png|json|obj|ogg)");

    private ServerItems() {}

    /** The path of one of an item's files, by its hash and extension (png, json or obj). */
    public static String file(String hash, String extension) {
        return PREFIX + hash + "." + extension;
    }

    public static String texture(RecolourApi.Item item) {
        return file(item.texture(), "png");
    }

    /** One of its PNGs by kind (a collar's bell, clasp or strap), or null if it has none. */
    public static String png(RecolourApi.Item item, String kind) {
        final String hash = item.file(kind);
        return hash == null ? null : file(hash, "png");
    }

    /**
     * A file's bytes if it's already downloaded (and still matches its hash), else null; never
     * downloads. For the game's own loading, through {@code BundledResourcePack}.
     */
    public static byte[] cachedBytes(String hash) {
        if (hash == null || !hash.matches("[0-9a-f]{64}")) {
            return null;
        }
        try {
            final Path file = cacheFile(hash);
            if (Files.isRegularFile(file)) {
                final byte[] cached = Files.readAllBytes(file);
                if (hash.equals(VeloFiles.sha256(cached))) {
                    return cached;
                }
            }
        } catch (IOException e) {
            // Not there.
        }
        return null;
    }

    public static String model(RecolourApi.Item item) {
        return file(item.model(), "obj".equals(item.type()) ? "obj" : "json");
    }

    /** The item's card in the wardrobe. */
    public static String key(RecolourApi.Item item) {
        return KEY_PREFIX + item.id();
    }

    /** The item's id from a wardrobe key, or null. */
    public static String idOfKey(String key) {
        return key != null && key.startsWith(KEY_PREFIX) ? key.substring(KEY_PREFIX.length()) : null;
    }

    /** For per-player Molang state; a re-upload or new placement starts afresh. */
    public static String geoKey(RecolourApi.Item item) {
        return GEO_PREFIX + item.model() + "/" + item.texture() + "/" + (item.animation() == null ? "-" : item.animation())
                + "/" + item.attach() + "/" + item.slot();
    }

    /** Whether this is one of these files (not a wardrobe or model key). */
    public static boolean handles(String path) {
        return path != null && FILE.matcher(path).matches();
    }

    public static boolean existsLocally(String path) {
        final Matcher m = FILE.matcher(path);
        return m.matches() && Files.isRegularFile(cacheFile(m.group(1)));
    }

    /** Every one of these files is on the server (the sync only names files it has). */
    public static boolean exists(String path) {
        return handles(path);
    }

    public static byte[] read(String path) throws IOException {
        final Matcher m = FILE.matcher(path);
        if (!m.matches()) {
            throw new IOException("bad server item path " + path);
        }
        final String hash = m.group(1);
        final Path file = cacheFile(hash);
        if (Files.isRegularFile(file)) {
            final byte[] cached = Files.readAllBytes(file);
            if (hash.equals(VeloFiles.sha256(cached))) {
                return cached;
            }
            Files.deleteIfExists(file);
        }
        final byte[] data = RecolourApi.itemFile(hash);
        if (!hash.equals(VeloFiles.sha256(data))) {
            throw new IOException("server item file " + hash + " didn't match its hash");
        }
        try {
            Files.createDirectories(file.getParent());
            final Path tmp = file.resolveSibling(hash + ".tmp");
            Files.write(tmp, data);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            Clientmetics.LOGGER.warn("Couldn't cache server item file {}: {}", hash, e.toString());
        }
        return data;
    }

    private static Path cacheFile(String hash) {
        return Config.dir().resolve("server-items").resolve(hash);
    }

}
