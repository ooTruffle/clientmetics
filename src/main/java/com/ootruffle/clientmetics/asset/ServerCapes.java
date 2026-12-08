package com.ootruffle.clientmetics.asset;

import com.ootruffle.clientmetics.Clientmetics;
import com.ootruffle.clientmetics.Config;
import com.ootruffle.clientmetics.net.RecolourApi;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;

/**
 * Capes uploaded to the Clientmetics server (with {@code server/upload-cape.mjs}) and handed out
 * to players by it. A cape is the vanilla 64x32 layout at any scale, or a strip of such frames from
 * top to bottom played at the cape's fps.
 * <p>
 * The texture path is {@code cmcape:<id>@<sha256>@<fps>}, so a re-uploaded cape is a new texture;
 * the fps has an {@code s} after it for a smooth cape (drawn with linear filtering).
 * Recoloured, it goes on with {@code @<mask sha256 or ->@<colours>}, the colours being each
 * section's (see {@link RecolourApi.Cape#colourKey(int)}) as {@code rrggbb} or {@code -}, by commas.
 * A mask's sections are its opaque colours, numbered by where they first show up row by row.
 * PNGs are kept in {@code config/clientmetics/server-capes/<sha256>.png} and checked against the
 * hash the server gave, both on download and when read back.
 */
public final class ServerCapes {

    public static final String PREFIX = "cmcape:";
    /** A download that failed (or a cape changed mid-download) is tried again after this long. */
    static final long RETRY_MS = 60_000;
    private static final int MAX_FRAMES = 64;

    private ServerCapes() {}

    /** The texture path for this cape. */
    public static String path(RecolourApi.Cape cape) {
        return PREFIX + cape.id() + "@" + cape.hash() + "@" + cape.fps() + (cape.smooth() ? "s" : "");
    }

    /**
     * The colour of this cape's icon on the wardrobe card: the one set on the server, else its
     * outside's (the average of its first frame's back face). RGB, or -1 while it loads (or if it can't).
     */
    public static int swatch(RecolourApi.Cape cape) {
        if (cape.swatch() >= 0) {
            return cape.swatch();
        }
        final Integer rgb = Assets.get("cape-swatch", path(cape), key -> {
            final BufferedImage image = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(png(cape.id(), cape.hash())));
            if (image == null) {
                return null;
            }
            final int scale = Math.max(1, image.getWidth() / 64);
            long r = 0, g = 0, b = 0, n = 0;
            for (int y = scale; y < 17 * scale && y < image.getHeight(); y++) {
                for (int x = scale; x < 11 * scale && x < image.getWidth(); x++) {
                    final int argb = image.getRGB(x, y);
                    if ((argb >>> 24) < 128) {
                        continue;
                    }
                    r += (argb >> 16) & 0xFF;
                    g += (argb >> 8) & 0xFF;
                    b += argb & 0xFF;
                    n++;
                }
            }
            return n == 0 ? 0x808080 : (int) (r / n) << 16 | (int) (g / n) << 8 | (int) (b / n);
        }, RETRY_MS);
        return rgb == null ? -1 : rgb;
    }

    /** The texture path for this player's cape in the colours they picked. */
    public static String path(RecolourApi.Cape cape, java.util.UUID uuid) {
        return coloured(cape, key -> com.ootruffle.clientmetics.cosmetic.Recolours.colour(uuid, key));
    }

    /**
     * The cape at this texture path in the colours you picked, if it's one of yours that's
     * recolourable (for the wardrobe's previews, which draw it by path), else the path as it is.
     */
    public static String ownPath(String path) {
        if (path == null || !path.startsWith(PREFIX) || !Config.get().recolours) {
            return path;
        }
        for (RecolourApi.Cape cape : com.ootruffle.clientmetics.cosmetic.Recolours.availableCapes()) {
            if (path(cape).equals(path)) {
                return coloured(cape, key -> {
                    final Integer rgb = com.ootruffle.clientmetics.cosmetic.Recolours.own(key);
                    return rgb == null ? -1 : rgb & 0xFFFFFF;
                });
            }
        }
        return path;
    }

    private static String coloured(RecolourApi.Cape cape, java.util.function.ToIntFunction<String> colourOf) {
        if (!cape.recolourable()) {
            return path(cape);
        }
        final int sections = cape.mask() == null ? 1 : RecolourApi.Cape.MAX_SECTIONS;
        final StringBuilder colours = new StringBuilder();
        boolean any = false;
        for (int i = 0; i < sections; i++) {
            final int rgb = colourOf.applyAsInt(cape.colourKey(i));
            any |= rgb >= 0;
            colours.append(i == 0 ? "" : ",").append(rgb >= 0 ? String.format("%06x", rgb & 0xFFFFFF) : "-");
        }
        return any ? path(cape) + "@" + (cape.mask() == null ? "-" : cape.mask()) + "@" + colours : path(cape);
    }

    /**
     * How many sections this cape recolours in (its mask's colours, or 1 for the whole cape without
     * one); 0 if it isn't recolourable, or -1 while its mask loads (or if it can't).
     */
    public static int sections(RecolourApi.Cape cape) {
        if (!cape.recolourable()) {
            return 0;
        }
        if (cape.mask() == null) {
            return 1;
        }
        final Integer n = Assets.get("cape-mask-sections", cape.id() + "@" + cape.mask(), key -> {
            final BufferedImage mask = Textures.readImage(key, maskPng(cape.id(), cape.mask()));
            return sectionColours(mask).length;
        }, RETRY_MS);
        return n == null ? -1 : n;
    }

    /**
     * Mask colours this close (red, green and blue differences added up) are one section: an
     * anti-aliased or resized mask has many shades of each colour along its edges.
     */
    private static final int SAME_SECTION = 96;

    private static int distance(int a, int b) {
        return Math.abs(((a >> 16) & 0xFF) - ((b >> 16) & 0xFF)) + Math.abs(((a >> 8) & 0xFF) - ((b >> 8) & 0xFF))
                + Math.abs((a & 0xFF) - (b & 0xFF));
    }

    /** The section a mask colour belongs to: the one whose colour is closest. */
    private static int sectionOf(int rgb, int[] sections) {
        int best = 0;
        for (int i = 1; i < sections.length; i++) {
            if (distance(rgb, sections[i]) < distance(rgb, sections[best])) {
                best = i;
            }
        }
        return best;
    }

    /**
     * A mask's sections: its opaque colours (RGB), in the order they first show up row by row, a
     * colour close to one already seen counting as that one (see {@link #SAME_SECTION}).
     */
    private static int[] sectionColours(BufferedImage mask) {
        final int[] out = new int[RecolourApi.Cape.MAX_SECTIONS];
        int n = 0;
        for (int y = 0; y < mask.getHeight() && n < out.length; y++) {
            for (int x = 0; x < mask.getWidth() && n < out.length; x++) {
                final int argb = mask.getRGB(x, y);
                if ((argb >>> 24) < 128) {
                    continue;
                }
                final int rgb = argb & 0xFFFFFF;
                boolean seen = false;
                for (int i = 0; i < n; i++) {
                    seen |= distance(out[i], rgb) <= SAME_SECTION;
                }
                if (!seen) {
                    out[n++] = rgb;
                }
            }
        }
        return Arrays.copyOf(out, n);
    }

    /** Recolours a cape's frames (as uploaded, each {@code width x width/2}) in place. */
    private static void recolour(BufferedImage[] frames, String id, String maskHash, String coloursText) throws IOException {
        final String[] parts = coloursText.split(",");
        final int[] colours = new int[Math.min(parts.length, RecolourApi.Cape.MAX_SECTIONS)];
        for (int i = 0; i < colours.length; i++) {
            colours[i] = parts[i].matches("[0-9a-f]{6}") ? Integer.parseInt(parts[i], 16) : -1;
        }
        if ("-".equals(maskHash)) {
            if (colours.length > 0 && colours[0] >= 0) {
                Recolour.apply(frames, colours[0]);
            }
            return;
        }
        if (!maskHash.matches("[0-9a-f]{64}") || frames.length == 0) {
            return;
        }
        final BufferedImage mask = Textures.readImage(id + ".mask.png", maskPng(id, maskHash));
        final int w = frames[0].getWidth();
        final int h = frames[0].getHeight();
        // One mask for every frame, or the whole cape's: one per frame.
        final boolean perFrame = mask.getHeight() >= h * frames.length && frames.length > 1;
        if (mask.getWidth() != w || mask.getHeight() < h) {
            Clientmetics.LOGGER.warn("Cape {}'s mask is {}x{}, not {}x{}: leaving it as is", id, mask.getWidth(), mask.getHeight(), w, h);
            return;
        }
        final int[] sections = sectionColours(mask);
        if (sections.length == 0) {
            return;
        }
        final int[] argb = mask.getRGB(0, 0, w, mask.getHeight(), null, 0, w);
        // Each opaque mask pixel's section (the closest colour), or -1.
        final int[] section = new int[argb.length];
        for (int i = 0; i < argb.length; i++) {
            section[i] = (argb[i] >>> 24) >= 128 ? sectionOf(argb[i] & 0xFFFFFF, sections) : -1;
        }
        for (int s = 0; s < sections.length && s < colours.length; s++) {
            if (colours[s] < 0) {
                continue;
            }
            final boolean[][] masks = new boolean[perFrame ? frames.length : 1][w * h];
            for (int f = 0; f < masks.length; f++) {
                for (int i = 0; i < w * h; i++) {
                    masks[f][i] = section[f * w * h + i] == s;
                }
            }
            Recolour.fill(frames, colours[s], masks);
        }
    }

    static Textures.Decoded decode(String path) throws IOException {
        final String[] parts = path.substring(PREFIX.length()).split("@");
        if ((parts.length != 3 && parts.length != 5) || !parts[0].matches("[a-z0-9_-]{1,32}") || !parts[1].matches("[0-9a-f]{64}")
                || !parts[2].matches("[0-9]{1,3}s?")) {
            throw new IOException("bad server cape path " + path);
        }
        final String id = parts[0];
        final String hash = parts[1];
        final boolean smooth = parts[2].endsWith("s");
        final int fps = Math.max(1, Math.min(60, Integer.parseInt(smooth ? parts[2].substring(0, parts[2].length() - 1) : parts[2])));
        final BufferedImage image = Textures.readImage(path + ".png", png(id, hash, false));

        final int width = image.getWidth();
        final int frameHeight = width / 2;
        final int count = frameHeight > 0 && image.getHeight() % frameHeight == 0
                ? Math.min(MAX_FRAMES, image.getHeight() / frameHeight) : 0;
        if (count == 0) {
            // Not the expected layout (the server checks it, so only a stale cache): show it as is.
            final Textures.Decoded single = new Textures.Decoded(new BufferedImage[]{Textures.toCapeLayout(image)}, 1);
            single.smooth = smooth;
            return single;
        }
        final BufferedImage[] frames = new BufferedImage[count];
        for (int i = 0; i < count; i++) {
            frames[i] = image.getSubimage(0, i * frameHeight, width, frameHeight);
        }
        if (parts.length == 5) {
            recolour(frames, id, parts[3], parts[4]);
        }
        for (int i = 0; i < count; i++) {
            frames[i] = Textures.toCapeLayout(frames[i]);
        }
        final int[] timing = new int[count];
        Arrays.fill(timing, Math.max(1, 1000 / fps));
        final Textures.Decoded decoded = new Textures.Decoded(frames, timing);
        decoded.smooth = smooth;
        return decoded;
    }

    private static byte[] maskPng(String id, String hash) throws IOException {
        return png(id, hash, true);
    }

    private static byte[] png(String id, String hash) throws IOException {
        return png(id, hash, false);
    }

    /** A cape's PNG (or its mask's), from the cache or the server, checked against its hash. */
    private static byte[] png(String id, String hash, boolean mask) throws IOException {
        final Path file = Config.dir().resolve("server-capes").resolve(hash + ".png");
        if (Files.isRegularFile(file)) {
            final byte[] cached = Files.readAllBytes(file);
            if (hash.equals(VeloFiles.sha256(cached))) {
                return cached;
            }
            Files.deleteIfExists(file);
        }
        final byte[] data = mask ? RecolourApi.capeMaskPng(id) : RecolourApi.capePng(id);
        if (!hash.equals(VeloFiles.sha256(data))) {
            // Re-uploaded since the last sync: the next sync brings the new hash.
            throw new IOException("cape " + id + " changed on the server");
        }
        try {
            Files.createDirectories(file.getParent());
            final Path tmp = file.resolveSibling(hash + ".tmp");
            Files.write(tmp, data);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            Clientmetics.LOGGER.warn("Couldn't cache server cape {}: {}", id, e.toString());
        }
        return data;
    }

}
