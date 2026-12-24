package com.ootruffle.clientmetics.asset;

import com.ootruffle.clientmetics.Clientmetics;
import com.ootruffle.clientmetics.Config;
import com.ootruffle.clientmetics.net.Hashes;
import com.ootruffle.clientmetics.net.Http;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Reads a cosmetic file (path relative to {@code assets/lunar/}) the way the launcher would find it:
 * <ol>
 *     <li>the launcher's own download cache ({@code ~/.lunarclient/jit/assets/lunar-jit})</li>
 *     <li>files shipped with the textures folder ({@code ~/.lunarclient/textures/assets/lunar})</li>
 *     <li>the downloaded catalogue ({@code config/clientmetics/remote}) and this mod's cache
 *     ({@code config/clientmetics/cache})</li>
 *     <li>if allowed, the CDN ({@code <baseUrl>/<sha1>}), checked against {@code jit_index}</li>
 * </ol>
 * Blocking; only call it from a worker thread.
 */
public final class AssetFiles {

    static final long MAX_DOWNLOAD = 32L * 1024 * 1024;

    /** Hashes the CDN didn't serve, so they aren't asked for again this session. */
    private static final Set<String> failedDownloads = ConcurrentHashMap.newKeySet();

    private AssetFiles() {}

    public static byte[] read(String path) throws IOException {
        if (ServerAssets.handles(path)) {
            return ServerAssets.read(path);
        }
        if (ServerItems.handles(path)) {
            return ServerItems.read(path);
        }
        if (BadlionFiles.handles(path)) {
            return BadlionFiles.read(path);
        }
        if (DawnFiles.handles(path)) {
            return DawnFiles.read(path);
        }
        if (EssentialFiles.handles(path)) {
            return EssentialFiles.read(path);
        }
        if (VeloFiles.handles(path)) {
            return VeloFiles.read(path);
        }
        final String clean = Catalog.stripNamespace(path).replace('\\', '/');
        if (clean.contains("..")) {
            throw new IOException("bad path " + path);
        }
        final Path file = findLocal(clean);
        return file != null ? Files.readAllBytes(file) : download(clean);
    }

    /** Whether the file can be found without the network. */
    public static boolean existsLocally(String path) {
        if (ServerAssets.handles(path)) {
            return ServerAssets.existsLocally(path);
        }
        if (ServerItems.handles(path)) {
            return ServerItems.existsLocally(path);
        }
        if (BadlionFiles.handles(path)) {
            return BadlionFiles.existsLocally(path);
        }
        if (DawnFiles.handles(path)) {
            return DawnFiles.existsLocally(path);
        }
        if (EssentialFiles.handles(path)) {
            return EssentialFiles.existsLocally(path);
        }
        if (VeloFiles.handles(path)) {
            return VeloFiles.existsLocally(path);
        }
        return findLocal(Catalog.stripNamespace(path).replace('\\', '/')) != null;
    }

    private static Path findLocal(String clean) {
        for (Path base : new Path[]{LunarInstall.jitCache(), LunarInstall.textures()}) {
            final Path file = inside(base, clean);
            if (file != null && Files.isRegularFile(file)) {
                return file;
            }
        }
        for (Path base : new Path[]{RemoteCatalog.dir(), ownCache()}) {
            final Path file = inside(base, clean);
            if (file != null && Files.isRegularFile(file)) {
                return file;
            }
        }
        return null;
    }

    /** Whether the file exists anywhere: locally or in the launcher's download list. */
    public static boolean exists(String path) {
        if (ServerAssets.handles(path)) {
            return ServerAssets.exists(path);
        }
        if (ServerItems.handles(path)) {
            return ServerItems.exists(path);
        }
        if (BadlionFiles.handles(path)) {
            return BadlionFiles.exists(path);
        }
        if (DawnFiles.handles(path)) {
            return DawnFiles.exists(path);
        }
        if (EssentialFiles.handles(path)) {
            return EssentialFiles.exists(path);
        }
        if (VeloFiles.handles(path)) {
            return VeloFiles.exists(path);
        }
        final Catalog catalog = Catalog.get();
        return existsLocally(path) || catalog != null && catalog.file(Catalog.stripNamespace(path)) != null;
    }

    private static Path ownCache() {
        return Config.dir().resolve("cache").resolve("assets").resolve("lunar");
    }

    private static byte[] download(String path) throws IOException {
        final Catalog catalog = Catalog.get();
        final Catalog.FileInfo info = catalog == null ? null : catalog.file(path);
        if (info == null) {
            throw new FileNotFoundException(path + " (not in jit_index)");
        }
        if (!Config.get().downloadMissingAssets) {
            throw new FileNotFoundException(path + " (not downloaded yet, and downloads are off)");
        }
        if (failedDownloads.contains(info.sha1) || info.size > MAX_DOWNLOAD) {
            throw new FileNotFoundException(path + " (download failed before)");
        }
        try {
            final byte[] data = Http.get(RemoteCatalog.cdnBase() + info.sha1).fetch(MAX_DOWNLOAD);
            final String sha1 = Hashes.sha1(data);
            if (!sha1.equalsIgnoreCase(info.sha1)) {
                throw new IOException("SHA-1 mismatch (got " + sha1 + ")");
            }
            final Path target = inside(ownCache(), path);
            if (target == null) {
                throw new IOException("bad path " + path);
            }
            Http.writeAtomically(target, data);
            if (Config.get().debug) {
                Clientmetics.LOGGER.info("Downloaded {} ({} bytes)", path, data.length);
            }
            return data;
        } catch (IOException e) {
            failedDownloads.add(info.sha1);
            throw new IOException("couldn't download " + path + ": " + e.getMessage(), e);
        }
    }

    /**
     * {@code name} under {@code base}, or null if it would leave it: names come from remote catalogues,
     * and an absolute or drive-relative one ({@code C:/...}, {@code /...}) escapes despite having no "..".
     */
    static Path inside(Path base, String name) {
        try {
            final Path root = base.toAbsolutePath().normalize();
            final Path file = root.resolve(name).normalize();
            return file.startsWith(root) && !file.equals(root) ? file : null;
        } catch (InvalidPathException e) {
            return null;
        }
    }

    /** A cosmetic file read from the network, at most {@link #MAX_DOWNLOAD} bytes. */
    static byte[] readLimited(InputStream in) throws IOException {
        return Http.readLimited(in, MAX_DOWNLOAD);
    }

}
