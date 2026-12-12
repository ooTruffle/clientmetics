package com.ootruffle.clientmetics.asset;

import com.twelvemonkeys.imageio.plugins.webp.WebPImageReaderSpi;
import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

/**
 * Animated WebP: each frame put together on the whole canvas.
 * <p>
 * The WebP reader returns an animation's frames as they're stored: each one only the rectangle it
 * changes, without where that rectangle goes. Dawn animates many cosmetic textures this way
 * (a 128x128 texture whose first frame is 41x96), and a model mapped onto one such frame comes
 * out stretched into shards. So the frame rectangles, offsets, blending and disposal are read from
 * the file's {@code ANMF} chunks, and each frame is drawn onto the canvas the way a browser plays it.
 */
final class AnimatedWebP {

    /** More frames than any cosmetic needs: the rest are dropped rather than held in memory. */
    private static final int MAX_FRAMES = 256;
    private static final int MAX_CANVAS = 4096;
    /** A frame stored with no duration is shown this long, as browsers do. */
    private static final int DEFAULT_FRAME_MS = 100;

    final BufferedImage[] frames;
    final int[] frameMs;

    private AnimatedWebP(BufferedImage[] frames, int[] frameMs) {
        this.frames = frames;
        this.frameMs = frameMs;
    }

    private static final class FrameInfo {
        int x;
        int y;
        int width;
        int height;
        int durationMs;
        boolean blend;
        boolean dispose;
    }

    /** The animation's frames, or null if {@code data} isn't an animated WebP (decode it as a still). */
    static AnimatedWebP decode(byte[] data) throws IOException {
        if (!isAnimated(data)) {
            return null;
        }
        final int canvasW = 1 + u24(data, 24);
        final int canvasH = 1 + u24(data, 27);
        final List<FrameInfo> infos = frames(data);
        if (infos.isEmpty() || canvasW > MAX_CANVAS || canvasH > MAX_CANVAS) {
            return null;
        }
        final int count = Math.min(infos.size(), MAX_FRAMES);
        final BufferedImage[] out = new BufferedImage[count];
        final int[] ms = new int[count];
        final BufferedImage canvas = new BufferedImage(canvasW, canvasH, BufferedImage.TYPE_INT_ARGB);
        final ImageReader reader = new WebPImageReaderSpi().createReaderInstance(null);
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(data))) {
            reader.setInput(in);
            FrameInfo previous = null;
            for (int i = 0; i < count; i++) {
                final FrameInfo info = infos.get(i);
                final Graphics2D g = canvas.createGraphics();
                try {
                    if (previous != null && previous.dispose) {
                        // Disposed to the background, which players treat as transparent.
                        g.setComposite(AlphaComposite.Clear);
                        g.fillRect(previous.x, previous.y, previous.width, previous.height);
                    }
                    g.setComposite(info.blend ? AlphaComposite.SrcOver : AlphaComposite.Src);
                    g.drawImage(reader.read(i), info.x, info.y, null);
                } finally {
                    g.dispose();
                }
                final BufferedImage frame = new BufferedImage(canvasW, canvasH, BufferedImage.TYPE_INT_ARGB);
                canvas.copyData(frame.getRaster());
                out[i] = frame;
                ms[i] = info.durationMs > 0 ? info.durationMs : DEFAULT_FRAME_MS;
                previous = info;
            }
        } finally {
            reader.dispose();
        }
        return new AnimatedWebP(out, ms);
    }

    /** {@code RIFF....WEBPVP8X} with the animation flag set. */
    private static boolean isAnimated(byte[] d) {
        return d.length >= 30 && d[0] == 'R' && d[1] == 'I' && d[2] == 'F' && d[3] == 'F'
                && d[8] == 'W' && d[9] == 'E' && d[10] == 'B' && d[11] == 'P'
                && d[12] == 'V' && d[13] == 'P' && d[14] == '8' && d[15] == 'X'
                && (d[20] & 0x02) != 0;
    }

    /** Every {@code ANMF} chunk's header, in order. */
    private static List<FrameInfo> frames(byte[] d) {
        final List<FrameInfo> out = new ArrayList<>();
        int i = 12;
        while (i + 8 <= d.length) {
            final long size = u32(d, i + 4);
            final int body = i + 8;
            if (d[i] == 'A' && d[i + 1] == 'N' && d[i + 2] == 'M' && d[i + 3] == 'F' && body + 16 <= d.length) {
                final FrameInfo f = new FrameInfo();
                f.x = 2 * u24(d, body);
                f.y = 2 * u24(d, body + 3);
                f.width = 1 + u24(d, body + 6);
                f.height = 1 + u24(d, body + 9);
                f.durationMs = u24(d, body + 12);
                final int flags = d[body + 15];
                f.blend = (flags & 0x02) == 0;
                f.dispose = (flags & 0x01) != 0;
                out.add(f);
            }
            final long next = (long) body + size + (size & 1);
            if (next > d.length || next <= i) {
                break;
            }
            i = (int) next;
        }
        return out;
    }

    private static int u24(byte[] d, int at) {
        return (d[at] & 0xFF) | (d[at + 1] & 0xFF) << 8 | (d[at + 2] & 0xFF) << 16;
    }

    private static long u32(byte[] d, int at) {
        return (d[at] & 0xFFL) | (d[at + 1] & 0xFFL) << 8 | (d[at + 2] & 0xFFL) << 16 | (d[at + 3] & 0xFFL) << 24;
    }

}
