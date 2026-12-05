package com.ootruffle.clientmetics.asset;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.ootruffle.clientmetics.net.AuroraApi;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;

/** Adapts Aurora's public cape packs to the vanilla cape texture and animation path. */
public final class AuroraCapes {

    public static final String PREFIX = "aurora:";
    static final long RETRY_MS = 60_000;
    private static final int MAX_FRAMES = 64;
    private static final int MAX_PNG_BYTES = 4 * 1024 * 1024;
    private static final int MAX_PACK_BYTES = 32 * 1024 * 1024;
    private static final int WIDTH = 256;
    private static final int HEIGHT = 128;

    private static JsonObject catalogue;
    private static long refreshAt;

    private record Layer(String name, int count, int fps, int tint) {
        String image(int frame) {
            return name + (count == 1 ? "" : String.format(Locale.ROOT, "_%02d", frame % count));
        }
    }

    private AuroraCapes() {}

    static Textures.Decoded decode(String path) throws IOException {
        final String id = path.substring(PREFIX.length());
        final JsonObject cape = findCape(id);
        if (cape == null) {
            return null;
        }
        final String sha = AuroraApi.string(cape, "pack");
        if (sha == null) {
            return null;
        }
        final byte[] zip = AuroraApi.capePack(sha);
        if (!sha.equals(VeloFiles.sha256(zip))) {
            throw new IOException("Aurora cape pack digest mismatch");
        }
        final List<Layer> layers = layers(cape);
        final Map<String, BufferedImage> images = readPack(zip);
        if (!images.containsKey("base")) {
            throw new IOException("Aurora cape pack has no base texture");
        }
        final Layer animated = layers.stream().filter(layer -> layer.count() > 1).findFirst().orElse(null);
        final int count = animated == null ? 1 : animated.count();
        final int[] timing = new int[count];
        final BufferedImage[] frames = new BufferedImage[count];
        for (int frame = 0; frame < count; frame++) {
            final BufferedImage image = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB);
            final Graphics2D graphics = image.createGraphics();
            try {
                graphics.drawImage(images.get("base"), 0, 0, null);
                for (Layer layer : layers) {
                    final BufferedImage overlay = images.get(layer.image(layer == animated ? frame : 0));
                    if (overlay != null) {
                        graphics.drawImage(tint(overlay, layer.tint()), 0, 0, null);
                    }
                }
            } finally {
                graphics.dispose();
            }
            frames[frame] = image;
            timing[frame] = animated == null ? 1000
                    : (frame + 1) * 1000 / animated.fps() - frame * 1000 / animated.fps();
        }
        return new Textures.Decoded(frames, timing);
    }

    private static synchronized JsonObject findCape(String id) throws IOException {
        final long now = System.currentTimeMillis();
        if (catalogue == null || now >= refreshAt) {
            catalogue = AuroraApi.catalogue();
            refreshAt = now + 5 * 60_000;
        }
        // Prefer the regular variants. Some items only have a layered FX pack.
        for (String category : List.of("capes", "capesFx")) {
            if (catalogue.get(category) instanceof JsonArray capes) {
                for (var item : capes) {
                    if (item instanceof JsonObject cape && id.equals(AuroraApi.capeId(AuroraApi.string(cape, "id")))) {
                        return cape;
                    }
                }
            }
        }
        return null;
    }

    private static List<Layer> layers(JsonObject cape) {
        final List<Layer> layers = new ArrayList<>();
        if (cape.get("layers") instanceof JsonArray entries) {
            for (var entry : entries) {
                if (!(entry instanceof JsonObject layer)) {
                    continue;
                }
                final String frames = AuroraApi.string(layer, "frames");
                final String name = frames == null ? AuroraApi.string(layer, "file") : frames;
                final int count = frames == null ? 1 : number(layer, "count", 1, MAX_FRAMES);
                final int fps = number(layer, "fps", 12, 60);
                final String colour = AuroraApi.string(layer, "tint");
                final int tint = colour != null && colour.matches("[0-9a-fA-F]{6}")
                        ? Integer.parseInt(colour, 16) : 0xffffff;
                if (name != null && name.matches("[a-z0-9_]{1,64}") && layers.size() < 16) {
                    layers.add(new Layer(name, count, fps, tint));
                }
            }
        }
        return layers;
    }

    private static int number(JsonObject layer, String key, int fallback, int max) {
        final var value = layer.get(key);
        if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) {
            return Math.max(1, Math.min(max, value.getAsInt()));
        }
        return fallback;
    }

    private static Map<String, BufferedImage> readPack(byte[] pack) throws IOException {
        final Map<String, BufferedImage> images = new HashMap<>();
        int expanded = 0;
        int entries = 0;
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(pack))) {
            for (ZipEntry entry; (entry = in.getNextEntry()) != null; ) {
                if (++entries > 256) {
                    throw new IOException("too many Aurora cape pack entries");
                }
                final byte[] data = in.readNBytes(MAX_PNG_BYTES + 1);
                expanded += data.length;
                if (data.length > MAX_PNG_BYTES || expanded > MAX_PACK_BYTES) {
                    throw new IOException("oversized Aurora cape pack entry");
                }
                final String filename = entry.getName();
                if (filename.matches("[a-z0-9_]{1,64}\\.png")) {
                    images.put(filename.substring(0, filename.length() - 4), capeImage(data));
                }
            }
        }
        return images;
    }

    private static BufferedImage capeImage(byte[] data) throws IOException {
        final ImageReader reader = ImageIO.getImageReadersByFormatName("png").next();
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(data))) {
            reader.setInput(input, true, true);
            final int width = reader.getWidth(0);
            final int height = reader.getHeight(0);
            if (width > 4096 || width != height * 2 || width % 64 != 0) {
                throw new IOException("unexpected Aurora cape dimensions");
            }
            final var params = reader.getDefaultReadParam();
            final int step = Math.max(1, width / (WIDTH * 2));
            params.setSourceSubsampling(step, step, 0, 0);
            final BufferedImage source = reader.read(0, params);
            final BufferedImage image = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB);
            final Graphics2D graphics = image.createGraphics();
            try {
                graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                graphics.drawImage(source, 0, 0, WIDTH, HEIGHT, null);
            } finally {
                graphics.dispose();
                source.flush();
            }
            return image;
        } finally {
            reader.dispose();
        }
    }

    private static BufferedImage tint(BufferedImage image, int colour) {
        if (colour == 0xffffff) {
            return image;
        }
        final int[] pixels = image.getRGB(0, 0, WIDTH, HEIGHT, null, 0, WIDTH);
        final int red = (colour >>> 16) & 255;
        final int green = (colour >>> 8) & 255;
        final int blue = colour & 255;
        for (int i = 0; i < pixels.length; i++) {
            final int p = pixels[i];
            pixels[i] = (p & 0xff000000) | (((p >>> 16) & 255) * red / 255 << 16)
                    | (((p >>> 8) & 255) * green / 255 << 8) | ((p & 255) * blue / 255);
        }
        final BufferedImage tinted = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB);
        tinted.setRGB(0, 0, WIDTH, HEIGHT, pixels, 0, WIDTH);
        return tinted;
    }
}
