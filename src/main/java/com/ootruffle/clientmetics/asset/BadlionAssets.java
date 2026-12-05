package com.ootruffle.clientmetics.asset;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ootruffle.clientmetics.Clientmetics;
import com.ootruffle.clientmetics.Config;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Badlion's own cape model and animations. The files live in one of Badlion's public asset
 * chunks; this reads them from {@code client-jars.badlion.net} so the mod doesn't depend on a local
 * Badlion install, and refreshes the index when Badlion updates. The 50 MB chunk is downloaded
 * once and cached; the extracted files are cached too.
 */
public final class BadlionAssets {

    private static final String BASE = "https://client-jars.badlion.net/common-assets-v2";
    private static final String FALLBACK_INDEX =
            "PRODUCTION3-v4.0.1-c8217fe-PRODUCTION3-2014-assets.json";
    private static final int MAX_INDEX = 8 * 1024 * 1024;
    private static final int MAX_CHUNK = 96 * 1024 * 1024;
    private static final long INDEX_MAX_AGE_MS = 6 * 60 * 60 * 1000L;

    private static final Map<String, byte[]> MEMORY = new ConcurrentHashMap<>();
    private static final Object LOCK = new Object();
    private static JsonObject index;

    private BadlionAssets() {}

    /** One asset file's bytes: the local Badlion install when present, else Badlion's server. */
    public static byte[] file(String entry) {
        final byte[] cached = MEMORY.get(entry);
        if (cached != null) {
            return cached;
        }
        synchronized (LOCK) {
            final byte[] again = MEMORY.get(entry);
            if (again != null) {
                return again;
            }
            // Local first: the file is already on disk and the cape can render immediately. The
            // server is the fallback for installs that don't have Badlion's chunks.
            final byte[] local = BadlionFiles.asset(entry);
            if (local != null) {
                MEMORY.put(entry, local);
                return local;
            }
            byte[] bytes = null;
            try {
                bytes = remote(entry);
            } catch (Exception e) {
                if (Config.get().debug) {
                    Clientmetics.LOGGER.info("Badlion asset {} not fetched: {}", entry, e.toString());
                }
            }
            if (bytes != null) {
                MEMORY.put(entry, bytes);
            }
            return bytes;
        }
    }

    private static byte[] remote(String entry) throws IOException {
        final JsonObject file = findFile(entry);
        if (file == null) {
            return null;
        }
        final String hash = file.get("hash").getAsString();
        final Path extracted = Config.dir().resolve("cache").resolve("badlion").resolve("assets").resolve(hash);
        if (Files.isRegularFile(extracted)) {
            return Files.readAllBytes(extracted);
        }
        final int chunkId = file.get("chunkId").getAsInt();
        final String chunkHash = file.get("chunkHash").getAsString();
        final Path chunk = Config.dir().resolve("cache").resolve("badlion").resolve("chunks")
                .resolve(chunkHash + "-" + chunkId + ".zip");
        if (!Files.isRegularFile(chunk)) {
            Files.createDirectories(chunk.getParent());
            final String url = BASE + "/assets/chunks/" + chunkHash + "-" + chunkId + ".zip";
            Clientmetics.LOGGER.info("Downloading Badlion cape assets once ({})", url);
            final byte[] data = download(url, MAX_CHUNK);
            final Path temporary = chunk.resolveSibling(chunk.getFileName() + ".tmp");
            Files.write(temporary, data);
            Files.move(temporary, chunk, StandardCopyOption.REPLACE_EXISTING);
        }
        try (ZipFile zip = new ZipFile(chunk.toFile())) {
            final ZipEntry zipEntry = zip.getEntry(entry);
            if (zipEntry == null) {
                return null;
            }
            byte[] bytes;
            try (InputStream in = zip.getInputStream(zipEntry)) {
                bytes = in.readAllBytes();
            }
            Files.createDirectories(extracted.getParent());
            Files.write(extracted, bytes);
            return bytes;
        } catch (IOException e) {
            Files.deleteIfExists(chunk);
            throw e;
        }
    }

    /** The index entry for this path, with its chunk id/hash added. */
    private static JsonObject findFile(String entry) throws IOException {
        final JsonObject root = index();
        final JsonArray chunks = root.getAsJsonArray("chunkData");
        for (int i = 0; i < chunks.size(); i++) {
            final JsonObject chunk = chunks.get(i).getAsJsonObject();
            final JsonArray files = chunk.getAsJsonArray("files");
            for (int j = 0; j < files.size(); j++) {
                final JsonObject file = files.get(j).getAsJsonObject();
                if (entry.equals(file.get("absolutePath").getAsString())) {
                    file.addProperty("chunkId", chunk.get("chunkId").getAsInt());
                    file.addProperty("chunkHash", chunk.get("chunkHash").getAsString());
                    return file;
                }
            }
        }
        return null;
    }

    private static JsonObject index() throws IOException {
        if (index != null) {
            return index;
        }
        final Path cache = Config.dir().resolve("cache").resolve("badlion").resolve("remote-index.json");
        final Path marker = cache.resolveSibling("remote-index.name");
        final String name = indexName();
        final boolean fresh = Files.isRegularFile(cache) && Files.isRegularFile(marker)
                && name.equals(new String(Files.readAllBytes(marker), StandardCharsets.UTF_8).trim())
                && System.currentTimeMillis() - Files.getLastModifiedTime(cache).toMillis() < INDEX_MAX_AGE_MS;
        String json = null;
        if (!fresh) {
            try {
                json = new String(download(BASE + "/" + name, MAX_INDEX), StandardCharsets.UTF_8);
                Files.createDirectories(cache.getParent());
                Files.write(cache, json.getBytes(StandardCharsets.UTF_8));
                Files.write(marker, name.getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
                if (Files.isRegularFile(cache)) {
                    json = new String(Files.readAllBytes(cache), StandardCharsets.UTF_8);
                } else {
                    throw e;
                }
            }
        } else {
            json = new String(Files.readAllBytes(cache), StandardCharsets.UTF_8);
        }
        index = new JsonParser().parse(json).getAsJsonObject();
        return index;
    }

    /** The index file name for the version the local Badlion install uses, else a known one. */
    private static String indexName() {
        try {
            final Path local = java.nio.file.Paths.get(System.getenv("APPDATA"), ".minecraft", "assets",
                    "blclient", "assets.json");
            if (Files.isRegularFile(local)) {
                final JsonObject root = new JsonParser()
                        .parse(new String(Files.readAllBytes(local), StandardCharsets.UTF_8)).getAsJsonObject();
                return root.get("buildType").getAsString() + "-" + root.get("version").getAsString()
                        + "-" + root.get("id").getAsInt() + "-assets.json";
            }
        } catch (Exception ignored) {
            // No local install: use the known index.
        }
        return FALLBACK_INDEX;
    }

    private static byte[] download(String url, int max) throws IOException {
        final HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(30000);
        connection.setRequestProperty("User-Agent", "Clientmetics/1.1.7");
        connection.setInstanceFollowRedirects(true);
        try {
            final int status = connection.getResponseCode();
            if (status != 200) {
                throw new IOException("HTTP " + status + " for " + url);
            }
            try (InputStream in = connection.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                final byte[] buffer = new byte[16 * 1024];
                int read;
                while ((read = in.read(buffer)) >= 0) {
                    out.write(buffer, 0, read);
                    if (out.size() > max) {
                        throw new IOException("asset larger than " + max + " bytes: " + url);
                    }
                }
                return out.toByteArray();
            }
        } finally {
            connection.disconnect();
        }
    }
}
