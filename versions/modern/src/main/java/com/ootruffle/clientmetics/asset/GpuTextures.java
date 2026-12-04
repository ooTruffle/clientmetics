package com.ootruffle.clientmetics.asset;

import com.mojang.blaze3d.platform.NativeImage;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;

/**
 * Cosmetic textures on the GPU: {@link Textures} decodes them, and this uploads them on the render
 * thread a few frames per tick so a long animation doesn't stall the game.
 */
public final class GpuTextures {

    private static final int UPLOADS_PER_TICK = 8;

    private static final class Uploaded {
        final String assetKind;
        final String path;
        final Textures.Decoded source;
        final Identifier[] frames;
        int uploaded;
        long lastUsed;
        /** For {@link Textures.Decoded#lunarStepped}: the frame shown and when it last moved on. */
        int frame;
        long lastStep;

        Uploaded(String assetKind, String path, Textures.Decoded source) {
            this.assetKind = assetKind;
            this.path = path;
            this.source = source;
            this.frames = new Identifier[source.frames.length];
        }

        void delete() {
            for (Identifier frame : frames) {
                if (frame != null) {
                    Minecraft.getInstance().getTextureManager().release(frame);
                }
            }
            // The decoded pixels were dropped on upload: forget them so a later use decodes again.
            Assets.forget(assetKind, path);
        }
    }

    private static final Map<String, Uploaded> UPLOADED = new ConcurrentHashMap<>();
    private static int uploadBudget = UPLOADS_PER_TICK;
    private static int nextId;

    private GpuTextures() {}

    /** Called once per client tick; resets the upload budget. */
    public static void onTick() {
        uploadBudget = UPLOADS_PER_TICK;
    }

    /** The texture's current animation frame, or null if it isn't ready (or doesn't exist). Render thread only. */
    public static Identifier get(String path, Textures.Kind kind) {
        return get(path, kind, -1);
    }

    /**
     * Like {@link #get(String, Textures.Kind)}, recoloured to {@code colour} (RGB; -1 for as-is; see
     * {@link Recolour}). While the recoloured copy is still being made, the normal one is drawn.
     */
    public static Identifier get(String path, Textures.Kind kind, int colour) {
        if (colour >= 0) {
            final Identifier recoloured = upload(path, kind, colour);
            return recoloured != null ? recoloured : upload(path, kind, -1);
        }
        return upload(path, kind, -1);
    }

    private static Identifier upload(String path, Textures.Kind kind, int colour) {
        final String assetKind = Textures.assetKind(kind, colour);
        final String key = assetKind + ":" + path;
        Uploaded up = UPLOADED.get(key);
        if (up == null) {
            final Textures.Decoded decoded = Textures.decoded(path, kind, colour);
            if (decoded == null || decoded.frames.length == 0) {
                return null;
            }
            up = new Uploaded(assetKind, path, decoded);
            UPLOADED.put(key, up);
        }
        up.lastUsed = Util.getMillis();
        while (up.uploaded < up.frames.length && uploadBudget > 0) {
            uploadBudget--;
            // Our own namespace, so other mods can tell these textures come from Clientmetics.
            final Identifier location = Identifier.fromNamespaceAndPath("clientmetics", "dynamic/" + nextId++);
            final DynamicTexture texture = new DynamicTexture(location::toString, toNative(up.source.frames[up.uploaded]));
            Minecraft.getInstance().getTextureManager().register(location, texture);
            up.frames[up.uploaded] = location;
            up.source.frames[up.uploaded] = null; // The pixels live on the GPU now.
            up.uploaded++;
        }
        if (up.uploaded == 0) {
            return null;
        }
        if (up.uploaded < up.frames.length) {
            return up.frames[0];
        }
        final long now = Util.getMillis();
        if (up.source.lunarStepped) {
            // Lunar's CosmeticTexture: checked whenever it's bound, one step at most, and the timer
            // restarts from the step, so each frame lasts at least frametime ticks (usually a bit more).
            if (now - up.lastStep >= up.source.frameTimeTicks * 50L) {
                up.frame = (up.frame + 1) % up.frames.length;
                up.lastStep = now;
            }
            return up.frames[up.frame];
        }
        return up.frames[up.source.frameAt(now)];
    }

    /** Frees every uploaded texture. Render thread only. */
    public static void clear() {
        for (Uploaded up : UPLOADED.values()) {
            up.delete();
        }
        UPLOADED.clear();
    }

    /**
     * Frees textures not drawn for {@code maxAgeMs}, then the least recently drawn ones until at
     * most {@code maxCount} remain. Render thread only. Returns how many were freed.
     */
    public static int sweep(long maxAgeMs, int maxCount) {
        final long now = Util.getMillis();
        final List<Map.Entry<String, Uploaded>> entries = new ArrayList<>(UPLOADED.entrySet());
        entries.sort((a, b) -> Long.compare(a.getValue().lastUsed, b.getValue().lastUsed));
        int freed = 0;
        int remaining = entries.size();
        for (Map.Entry<String, Uploaded> e : entries) {
            final boolean stale = now - e.getValue().lastUsed > maxAgeMs;
            if (!stale && remaining <= maxCount) {
                break; // Sorted oldest first: everything after is newer.
            }
            UPLOADED.remove(e.getKey());
            e.getValue().delete();
            remaining--;
            freed++;
        }
        return freed;
    }

    /** How many textures are on the GPU, counting every animation frame. */
    public static int uploadedFrames() {
        int n = 0;
        for (Uploaded up : UPLOADED.values()) {
            n += up.uploaded;
        }
        return n;
    }

    /** A copy of {@code image} the game can upload. The texture made from it owns (and closes) it. */
    public static NativeImage toNative(BufferedImage image) {
        final int w = image.getWidth();
        final int h = image.getHeight();
        final int[] argb = image.getRGB(0, 0, w, h, null, 0, w);
        final NativeImage out = new NativeImage(w, h, false);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                out.setPixel(x, y, argb[y * w + x]);
            }
        }
        return out;
    }

}
