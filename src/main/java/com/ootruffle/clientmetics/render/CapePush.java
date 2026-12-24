package com.ootruffle.clientmetics.render;

import com.ootruffle.clientmetics.model.GeoModel;
import com.ootruffle.clientmetics.model.ObjModel;
import java.nio.FloatBuffer;
import java.util.Locale;
import net.minecraft.client.renderer.GlStateManager;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

/**
 * Moves cosmetics other than hoods out of the way of the cape {@link CapeShape} recorded:
 * <ul>
 *     <li>what hangs on the back or behind the head (backpacks, swords, ponytails, veils) rides on
 *     top of the cape, tilting about its top end;</li>
 *     <li>wings move back until their roots are on the cape;</li>
 *     <li>tails are pressed down under a cape that's lifted enough to have room for them;</li>
 *     <li>small things at the waist are tucked in under the cape.</li>
 * </ul>
 * Anything reaching round the wearer's front can't move without leaving them, so it's left alone.
 * All of it works on the cosmetic's real shape as posed this frame, in the space {@link CapeShape}'s
 * points are in (pixels, Y down from the shoulders, Z to the back). Render thread only.
 */
final class CapePush {

    enum Kind { NONE, HANG, WING, TAIL, TUCK }

    /** How a cosmetic (or one bone of it, with everything under it) reacts, from its shape at rest. */
    static final class Mount {
        final Kind kind;
        /** The point it's held by, in its own coordinates. */
        final float[] hold;

        private Mount(Kind kind, float[] hold) {
            this.kind = kind;
            this.hold = hold;
        }
    }

    private static final Mount NONE = new Mount(Kind.NONE, null);
    private static final float GAP = 0.3F;
    private static final float MAX_LIFT = 80;
    private static final float MAX_PRESS = 80;
    /** The furthest a hanging item, a pair of wings or a small item moves without turning, in pixels. */
    private static final float MAX_SHIFT = 3.5F;
    private static final float MAX_WING_SHIFT = 5;
    private static final float MAX_TUCK = 3;
    /** Wings only have to clear the cape near their roots: this far down. */
    private static final float WING_ROOTS = 8;
    /** Closer to the hinge than this, turning hardly moves anything. */
    private static final float NEAR = 3;
    /** How far behind the tail's root the cape's bottom is when a tail starts and finishes going under it. */
    private static final float TAIL_FROM = 4;
    private static final float TAIL_TO = 8;

    private static final FloatBuffer BUFFER = BufferUtils.createFloatBuffer(16);
    /** The points being pushed, in {@link CapeShape}'s space: reused, as this runs for every moved bone every frame. */
    private static float[] scratch = new float[0];
    /** The layer's matrix, in {@link CapeShape}'s space, and its inverse. */
    private static double[] base;
    private static double[] inverse;

    /** The last push, for the dev autotest: kind, pixels moved back and degrees turned. */
    public static String last = "";

    private CapePush() {}

    /** Remembers the layer's matrix, before anything is drawn in it. */
    static void begin(float drop) {
        last = "";
        if (!CapeShape.isActive()) {
            return;
        }
        base = matrix();
        // Pixels, below the drop of a sneaking player.
        for (int row = 0; row < 3; row++) {
            base[12 + row] += base[4 + row] * drop / 16;
        }
        for (int i = 0; i < 12; i++) {
            base[i] /= 16;
        }
        inverse = invert(base);
    }

    /**
     * Pushes a bone that's about to be drawn, if it's one that should move.
     *
     * @param onHead whether it follows the head rather than the body
     * @param wing whether the whole cosmetic is a pair of wings
     * @param toFeet what to add to its Y to measure from the wearer's feet
     * @return whether it's a piece that moves as one, so nothing under it needs looking at
     */
    static boolean bone(GeoModel.Bone bone, GeoModel.BoneHook hook, boolean onHead, boolean wing, float toFeet) {
        if (inverse == null || !CapeShape.isActive()) {
            return false;
        }
        if (bone.capeMount == null) {
            bone.capeMount = bone.holdsHood() ? NONE : classify(GeoModel.cloud(bone, null), name(bone), onHead, wing, 0, toFeet);
        }
        final Mount mount = (Mount) bone.capeMount;
        if (mount.kind == Kind.NONE) {
            return false;
        }
        push(mount, GeoModel.cloud(bone, hook));
        return true;
    }

    /**
     * Pushes an OBJ that's about to be drawn.
     *
     * @param limb the matrix of the part it follows, from {@link #limb()}
     */
    static void obj(ObjModel model, double[] limb, boolean onHead) {
        if (inverse == null || limb == null || !CapeShape.isActive()) {
            return;
        }
        final float[] cloud = model.cloud();
        if (model.capeMount == null) {
            // At rest: relative to the part it follows, turned the way GeckoLib models are.
            final double[] own = multiply(invert(limb), matrix());
            final float[] rest = new float[cloud.length];
            for (int i = 0; i < cloud.length; i += 3) {
                transform(own, cloud, i, rest, i);
                rest[i + 1] = 24 - rest[i + 1] * 16;
                rest[i] *= 16;
                rest[i + 2] *= 16;
            }
            final Mount mount = classify(rest, "", onHead, false, 0, 0);
            if (mount.kind == Kind.NONE) {
                model.capeMount = NONE;
            } else {
                final float[] hold = {mount.hold[0] / 16, (24 - mount.hold[1]) / 16, mount.hold[2] / 16};
                transform(invert(own), hold, 0, hold, 0);
                model.capeMount = new Mount(mount.kind, hold);
            }
        }
        final Mount mount = (Mount) model.capeMount;
        if (mount.kind != Kind.NONE) {
            push(mount, cloud);
        }
    }

    /** The current matrix, for {@link #obj}, once the player part has been applied; null with no cape. */
    static double[] limb() {
        return inverse != null && CapeShape.isActive() ? matrix() : null;
    }

    private static String name(GeoModel.Bone bone) {
        final StringBuilder names = new StringBuilder();
        bone.names(names);
        return names.toString().toLowerCase(Locale.ROOT);
    }

    /** {@code cloud} is in pixels, Y up from the feet and Z to the back. */
    private static Mount classify(float[] cloud, String names, boolean onHead, boolean wing, float dz, float dy) {
        final int n = cloud.length / 3;
        if (n == 0) {
            return NONE;
        }
        float minY = Float.MAX_VALUE;
        float maxY = -Float.MAX_VALUE;
        float minZ = Float.MAX_VALUE;
        float maxZ = -Float.MAX_VALUE;
        double middle = 0;
        int behind = 0;
        boolean central = false;
        for (int i = 0; i < cloud.length; i += 3) {
            final float y = cloud[i + 1] + dy;
            final float z = cloud[i + 2] + dz;
            minY = Math.min(minY, y);
            maxY = Math.max(maxY, y);
            minZ = Math.min(minZ, z);
            maxZ = Math.max(maxZ, z);
            middle += z / n;
            behind += z >= 0.5F ? 1 : 0;
            central |= Math.abs(cloud[i]) < 5 && z > 2 && y < 23.5F && y > 6;
        }
        if (!central && !wing) {
            return NONE; // Never where a cape is.
        }
        if (!onHead && (wing || names.contains("wing") || names.contains("tentacle"))) {
            return new Mount(Kind.WING, new float[3]);
        }
        if (behind < n * 0.85F || middle < 2.2 || maxZ < 2.6F) {
            return NONE;
        }
        final boolean tail = !onHead && names.contains("tail") && !names.contains("ponytail");
        if (tail || !onHead && maxY < 19.5F) {
            if (maxZ < 7) {
                return new Mount(Kind.TUCK, new float[3]);
            }
            // Held by its root: the end against the body.
            return new Mount(Kind.TAIL, average(cloud, 2, minZ - dz, minZ - dz + 2.5F, 0));
        }
        final float[] top = average(cloud, 1, maxY - dy - 3, maxY - dy, 1);
        top[1] = maxY - dy;
        return new Mount(Kind.HANG, top);
    }

    /** The middle of the points whose {@code axis} is in a range; with {@code front}, at the lowest Z of them. */
    private static float[] average(float[] cloud, int axis, float from, float to, int front) {
        final float[] out = new float[3];
        float minZ = Float.MAX_VALUE;
        int n = 0;
        for (int i = 0; i < cloud.length; i += 3) {
            if (cloud[i + axis] >= from - 0.01F && cloud[i + axis] <= to + 0.01F) {
                out[0] += cloud[i];
                out[1] += cloud[i + 1];
                out[2] += cloud[i + 2];
                minZ = Math.min(minZ, cloud[i + 2]);
                n++;
            }
        }
        for (int i = 0; i < 3; i++) {
            out[i] /= Math.max(1, n);
        }
        if (front == 1) {
            out[2] = minZ;
        }
        return out;
    }

    private static void push(Mount mount, float[] cloud) {
        final double[] own = multiply(inverse, matrix());
        if (scratch.length < cloud.length) {
            scratch = new float[cloud.length];
        }
        final float[] p = scratch;
        final int n = cloud.length;
        for (int i = 0; i < cloud.length; i += 3) {
            transform(own, cloud, i, p, i);
        }
        final float[] hold = new float[3];
        transform(own, mount.hold, 0, hold, 0);
        float shift = 0;
        double turn = 0;
        switch (mount.kind) {
            case WING -> shift = clearance(p, n, 0, WING_ROOTS, MAX_WING_SHIFT);
            case TUCK -> {
                for (int i = 0; i < n; i += 3) {
                    final float cape = CapeShape.depth(p[i], p[i + 1]);
                    if (!Float.isNaN(cape)) {
                        shift = Math.min(shift, cape - 1 - GAP - p[i + 2]);
                    }
                }
                shift = Math.max(-MAX_TUCK, shift);
            }
            case HANG -> {
                shift = clearance(p, n, hold[1], hold[1] + NEAR + 1, MAX_SHIFT);
                turn = Math.min(Math.toRadians(MAX_LIFT), turn(p, n, hold[1], hold[2] + shift, shift, true));
            }
            case TAIL -> {
                final double t = Math.max(0, Math.min(1,
                        (CapeShape.bottomDepth() - hold[2] - TAIL_FROM) / (TAIL_TO - TAIL_FROM)));
                if (t > 0) {
                    turn = -t * t * (3 - 2 * t) * Math.min(Math.toRadians(MAX_PRESS), turn(p, n, hold[1], hold[2], 0, false));
                }
            }
            default -> {}
        }
        if (shift == 0 && turn == 0) {
            return;
        }
        last += mount.kind + " " + Math.round(shift * 10) / 10F + "px " + Math.round(Math.toDegrees(turn)) + "deg; ";
        // Turning from down towards the back.
        final double cos = Math.cos(turn);
        final double sin = Math.sin(turn);
        final double[] move = {
            1, 0, 0, 0,
            0, cos, sin, 0,
            0, -sin, cos, 0,
            0, hold[1] - hold[1] * cos + hold[2] * sin, hold[2] - hold[1] * sin - hold[2] * cos + shift, 1};
        load(multiply(base, multiply(move, own)));
    }

    /** How far back it has to move for its first {@code n / 3} points between two heights to clear the cape. */
    private static float clearance(float[] p, int n, float from, float to, float most) {
        float shift = 0;
        for (int i = 0; i < n; i += 3) {
            if (p[i + 1] < from - 0.01F || p[i + 1] > to || p[i + 2] < 0) {
                continue;
            }
            final float cape = CapeShape.depth(p[i], p[i + 1]);
            if (!Float.isNaN(cape)) {
                shift = Math.max(shift, cape + GAP - p[i + 2]);
            }
        }
        return Math.min(most, shift);
    }

    /** How far it has to turn about a hinge for all of it to be over the cape, or under it, in radians. */
    private static double turn(float[] p, int n, float hingeY, float hingeZ, float shift, boolean over) {
        double most = 0;
        CapeShape.angles(hingeY, hingeZ, over);
        for (int i = 0; i < n; i += 3) {
            final double down = p[i + 1] - hingeY;
            final double back = p[i + 2] + shift - hingeZ;
            final double reach = Math.sqrt(down * down + back * back);
            if (reach < NEAR) {
                continue;
            }
            final double cape = CapeShape.angle(p[i], reach);
            if (Double.isNaN(cape)) {
                continue;
            }
            final double angle = Math.atan2(back, down);
            most = Math.max(most, over ? cape + GAP / reach - angle : angle - cape + (1 + GAP) / reach);
        }
        return most;
    }

    // ---- matrices: column by column, as OpenGL has them ----

    private static double[] matrix() {
        BUFFER.clear();
        GlStateManager.getFloat(GL11.GL_MODELVIEW_MATRIX, BUFFER);
        final double[] m = new double[16];
        for (int i = 0; i < 16; i++) {
            m[i] = BUFFER.get(i);
        }
        return m;
    }

    private static void load(double[] m) {
        BUFFER.clear();
        for (double v : m) {
            BUFFER.put((float) v);
        }
        BUFFER.flip();
        GlStateManager.loadIdentity();
        GlStateManager.multMatrix(BUFFER);
    }

    private static double[] multiply(double[] a, double[] b) {
        final double[] out = new double[16];
        for (int col = 0; col < 4; col++) {
            for (int row = 0; row < 4; row++) {
                for (int k = 0; k < 4; k++) {
                    out[col * 4 + row] += a[k * 4 + row] * b[col * 4 + k];
                }
            }
        }
        return out;
    }

    /** The inverse of a matrix that only moves, turns and scales. */
    private static double[] invert(double[] m) {
        final double[] out = new double[16];
        final double c0 = m[5] * m[10] - m[9] * m[6];
        final double c1 = m[9] * m[2] - m[1] * m[10];
        final double c2 = m[1] * m[6] - m[5] * m[2];
        final double det = 1 / (m[0] * c0 + m[4] * c1 + m[8] * c2);
        out[0] = c0 * det;
        out[1] = c1 * det;
        out[2] = c2 * det;
        out[4] = (m[8] * m[6] - m[4] * m[10]) * det;
        out[5] = (m[0] * m[10] - m[8] * m[2]) * det;
        out[6] = (m[4] * m[2] - m[0] * m[6]) * det;
        out[8] = (m[4] * m[9] - m[8] * m[5]) * det;
        out[9] = (m[8] * m[1] - m[0] * m[9]) * det;
        out[10] = (m[0] * m[5] - m[4] * m[1]) * det;
        for (int row = 0; row < 3; row++) {
            out[12 + row] = -(out[row] * m[12] + out[4 + row] * m[13] + out[8 + row] * m[14]);
        }
        out[15] = 1;
        return out;
    }

    private static void transform(double[] m, float[] in, int at, float[] out, int to) {
        final float x = in[at];
        final float y = in[at + 1];
        final float z = in[at + 2];
        for (int row = 0; row < 3; row++) {
            out[to + row] = (float) (m[row] * x + m[4 + row] * y + m[8 + row] * z + m[12 + row]);
        }
    }
}
