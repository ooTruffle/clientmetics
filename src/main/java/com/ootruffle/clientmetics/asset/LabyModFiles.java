package com.ootruffle.clientmetics.asset;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ootruffle.clientmetics.Config;
import com.ootruffle.clientmetics.cosmetic.LocalUnlock;
import com.ootruffle.clientmetics.net.LunarSocket;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;
import net.fabricmc.loader.api.FabricLoader;

/** Read-only access to LabyMod's CDN. All methods that fetch files run on workers. */
public final class LabyModFiles {
    public static final String PREFIX = "labymod:";
    public static final long RETRY_MS = 60_000;
    private static final Path OFFLINE_CATALOG = offlineDirectory();
    public static final UUID FIXTURE_CAPE = UUID.fromString("3a440181-e057-46ae-ad79-79873f03ddbe");
    private static final URI BASE = URI.create("https://dl.labymod.net");
    private static final int MAX_REDIRECTS = 4;
    private static final int MAX_JSON_BYTES = 4 * 1024 * 1024;
    private static final int MAX_PNG_BYTES = 12 * 1024 * 1024;
    private static final int MAX_PIXELS = 8 * 1024 * 1024;
    private static final int MAX_ANIMATED_PIXELS = 16 * 1024 * 1024;
    private static final int MAX_FRAMES = 128;
    private static final Pattern TEXTURE_DIRECTORY = Pattern.compile("[a-zA-Z0-9_-]{1,80}");
    private static final Pattern TEXTURE_ID = Pattern.compile("[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");
    private static final Set<String> MISSING_ASSETS = ConcurrentHashMap.newKeySet();
    private static final AtomicLong PAUSE_UNTIL = new AtomicLong();

    private LabyModFiles() {}

    private static Path offlineDirectory() {
        final String directory = System.getenv("CLIENTMETICS_LABY_CATALOG");
        if (directory != null && !directory.isBlank()
                && (LocalUnlock.ENABLED || FabricLoader.getInstance().isDevelopmentEnvironment())) {
            return Path.of(directory).toAbsolutePath().normalize();
        }
        if (LocalUnlock.ENABLED) {
            final Path defaultFixture = Config.dir().resolve("labymod-fixture").toAbsolutePath().normalize();
            if (Files.isRegularFile(defaultFixture.resolve("cosmetics/index.json"))) {
                return defaultFixture;
            }
        }
        return null;
    }

    public static boolean catalogPreview() {
        return LocalUnlock.ENABLED || offlineCatalog();
    }

    public static boolean offlineCatalog() {
        return OFFLINE_CATALOG != null;
    }

    public static boolean hasPreviewAssets(int id, String texture) {
        return Files.isRegularFile(fixturePath("/cosmetics/" + id + "/geo.json"))
                && (texture == null || Files.isRegularFile(fixturePath(texture.substring(PREFIX.length(), texture.indexOf('#')))));
    }

    public static boolean hasFixtureCape() {
        return Files.isRegularFile(fixturePath("/capes/" + FIXTURE_CAPE));
    }

    private static Path fixturePath(String path) {
        return OFFLINE_CATALOG.resolve(path.substring(1)).normalize();
    }

    public static JsonObject userdata(UUID uuid) throws IOException {
        // Use one cache key per five-minute window for nearby players.
        final long window = 5 * 60_000L;
        return userdata(uuid, System.currentTimeMillis() / window * window);
    }

    public static JsonObject freshUserdata(UUID uuid) throws IOException {
        return userdata(uuid, System.currentTimeMillis());
    }

    private static JsonObject userdata(UUID uuid, long time) throws IOException {
        if (offlineCatalog()) {
            return null;
        }
        // The newer endpoint honours the cache key directly, without passing through the old redirect.
        return json(get(URI.create("https://laby.net/api/v3/user/" + uuid + "/userdata?t=" + time), 64 * 1024));
    }

    static JsonObject catalog() throws IOException {
        return assetJson("/cosmetics/index.json");
    }

    public static JsonObject geometry(int id) throws IOException {
        return assetJson("/cosmetics/" + id + "/geo.json");
    }

    public static JsonObject animation(int id) throws IOException {
        return assetJson("/cosmetics/" + id + "/animation.json");
    }

    public static String cape(UUID uuid) {
        return PREFIX + "/capes/" + uuid;
    }

    static String textureId(String value) {
        final String normalised = value.trim().toLowerCase(Locale.ROOT);
        if (TEXTURE_ID.matcher(normalised).matches()) {
            return normalised;
        }
        if (!normalised.matches("[0-9a-f]{32}")) {
            return null;
        }
        return normalised.substring(0, 8) + "-" + normalised.substring(8, 12) + "-"
                + normalised.substring(12, 16) + "-" + normalised.substring(16, 20) + "-" + normalised.substring(20);
    }

    static String texture(String directory, String uuid, int frameWidth, int frameHeight, int delay) {
        if (!TEXTURE_DIRECTORY.matcher(directory).matches()) {
            return null;
        }
        return PREFIX + "/textures/" + directory + "/" + uuid + "#" + frameWidth + ":" + frameHeight + ":" + delay;
    }

    static Textures.Decoded decode(String path, Textures.Kind kind) throws IOException {
        final int hash = path.indexOf('#');
        final String urlPath = path.substring(PREFIX.length(), hash < 0 ? path.length() : hash);
        final byte[] data = asset(urlPath, MAX_PNG_BYTES);
        if (data == null) {
            return null;
        }
        // Check the PNG header before decoding so a small response cannot allocate an oversized image.
        final ByteBuffer header = ByteBuffer.wrap(data);
        if (data.length < 24 || header.getLong() != 0x89504e470d0a1a0aL
                || header.getLong() != 0x0000000d49484452L) {
            throw new IllegalArgumentException("invalid LabyMod PNG");
        }
        final int width = header.getInt(16);
        final int height = header.getInt(20);
        if (width <= 0 || height <= 0 || width > 16_384 || height > 16_384) {
            throw new IllegalArgumentException("oversized LabyMod PNG");
        }
        int frameHeight = height;
        int delay = 0;
        if (kind == Textures.Kind.MODEL && hash >= 0) {
            final String[] layout = path.substring(hash + 1).split(":");
            final int aspectWidth = Integer.parseInt(layout[0]);
            final int aspectHeight = Integer.parseInt(layout[1]);
            final long rowHeight = aspectWidth > 0 ? (long) width * aspectHeight / aspectWidth : 0;
            if (rowHeight > 0 && rowHeight < height && height % rowHeight == 0) {
                frameHeight = (int) rowHeight;
                delay = Integer.parseInt(layout[2]);
            }
        }
        final int frames = height / frameHeight;
        if (frames > MAX_FRAMES) {
            throw new IllegalArgumentException("too many LabyMod texture frames");
        }
        // High-resolution strips such as the portal cloaks can exceed the static texture budget.
        if ((long) width * height > (frames > 1 ? MAX_ANIMATED_PIXELS : MAX_PIXELS)
                || (long) width * frameHeight > MAX_PIXELS) {
            throw new IllegalArgumentException("oversized LabyMod PNG");
        }
        final var image = Textures.readImage(path, data);
        if (kind == Textures.Kind.CLOAK) {
            return new Textures.Decoded(new BufferedImage[]{Textures.toCapeLayout(image)}, 1);
        }
        if (frames == 1) {
            return new Textures.Decoded(new BufferedImage[]{image}, 1);
        }
        final var images = new BufferedImage[frames];
        final int[] delays = new int[frames];
        Arrays.fill(delays, delay);
        for (int i = 0; i < frames; i++) {
            images[i] = image.getSubimage(0, i * frameHeight, width, frameHeight);
        }
        return new Textures.Decoded(images, delays);
    }

    private static JsonObject assetJson(String path) throws IOException {
        return json(asset(path, MAX_JSON_BYTES));
    }

    private static JsonObject json(byte[] bytes) {
        return bytes == null ? null : new JsonParser().parse(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private static byte[] asset(String path, int maxBytes) throws IOException {
        if (MISSING_ASSETS.contains(path)) {
            return null;
        }
        final byte[] bytes = get(path, maxBytes);
        if (bytes == null) {
            MISSING_ASSETS.add(path);
        }
        return bytes;
    }

    private static byte[] get(String path, int maxBytes) throws IOException {
        if (offlineCatalog()) {
            final Path file = fixturePath(path);
            if (!file.startsWith(OFFLINE_CATALOG) || !Files.isRegularFile(file)) {
                return null;
            }
            try (InputStream stream = Files.newInputStream(file)) {
                return readLimited(stream, maxBytes);
            }
        }
        return get(BASE.resolve(path), maxBytes);
    }

    private static byte[] get(URI target, int maxBytes) throws IOException {
        if (System.currentTimeMillis() < PAUSE_UNTIL.get()) {
            throw new IOException("LabyMod requests paused");
        }

        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            if (!isLabyModHttps(target)) {
                throw new IOException("unexpected LabyMod asset host");
            }
            final HttpURLConnection request = (HttpURLConnection) target.toURL().openConnection();
            request.setConnectTimeout(5_000);
            request.setReadTimeout(8_000);
            request.setInstanceFollowRedirects(false);
            request.setRequestProperty("User-Agent",
                    LunarSocket.USER_AGENT + " https://github.com/ooTruffle/clientmetics");
            try {
                final int status = request.getResponseCode();
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    final String location = request.getHeaderField("Location");
                    if (location == null) {
                        throw new IOException("LabyMod redirect has no location");
                    }
                    target = target.resolve(location);
                    continue;
                }
                if (status == 404) {
                    return null;
                }
                if (status == 429 || status == 503) {
                    PAUSE_UNTIL.set(System.currentTimeMillis() + RETRY_MS);
                }
                if (status != 200) {
                    throw new IOException("LabyMod HTTP " + status);
                }
                try (InputStream stream = request.getInputStream()) {
                    return readLimited(stream, maxBytes);
                }
            } finally {
                request.disconnect();
            }
        }
        throw new IOException("too many LabyMod redirects");
    }

    private static byte[] readLimited(InputStream stream, int maxBytes) throws IOException {
        final byte[] bytes = stream.readNBytes(maxBytes + 1);
        if (bytes.length > maxBytes) {
            throw new IllegalArgumentException("oversized LabyMod response");
        }
        return bytes;
    }

    private static boolean isLabyModHttps(URI target) {
        if (!"https".equalsIgnoreCase(target.getScheme()) || target.getHost() == null
                || target.getUserInfo() != null || (target.getPort() != -1 && target.getPort() != 443)) {
            return false;
        }
        final String host = target.getHost().toLowerCase(Locale.ROOT);
        return host.equals("laby.net") || host.endsWith(".laby.net")
                || host.equals("labymod.net") || host.endsWith(".labymod.net");
    }
}
