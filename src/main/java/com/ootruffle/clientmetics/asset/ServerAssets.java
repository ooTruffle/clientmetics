package com.ootruffle.clientmetics.asset;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.ootruffle.clientmetics.Clientmetics;
import com.ootruffle.clientmetics.Config;
import com.ootruffle.clientmetics.net.RecolourApi;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * This mod's own cosmetics (the bell collar and the ArkoSharks: models, textures and sounds),
 * handed out by the Clientmetics server ({@code GET /v1/assets}) rather than shipped in the jar.
 * <p>
 * A path is {@code cmasset:<name>}, for example {@code cmasset:cosmetics/arkoshark.png}. The
 * server's manifest names each file's SHA-256; files are kept in
 * {@code config/clientmetics/server-assets/<sha256>} and the manifest next to them, so once
 * downloaded everything works without the server. A file the server changes is picked up on the
 * next launch. Blocking methods are for worker threads only.
 */
public final class ServerAssets {

    public static final String PREFIX = "cmasset:";
    /** A failed download is tried again after this long. */
    public static final long RETRY_MS = 60_000;
    private static final long MANIFEST_REFRESH_MS = 10 * 60_000;
    private static final long MANIFEST_RETRY_MS = 60_000;
    private static final Gson GSON = new Gson();

    /** Name -> SHA-256: the last manifest the server sent (or the saved copy). */
    private static volatile Map<String, String> manifest = loadManifest();
    private static long manifestAt;
    private static long manifestRetryAt;
    private static volatile boolean prefetched;

    private ServerAssets() {}

    public static boolean handles(String path) {
        return path.startsWith(PREFIX);
    }

    /** Reads a file, downloading it (and the manifest) if it isn't cached. Blocking. */
    public static byte[] read(String path) throws IOException {
        final String name = name(path);
        String hash = manifest.get(name);
        if (hash == null) {
            refreshManifest(false);
            hash = manifest.get(name);
            if (hash == null) {
                throw new FileNotFoundException(path + " (not on the Clientmetics server)");
            }
        }
        final byte[] cached = cachedBytes(name);
        if (cached != null) {
            return cached;
        }
        final byte[] data = RecolourApi.asset(name);
        if (!hash.equals(VeloFiles.sha256(data))) {
            // Changed on the server since our manifest: the next attempt uses the new one.
            refreshManifest(true);
            throw new IOException(name + " changed on the Clientmetics server");
        }
        final Path file = cacheFile(hash);
        try {
            Files.createDirectories(file.getParent());
            final Path tmp = file.resolveSibling(hash + ".tmp");
            Files.write(tmp, data);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            Clientmetics.LOGGER.warn("Couldn't cache {}: {}", name, e.toString());
        }
        return data;
    }

    /** The file's bytes if it's already downloaded (no network), else null. Any thread. */
    public static byte[] cachedBytes(String name) {
        final String hash = manifest.get(name);
        if (hash == null) {
            return null;
        }
        final Path file = cacheFile(hash);
        try {
            if (Files.isRegularFile(file)) {
                final byte[] data = Files.readAllBytes(file);
                if (hash.equals(VeloFiles.sha256(data))) {
                    return data;
                }
                Files.deleteIfExists(file);
            }
        } catch (IOException e) {
            // Treated as not downloaded.
        }
        return null;
    }

    /** Whether the file is downloaded (no network). */
    public static boolean existsLocally(String path) {
        final String hash = manifest.get(path.substring(PREFIX.length()));
        return hash != null && Files.isRegularFile(cacheFile(hash));
    }

    /** Whether the server has the file, as far as the last manifest says (no network). */
    public static boolean exists(String path) {
        return manifest.containsKey(path.substring(PREFIX.length()));
    }

    /**
     * Fetches the manifest and every file in it in the background, once per launch, so the sounds
     * are ready before a bell first rings. Client thread; call only once the user has agreed to the
     * mod contacting servers.
     */
    public static void prefetch() {
        if (prefetched) {
            return;
        }
        prefetched = true;
        final Thread thread = new Thread(() -> {
            try {
                refreshManifest(true);
                for (String name : manifest.keySet()) {
                    try {
                        read(PREFIX + name);
                    } catch (IOException e) {
                        Clientmetics.LOGGER.warn("Couldn't download {} from the Clientmetics server: {}", name, e.toString());
                    }
                }
            } catch (Exception e) {
                Clientmetics.LOGGER.warn("Couldn't fetch the Clientmetics server's cosmetics: {}", e.toString());
            }
        }, "Clientmetics-ServerAssets");
        thread.setDaemon(true);
        thread.start();
    }

    private static synchronized void refreshManifest(boolean force) {
        final long now = System.currentTimeMillis();
        if (now < manifestRetryAt || !force && now - manifestAt < MANIFEST_REFRESH_MS) {
            return;
        }
        try {
            final Map<String, String> next = new TreeMap<>();
            for (Map.Entry<String, String> e : RecolourApi.assetManifest().entrySet()) {
                if (validName(e.getKey()) && e.getValue().matches("[0-9a-f]{64}")) {
                    next.put(e.getKey(), e.getValue());
                }
            }
            manifestAt = now;
            if (!next.equals(manifest)) {
                manifest = Collections.unmodifiableMap(next);
                saveManifest(next);
            }
        } catch (IOException e) {
            manifestRetryAt = now + MANIFEST_RETRY_MS;
            Clientmetics.LOGGER.warn("Couldn't fetch the Clientmetics server's cosmetic list: {}", e.toString());
        }
    }

    private static String name(String path) {
        final String name = path.startsWith(PREFIX) ? path.substring(PREFIX.length()) : path;
        if (!validName(name)) {
            throw new IllegalArgumentException("bad server asset " + path);
        }
        return name;
    }

    private static boolean validName(String name) {
        return name.matches("[a-z0-9_-]{1,64}(/[a-z0-9_-]{1,64}){0,3}\\.(png|obj|ogg|mcmeta|json)");
    }

    private static Path dir() {
        return Config.dir().resolve("server-assets");
    }

    private static Path cacheFile(String hash) {
        return dir().resolve(hash);
    }

    private static Map<String, String> loadManifest() {
        final Path file = dir().resolve("manifest.json");
        try {
            if (Files.isRegularFile(file)) {
                try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                    final Map<String, String> read = GSON.fromJson(r, new TypeToken<HashMap<String, String>>() {}.getType());
                    final Map<String, String> out = new TreeMap<>();
                    if (read != null) {
                        read.forEach((name, hash) -> {
                            if (name != null && hash != null && validName(name) && hash.matches("[0-9a-f]{64}")) {
                                out.put(name, hash);
                            }
                        });
                    }
                    return Collections.unmodifiableMap(out);
                }
            }
        } catch (Exception e) {
            Clientmetics.LOGGER.warn("Couldn't read {}: {}", file, e.toString());
        }
        return Collections.emptyMap();
    }

    private static void saveManifest(Map<String, String> map) {
        final Path file = dir().resolve("manifest.json");
        try {
            Files.createDirectories(file.getParent());
            final Path tmp = file.resolveSibling("manifest.json.tmp");
            Files.write(tmp, GSON.toJson(map).getBytes(StandardCharsets.UTF_8));
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            Clientmetics.LOGGER.warn("Couldn't save {}: {}", file, e.toString());
        }
    }

}
