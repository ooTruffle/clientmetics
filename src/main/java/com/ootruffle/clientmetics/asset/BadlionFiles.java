package com.ootruffle.clientmetics.asset;

import com.ootruffle.clientmetics.Clientmetics;
import com.ootruffle.clientmetics.Config;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import javax.imageio.ImageIO;

/**
 * Badlion cape textures, baked into the ordinary 22×17 cape layout so the vanilla cape layer draws
 * them like Lunar/Dawn/Velo capes. Badlion's source art is a model atlas (a front design panel and a
 * plain back panel on a display stand), so both panels are copied at the atlas's own scale.
 */
public final class BadlionFiles {

    public static final String PREFIX = "badlion:";
    private static final String CAPE = PREFIX + "cape/";
    private static final String ATLAS = PREFIX + "atlas/";
    private static final String BASE = "https://cosmetics.badlion.net";
    private static final int MAX_DOWNLOAD = 8 * 1024 * 1024;

    // The design panels inside Badlion's 88×92 cape atlas (fractions of the atlas).
    public static final float ATLAS_FRONT_X = 0.0682F;
    public static final float ATLAS_FRONT_Y = 0.0652F;
    public static final float ATLAS_FRONT_W = 0.4205F;
    public static final float ATLAS_FRONT_H = 0.6413F;
    public static final float ATLAS_BACK_X = 0.5568F;

    private BadlionFiles() {}

    static boolean handles(String path) {
        return path.startsWith(PREFIX);
    }

    /** The texture path for a cape cosmetic ID, or null if it can't be one. */
    public static String capePath(int id) {
        return id <= 0 ? null : CAPE + id + ".png";
    }

    /** The raw 88×92 cape atlas, for Badlion's MD5 cape model. */
    public static String atlasPath(int id) {
        return id <= 0 ? null : ATLAS + id + ".png";
    }

    static boolean existsLocally(String path) {
        final Path file = cacheFile(path);
        return file != null && Files.isRegularFile(file);
    }

    static boolean exists(String path) {
        return cacheFile(path) != null;
    }

    static byte[] read(String path) throws IOException {
        final Path file = cacheFile(path);
        if (file == null) {
            throw new IOException("bad Badlion path " + path);
        }
        if (Files.isRegularFile(file)) {
            return Files.readAllBytes(file);
        }
        final int id = id(path);
        final BufferedImage source = downloadImage(id);
        final boolean atlas = path.startsWith(ATLAS);
        final BufferedImage out = atlas ? source : bake(source);
        Files.createDirectories(file.getParent());
        final Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        try (ByteArrayOutputStream png = new ByteArrayOutputStream()) {
            ImageIO.write(out, "png", png);
            Files.write(temporary, png.toByteArray());
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            Files.deleteIfExists(temporary);
            throw e;
        }
        if (Config.get().debug) {
            Clientmetics.LOGGER.info("{} Badlion cape {} ({}x{})", atlas ? "Cached" : "Baked", id,
                    out.getWidth(), out.getHeight());
        }
        return Files.readAllBytes(file);
    }

    /** Reads one entry from the local Badlion asset archive, or null if there isn't one. */
    static byte[] asset(String entry) {
        for (Path objects : BadlionCatalog.assetDirs()) {
            try (DirectoryStream<Path> jars = Files.newDirectoryStream(objects, "data*.jar")) {
                for (Path jar : jars) {
                    try (ZipFile zip = new ZipFile(jar.toFile())) {
                        final ZipEntry found = zip.getEntry(entry);
                        if (found == null) {
                            continue;
                        }
                        try (InputStream in = zip.getInputStream(found)) {
                            return in.readAllBytes();
                        }
                    } catch (IOException ignored) {
                        // Another chunk may hold it.
                    }
                }
            } catch (IOException ignored) {
                // Try the next install.
            }
        }
        return null;
    }

    private static BufferedImage downloadImage(int id) throws IOException {
        final String[] candidates = {
                BASE + "/cloak/" + id + "/cloak_" + id + "-0.png",
                BASE + "/cloak/cloak_" + id + ".png",
                "https://forward-of.badlion.net/capes/" + id + ".png",
        };
        IOException last = null;
        for (String candidate : candidates) {
            try {
                final BufferedImage image = ImageIO.read(new ByteArrayInputStream(download(candidate)));
                if (image != null) {
                    return image;
                }
            } catch (IOException e) {
                last = e;
            }
        }
        throw last != null ? last : new IOException("no cape texture for " + id);
    }

    /**
     * Copies the cape's front and back panels from Badlion's atlas into the ordinary 22×17 cape
     * layout. The atlas is 88×92 (or a multiple, usually 704×736), with a presentation frame and a
     * display stand; the two design panels are the rectangles inside that frame. The output keeps
     * the source's scale, so a 704×736 cape bakes to 176×136 rather than losing its detail to
     * 22×17 (the cape layer scales it back up through {@link Textures}).
     */
    private static BufferedImage bake(BufferedImage source) {
        final int width = source.getWidth();
        final int height = source.getHeight();
        // The panel artwork inside the yellow presentation frame, as fractions of the atlas.
        final int frontX = Math.round(width * ATLAS_FRONT_X);
        final int frontY = Math.round(height * ATLAS_FRONT_Y);
        final int frontW = Math.round(width * ATLAS_FRONT_W);
        final int frontH = Math.round(height * ATLAS_FRONT_H);
        final int backX = Math.round(width * ATLAS_BACK_X);
        final int backY = Math.round(height * 0.0652F);
        final int backW = Math.round(width * 0.4205F);
        final int backH = Math.round(height * 0.6413F);

        // Badlion's atlas is 88x92 at 1x; keep its scale so detailed capes stay detailed.
        final int scale = Math.max(1, Math.min(8, Math.round(width / 88F)));
        final int cellW = 10 * scale;
        final int cellH = 16 * scale;
        final BufferedImage out = new BufferedImage(22 * scale, 17 * scale, BufferedImage.TYPE_INT_ARGB);
        final BufferedImage front = scaleRegion(source, frontX, frontY, frontW, frontH, cellW, cellH);
        final BufferedImage back = scaleRegion(source, backX, backY, backW, backH, cellW, cellH);
        for (int y = 0; y < cellH; y++) {
            for (int x = 0; x < cellW; x++) {
                out.setRGB(x, y, front.getRGB(x, y));
                out.setRGB(11 * scale + x, y, back.getRGB(x, y));
            }
        }
        // One source pixel of edge around each panel, at the atlas's scale.
        final int edgeArgb = average(source, frontX, frontY, frontW, frontH).getRGB();
        for (int y = 0; y < 17 * scale; y++) {
            for (int x = 10 * scale; x < 11 * scale; x++) {
                out.setRGB(x, y, edgeArgb);
            }
            for (int x = 21 * scale; x < 22 * scale; x++) {
                out.setRGB(x, y, edgeArgb);
            }
        }
        final int backEdge = average(source, backX, backY, backW, backH).getRGB();
        for (int y = 16 * scale; y < 17 * scale; y++) {
            for (int x = 0; x < 22 * scale; x++) {
                out.setRGB(x, y, backEdge);
            }
        }
        return out;
    }

    private static BufferedImage scaleRegion(BufferedImage source, int x, int y, int w, int h, int outW, int outH) {
        final BufferedImage out = new BufferedImage(outW, outH, BufferedImage.TYPE_INT_ARGB);
        final Graphics2D graphics = out.createGraphics();
        graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        final int sx = Math.max(0, Math.min(source.getWidth() - 1, x));
        final int sy = Math.max(0, Math.min(source.getHeight() - 1, y));
        final int sw = Math.max(1, Math.min(source.getWidth() - sx, w));
        final int sh = Math.max(1, Math.min(source.getHeight() - sy, h));
        graphics.drawImage(source, 0, 0, outW, outH, sx, sy, sx + sw, sy + sh, null);
        graphics.dispose();
        return out;
    }

    private static Color average(BufferedImage image, int x, int y, int w, int h) {
        long r = 0, g = 0, b = 0, count = 0;
        for (int py = y; py < y + h; py += 4) {
            for (int px = x; px < x + w; px += 4) {
                final int argb = image.getRGB(Math.min(px, image.getWidth() - 1), Math.min(py, image.getHeight() - 1));
                if ((argb >>> 24) < 32) {
                    continue;
                }
                r += (argb >> 16) & 0xFF;
                g += (argb >> 8) & 0xFF;
                b += argb & 0xFF;
                count++;
            }
        }
        if (count == 0) {
            return new Color(0x8A, 0x4A, 0x12);
        }
        return new Color((int) (r / count), (int) (g / count), (int) (b / count));
    }

    private static Path cacheFile(String path) {
        final int id = id(path);
        if (id <= 0) {
            return null;
        }
        // Bumping the cape version invalidates previously baked crops. The atlas is not baked, so
        // its cache name doesn't change with the bake.
        final String name = path.startsWith(ATLAS) ? id + "-atlas.png" : id + "-v3.png";
        return Config.dir().resolve("cache").resolve("badlion").resolve(name);
    }

    private static int id(String path) {
        final String prefix;
        if (path.startsWith(CAPE)) {
            prefix = CAPE;
        } else if (path.startsWith(ATLAS)) {
            prefix = ATLAS;
        } else {
            return -1;
        }
        final String name = path.substring(prefix.length());
        final String digits = name.endsWith(".png") ? name.substring(0, name.length() - 4) : name;
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static byte[] download(String url) throws IOException {
        final HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(15_000);
        connection.setReadTimeout(20_000);
        connection.setRequestProperty("User-Agent", "Clientmetics");
        connection.setInstanceFollowRedirects(true);
        try {
            final int status = connection.getResponseCode();
            if (status != 200) {
                throw new IOException("HTTP " + status + " for " + url);
            }
            try (InputStream in = connection.getInputStream()) {
                final ByteArrayOutputStream out = new ByteArrayOutputStream();
                final byte[] buffer = new byte[8192];
                int total = 0;
                int read;
                while ((read = in.read(buffer)) != -1) {
                    total += read;
                    if (total > MAX_DOWNLOAD) {
                        throw new IOException("too large: " + url);
                    }
                    out.write(buffer, 0, read);
                }
                return out.toByteArray();
            }
        } finally {
            connection.disconnect();
        }
    }
}
