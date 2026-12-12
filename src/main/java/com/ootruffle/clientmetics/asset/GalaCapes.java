package com.ootruffle.clientmetics.asset;

import com.ootruffle.clientmetics.net.GalaApi;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.imageio.ImageIO;

/**
 * Gala Client capes, read the way PolyPlus reads them: each cape is a download (checked against
 * the catalogue's SHA-256) that is either a bare PNG or a zip holding {@code cape.png} (else the
 * first PNG that isn't a glow or index helper). An animated cape also has a {@code *.sheet} image:
 * whole frames of the cape's size stacked downwards, at the {@code .<n>ms.sheet} pace in its name
 * (100 ms otherwise). Glow layers aren't drawn. Capes use the vanilla 64x32 layout at any scale,
 * so they go through the vanilla cape layer.
 */
public final class GalaCapes {

    public static final String PREFIX = "gala:";
    static final long RETRY_MS = 60_000;
    private static final int MAX_DOWNLOAD_BYTES = 16 * 1024 * 1024;
    private static final int MAX_EXTRACTED_BYTES = 32 * 1024 * 1024;
    private static final int MAX_ENTRIES = 16;
    private static final long MAX_FRAME_PIXELS = 1024L * 512;
    private static final int MAX_FRAMES = 128;
    /** The vanilla cape layer draws at most this wide (64 x Textures' cloak scale). */
    private static final int MAX_WIDTH = 512;
    private static final int DEFAULT_MS = 100;
    private static final Pattern PACE = Pattern.compile("\\.(\\d{1,6})ms\\.sheet$", Pattern.CASE_INSENSITIVE);
    private static final String[] HELPER_SUFFIXES = {"_glow.png", ".glow.png", "_emissive.png", ".emissive.png", ".idx.png"};
    private static final long CATALOGUE_MS = 10 * 60_000;

    /** Cosmetics seen outside the public catalogue (your own unlisted ones, from the wardrobe). */
    private static final Map<Integer, GalaApi.Cosmetic> KNOWN = new ConcurrentHashMap<>();
    private static Map<Integer, GalaApi.Cosmetic> catalogue;
    private static long catalogueAt;

    private GalaCapes() {}

    public static String path(int id) {
        return PREFIX + id;
    }

    /** Remembers cosmetics the wardrobe saw, so unlisted ones (not in the public catalogue) can be drawn too. */
    public static void remember(Iterable<GalaApi.Cosmetic> cosmetics) {
        for (GalaApi.Cosmetic cosmetic : cosmetics) {
            KNOWN.put(cosmetic.id(), cosmetic);
        }
    }

    /** The catalogue entry for this id, or null; fetches the catalogue when it's older than ten minutes. */
    public static GalaApi.Cosmetic cosmetic(int id) throws IOException {
        final GalaApi.Cosmetic known = KNOWN.get(id);
        if (known != null) {
            return known;
        }
        return catalogue().get(id);
    }

    /** The catalogue if it was already fetched, without fetching (for names in listings). */
    public static GalaApi.Cosmetic cached(int id) {
        final GalaApi.Cosmetic known = KNOWN.get(id);
        if (known != null) {
            return known;
        }
        synchronized (GalaCapes.class) {
            return catalogue == null ? null : catalogue.get(id);
        }
    }

    public static synchronized Map<Integer, GalaApi.Cosmetic> catalogue() throws IOException {
        final long now = System.currentTimeMillis();
        if (catalogue == null || now - catalogueAt >= CATALOGUE_MS) {
            catalogue = GalaApi.catalogue();
            catalogueAt = now;
        }
        return catalogue;
    }

    static Textures.Decoded decode(String path) throws IOException {
        final int id;
        try {
            id = Integer.parseInt(path.substring(PREFIX.length()));
        } catch (NumberFormatException e) {
            return null;
        }
        final GalaApi.Cosmetic cosmetic = cosmetic(id);
        if (cosmetic == null || !"cape".equals(cosmetic.type())) {
            return null;
        }
        final byte[] bytes = GalaApi.download(cosmetic, MAX_DOWNLOAD_BYTES);
        final Map<String, byte[]> files = isZip(bytes) ? unzip(bytes) : Map.of("asset.png", bytes);
        String cape = null;
        String sheet = null;
        for (String name : files.keySet()) {
            final String lower = name.toLowerCase(Locale.ROOT);
            if (lower.endsWith(".sheet")) {
                sheet = sheet == null ? name : sheet;
            } else if (lower.endsWith(".png") && Arrays.stream(HELPER_SUFFIXES).noneMatch(lower::endsWith)) {
                if (cape == null || lower.equals("cape.png") || lower.endsWith("/cape.png")) {
                    cape = name;
                }
            }
        }
        if (cape == null) {
            throw new IOException("Gala cape " + id + " has no texture");
        }
        final BufferedImage image = read(files.get(cape), id);
        if ((long) image.getWidth() * image.getHeight() > MAX_FRAME_PIXELS) {
            throw new IOException("Gala cape " + id + " is too big");
        }
        BufferedImage[] frames = {image};
        int frameMs = DEFAULT_MS;
        if (sheet != null) {
            final BufferedImage strip = read(files.get(sheet), id);
            final int count = strip.getWidth() == image.getWidth() && strip.getHeight() % image.getHeight() == 0
                    ? strip.getHeight() / image.getHeight() : 0;
            if (count >= 2 && count <= MAX_FRAMES) {
                frames = new BufferedImage[count];
                for (int i = 0; i < count; i++) {
                    frames[i] = strip.getSubimage(0, i * image.getHeight(), image.getWidth(), image.getHeight());
                }
                final Matcher pace = PACE.matcher(sheet);
                if (pace.find()) {
                    final int asked = Integer.parseInt(pace.group(1));
                    frameMs = asked >= 50 && asked <= 5_000 ? asked : DEFAULT_MS;
                }
            }
        }
        final int[] timing = new int[frames.length];
        for (int i = 0; i < frames.length; i++) {
            frames[i] = fit(frames[i]);
            timing[i] = frameMs;
        }
        return new Textures.Decoded(frames, timing);
    }

    private static boolean isZip(byte[] bytes) {
        return bytes.length >= 4 && bytes[0] == 'P' && bytes[1] == 'K' && bytes[2] == 3 && bytes[3] == 4;
    }

    private static Map<String, byte[]> unzip(byte[] bytes) throws IOException {
        final Map<String, byte[]> files = new LinkedHashMap<>();
        int entries = 0;
        long expanded = 0;
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (ZipEntry entry; (entry = in.getNextEntry()) != null; ) {
                if (++entries > MAX_ENTRIES) {
                    throw new IOException("too many files in a Gala cape");
                }
                final byte[] data = in.readNBytes(MAX_EXTRACTED_BYTES + 1);
                expanded += data.length;
                if (expanded > MAX_EXTRACTED_BYTES) {
                    throw new IOException("Gala cape expands past its size limit");
                }
                final String name = entry.getName().replace('\\', '/');
                final String file = name.substring(name.lastIndexOf('/') + 1);
                if (!entry.isDirectory() && !file.startsWith("._")) {
                    files.put(name, data);
                }
            }
        }
        return files;
    }

    private static BufferedImage read(byte[] data, int id) throws IOException {
        final BufferedImage image = ImageIO.read(new ByteArrayInputStream(data));
        if (image == null) {
            throw new IOException("Gala cape " + id + " has an unreadable image");
        }
        return image;
    }

    /** Copies a frame into ARGB, scaled down to what the vanilla cape layer can show. */
    private static BufferedImage fit(BufferedImage frame) {
        final int width = Math.min(frame.getWidth(), MAX_WIDTH);
        final int height = Math.max(1, frame.getHeight() * width / frame.getWidth());
        final BufferedImage out = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        final Graphics2D graphics = out.createGraphics();
        try {
            if (width != frame.getWidth()) {
                graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            }
            graphics.drawImage(frame, 0, 0, width, height, null);
        } finally {
            graphics.dispose();
        }
        return out;
    }
}
