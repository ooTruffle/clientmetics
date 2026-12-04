package com.ootruffle.clientmetics.render;

import com.mojang.blaze3d.platform.NativeImage;
import com.ootruffle.clientmetics.Clientmetics;
import com.ootruffle.clientmetics.asset.GpuTextures;
import com.ootruffle.clientmetics.model.SkinCover;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

/**
 * Hides the outer skin layer under Essential clothing pixel by pixel, the way Essential does: a
 * player wearing cosmetics with skin masks (see {@link SkinCover}) is given a copy of their skin
 * with the covered outer-layer pixels made transparent, through the player's {@code PlayerSkin}
 * (see {@code AbstractClientPlayerSkinMixin}). The rest of each layer stays: a skirt hides the
 * trouser pixels under it, not the whole trouser layer.
 *
 * <p>Everything that draws the skin asks for that texture: the player renderer, first-person arms,
 * and mods that build on the skin image. The copy is a {@link DynamicTexture} holding its image, the
 * same kind of texture as a downloaded skin, so such mods can read it like one.
 *
 * <p>Copies are shared by every player with the same skin and mask, made once, and dropped a while
 * after nobody draws them. Render thread only.
 */
public final class MaskedSkins {

    /** How long an unused copy is kept. */
    private static final long FORGET_NANOS = 30_000_000_000L;
    /** How often unused copies are looked for. */
    private static final long SWEEP_NANOS = 5_000_000_000L;
    /** How long to wait before trying a skin again that couldn't be read (one still loading). */
    private static final long RETRY_NANOS = 2_000_000_000L;

    private static final Map<Key, Entry> CACHE = new HashMap<>();
    private static int nextId;
    private static long lastSweep;
    private static boolean failureLogged;

    /** While set, {@link #skinFor} hands back the skin unmasked (see {@link #unmaskedSkin}). */
    private static boolean bypass;

    private MaskedSkins() {}

    /** This player's skin without any cosmetic's mask applied. Render thread. */
    public static Identifier unmaskedSkin(AbstractClientPlayer player) {
        bypass = true;
        try {
            return player.getSkin().body().texturePath();
        } finally {
            bypass = false;
        }
    }

    /**
     * The pixels behind a texture, as an image, or null if they can't be had yet. Downloaded skins
     * and this mod's textures keep theirs ({@link DynamicTexture}); others (the default skins) are
     * read again from the resource packs. Render thread.
     */
    static BufferedImage readBack(Minecraft mc, Identifier location) {
        final AbstractTexture texture = mc.getTextureManager().getTexture(location);
        if (texture instanceof DynamicTexture dynamic) {
            final NativeImage pixels = dynamic.getPixels();
            return pixels == null || pixels.isClosed() ? null : toImage(pixels);
        }
        try (InputStream in = mc.getResourceManager().open(location);
             NativeImage image = NativeImage.read(NativeImage.Format.RGBA, in)) {
            return toImage(image);
        } catch (IOException e) {
            return null;
        }
    }

    private static BufferedImage toImage(NativeImage pixels) {
        final int w = pixels.getWidth();
        final int h = pixels.getHeight();
        final BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, w, h, pixels.getPixels(), 0, w);
        return image;
    }

    /** The skin to draw this player with: a masked copy of {@code original}, or {@code original} itself. */
    public static Identifier skinFor(AbstractClientPlayer player, Identifier original, boolean slim) {
        final Minecraft mc = Minecraft.getInstance();
        if (bypass || original == null || mc == null || !mc.isSameThread()) {
            return original;
        }
        final long[] hidden = CosmeticRenderer.skinMask(player, slim);
        if (hidden == null) {
            return original;
        }
        final long now = System.nanoTime();
        if (now - lastSweep > SWEEP_NANOS) {
            sweep(mc, now);
        }
        final Key key = new Key(original, hidden);
        Entry entry = CACHE.get(key);
        if (entry == null || entry.location == null && now - entry.built > RETRY_NANOS) {
            entry = build(mc, key, now);
            CACHE.put(key, entry);
        }
        entry.lastUsed = now;
        return entry.location != null ? entry.location : original;
    }

    /** {source, masked} images behind a masked copy, or null if {@code location} isn't one (dev autotest). */
    public static BufferedImage[] imagesOf(Identifier location) {
        for (Entry entry : CACHE.values()) {
            if (location != null && location.equals(entry.location)) {
                return new BufferedImage[]{entry.source, entry.masked};
            }
        }
        return null;
    }

    private static Entry build(Minecraft mc, Key key, long now) {
        try {
            // Whatever kind of texture the skin is (a downloaded skin, a resource-pack default,
            // another mod's), as long as its pixels can be had.
            final BufferedImage source = readBack(mc, key.skin);
            if (source == null) {
                return failed(now, key, "not loaded yet");
            }
            final int w = source.getWidth();
            final int h = source.getHeight();
            if (w < 64 || w % 64 != 0 || (h != w && h != w / 2)) {
                return failed(now, key, "unexpected size " + w + "x" + h);
            }
            final BufferedImage masked = SkinCover.apply(source, key.hidden);
            final Identifier location = Identifier.fromNamespaceAndPath("clientmetics", "masked_skin/" + nextId++);
            mc.getTextureManager().register(location, new DynamicTexture(location::toString, GpuTextures.toNative(masked)));
            return new Entry(location, source, masked, now);
        } catch (RuntimeException e) {
            return failed(now, key, e.toString());
        }
    }

    private static Entry failed(long now, Key key, String why) {
        if (!failureLogged) {
            failureLogged = true;
            Clientmetics.LOGGER.warn("Couldn't mask skin {} under cosmetics ({}); drawing it whole", key.skin, why);
        }
        return new Entry(null, null, null, now);
    }

    /** Drops the copies nobody has drawn for a while. */
    private static void sweep(Minecraft mc, long now) {
        lastSweep = now;
        for (Iterator<Entry> it = CACHE.values().iterator(); it.hasNext(); ) {
            final Entry entry = it.next();
            if (now - entry.lastUsed > FORGET_NANOS) {
                if (entry.location != null) {
                    mc.getTextureManager().release(entry.location);
                }
                it.remove();
            }
        }
    }

    /** A skin and the pixels hidden from it. */
    private static final class Key {
        final Identifier skin;
        final long[] hidden;
        private final int hash;

        Key(Identifier skin, long[] hidden) {
            this.skin = skin;
            this.hidden = hidden;
            this.hash = skin.hashCode() * 31 + Arrays.hashCode(hidden);
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Key && skin.equals(((Key) o).skin) && Arrays.equals(hidden, ((Key) o).hidden);
        }

        @Override
        public int hashCode() {
            return hash;
        }
    }

    private static final class Entry {
        /** Null when the skin couldn't be read (retried after {@link #RETRY_NANOS}). */
        final Identifier location;
        final BufferedImage source;
        final BufferedImage masked;
        final long built;
        long lastUsed;

        Entry(Identifier location, BufferedImage source, BufferedImage masked, long built) {
            this.location = location;
            this.source = source;
            this.masked = masked;
            this.built = built;
            this.lastUsed = built;
        }
    }

}
