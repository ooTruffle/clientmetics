package com.ootruffle.clientmetics.render;

import com.ootruffle.clientmetics.Clientmetics;
import com.ootruffle.clientmetics.asset.GpuTextures;
import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

/**
 * Lunar's Mini Me cosmetics ({@code special_cosmetic_type: "minime"}, e.g. the Mini Me Balloon and
 * Hat, the Mini Me companions, the shoulder Minime pet) model a little copy of the wearer. The top-left 64x64 pixels of their
 * texture image are laid out like a skin and only hold a placeholder; Lunar draws that part with the
 * wearer's skin. It's pixels, not model UV units: the balloon's 128x64 image has the skin on its left
 * half, while the companions' 64x64 image is all skin though their model calls it 128x128.
 * This builds the same thing: a copy of the cosmetic's texture with the used parts of the wearer's
 * skin pasted over that square, scaled up when the skin is HD.
 *
 * <p>Copies are shared by every player with the same skin, made once, and dropped a while after
 * nobody draws them. Render thread only.
 */
public final class MiniMeSkins {

    private static final long FORGET_NANOS = 30_000_000_000L;
    private static final long SWEEP_NANOS = 5_000_000_000L;
    /** How long to wait before trying again when a texture couldn't be read (still loading). */
    private static final long RETRY_NANOS = 2_000_000_000L;

    /** The areas of a 64x64 skin a player model draws, {x1, y1, x2, y2}: each part's top/bottom strip and side strip. */
    private static final int[][] SKIN_PARTS = {
            {8, 0, 24, 8}, {0, 8, 32, 16},      // head
            {40, 0, 56, 8}, {32, 8, 64, 16},    // hat layer
            {4, 16, 12, 20}, {0, 20, 16, 32},   // right leg
            {20, 16, 36, 20}, {16, 20, 40, 32}, // body
            {44, 16, 52, 20}, {40, 20, 56, 32}, // right arm
            {4, 32, 12, 36}, {0, 36, 16, 48},   // right trouser
            {20, 32, 36, 36}, {16, 36, 40, 48}, // jacket
            {44, 32, 52, 36}, {40, 36, 56, 48}, // right sleeve
            {4, 48, 12, 52}, {0, 52, 16, 64},   // left trouser
            {20, 48, 28, 52}, {16, 52, 32, 64}, // left leg
            {36, 48, 44, 52}, {32, 52, 48, 64}, // left arm
            {52, 48, 60, 52}, {48, 52, 64, 64}, // left sleeve
    };

    private static final Map<String, Entry> CACHE = new HashMap<>();
    private static int nextId;
    private static long lastSweep;
    private static boolean failureLogged;

    private MiniMeSkins() {}

    /**
     * The texture to draw a Mini Me cosmetic with on this player: {@code cosmetic} (the uploaded
     * cosmetic texture) with their skin in it, or {@code cosmetic} itself until that can be built.
     */
    public static Identifier textureFor(AbstractClientPlayer player, Identifier cosmetic) {
        final Minecraft mc = Minecraft.getInstance();
        if (player == null || cosmetic == null || mc == null || !mc.isSameThread()) {
            return cosmetic;
        }
        final Identifier skin = MaskedSkins.unmaskedSkin(player);
        if (skin == null) {
            return cosmetic;
        }
        final long now = System.nanoTime();
        if (now - lastSweep > SWEEP_NANOS) {
            sweep(mc, now);
        }
        final String key = cosmetic + "|" + skin;
        Entry entry = CACHE.get(key);
        if (entry == null || entry.location == null && now - entry.built > RETRY_NANOS) {
            entry = build(mc, cosmetic, skin, now);
            CACHE.put(key, entry);
        }
        entry.lastUsed = now;
        return entry.location != null ? entry.location : cosmetic;
    }

    private static Entry build(Minecraft mc, Identifier cosmetic, Identifier skin, long now) {
        try {
            final BufferedImage base = MaskedSkins.readBack(mc, cosmetic);
            final BufferedImage skinImage = MaskedSkins.readBack(mc, skin);
            if (base == null || skinImage == null || skinImage.getWidth() < 64 || base.getWidth() < 64) {
                return failed(now, "texture not ready");
            }
            // Scaled up when the skin is HD, so it keeps its detail.
            final int scale = Math.max(1, skinImage.getWidth() / 64);
            final int outW = base.getWidth() * scale;
            final int outH = base.getHeight() * scale;
            final BufferedImage out = new BufferedImage(outW, outH, BufferedImage.TYPE_INT_ARGB);
            final Graphics2D g = out.createGraphics();
            try {
                g.drawImage(base, 0, 0, outW, outH, null); // nearest neighbour by default
                // Only the parts of the skin a player model uses replace the placeholder (transparent
                // overlay pixels included). The unused corners keep the cosmetic's own pixels: the
                // shoulder Minime's flat wings sample one, which Minecraft fills with opaque black
                // in a loaded skin.
                g.setComposite(AlphaComposite.Src);
                final float skinScale = skinImage.getWidth() / 64F;
                for (int[] r : SKIN_PARTS) {
                    if (r[3] * skinScale > skinImage.getHeight() || r[3] * scale > outH || r[2] * scale > outW) {
                        continue; // A 64x32 skin has no separate left limbs or overlays below the top half.
                    }
                    g.drawImage(skinImage, r[0] * scale, r[1] * scale, r[2] * scale, r[3] * scale,
                            Math.round(r[0] * skinScale), Math.round(r[1] * skinScale),
                            Math.round(r[2] * skinScale), Math.round(r[3] * skinScale), null);
                }
            } finally {
                g.dispose();
            }
            final Identifier location = Identifier.fromNamespaceAndPath("clientmetics", "mini_me/" + nextId++);
            mc.getTextureManager().register(location, new DynamicTexture(location::toString, GpuTextures.toNative(out)));
            return new Entry(location, now);
        } catch (RuntimeException e) {
            return failed(now, e.toString());
        }
    }

    private static Entry failed(long now, String why) {
        if (!failureLogged) {
            failureLogged = true;
            Clientmetics.LOGGER.warn("Couldn't put the wearer's skin on a Mini Me cosmetic yet ({}); will retry", why);
        }
        return new Entry(null, now);
    }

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

    private static final class Entry {
        /** Null when a texture couldn't be read (retried after {@link #RETRY_NANOS}). */
        final Identifier location;
        final long built;
        long lastUsed;

        Entry(Identifier location, long built) {
            this.location = location;
            this.built = built;
            this.lastUsed = built;
        }
    }

}
