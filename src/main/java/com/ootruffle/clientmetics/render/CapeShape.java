package com.ootruffle.clientmetics.render;

import com.ootruffle.clientmetics.compat.OverflowAnimationsCompat;
import com.ootruffle.clientmetics.model.GeoModel;
import java.util.UUID;
import net.minecraft.client.entity.AbstractClientPlayer;
import net.minecraft.client.model.ModelPlayer;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.item.ItemArmor;
import net.minecraft.item.ItemStack;

/**
 * Where the top of a player's cape was drawn this frame, so a hood hanging on their back can be
 * pushed by it instead of the cape cutting through. Whatever draws the cape records its outer
 * surface (BetterCloaks' cloth, WaveyCapes' segments, or the stiff vanilla cape); the cosmetic
 * layer, which runs right after the cape layer, then uses it. Render thread only.
 * <p>
 * Points are pixels in the player model's space (Y down from the shoulders, Z towards the back).
 */
public final class CapeShape {

    private static final int MAX_ROWS = 40;
    private static final int MAX_COLS = 24;
    /** How far down the cape is recorded: all of it. */
    private static final float REACH = 16;
    /** The player model's shoulder line in GeckoLib space, as in {@link CosmeticRenderer}. */
    private static final float SHOULDERS = 1.5078125F * 16;
    private static final float SNEAK_DROP = 0.2F * 16;
    /** The body's back, and the neckline a hood hangs from, in GeckoLib space. */
    private static final float BACK = 2;
    private static final float NECK = 24;
    /** Gap kept between the cape and the inside of the hood's back. */
    private static final float GAP = 0.5F;
    /** Past this the hood would fold into the head. */
    private static final float MAX_LIFT = 80;
    private static final float MAX_LEAN = 15;
    /** A hood is as wide as a cape, so their sides would flicker: it's widened past the cape by this... */
    private static final float SIDE_GAP = 0.2F;
    /** ...but never by more than this factor. */
    private static final float MAX_WIDEN = 1.12F;
    /** What BetterCloaks moves its cloth by over a chestplate. */
    private static final float CHESTPLATE_LIFT = -0.85F;
    private static final float CHESTPLATE_PUSH = 1.1F;

    /** Where the cape is inside the hood being pushed: x and distance from the hinge, in pairs. */
    private static final double[] within = new double[MAX_ROWS * MAX_COLS * 2];
    private static final float[] points = new float[MAX_ROWS * MAX_COLS * 3];
    private static int rows;
    private static int cols;
    private static UUID recorded;
    /** Whether the points still have to be moved from the body's own space into the model's. */
    private static boolean bodySpace;
    private static boolean active;

    /** The last hood's tilt in degrees (dev autotest). */
    public static float lastLift;
    /** The last hood's sideways lean in degrees and widening (dev autotest). */
    public static float lastLean;
    public static float lastWiden;
    /** What last recorded a cape (dev autotest). */
    public static String source = "";
    /** Off only to compare in the dev autotest. */
    public static boolean enabled = true;

    private CapeShape() {}

    /**
     * BetterCloaks' cloth: {@code grid} is rows of {@code columns} x, y, z points down the middle of the
     * cloth, in pixels in the body's space.
     */
    public static void recordCloth(UUID player, float[] grid, int columns, int gridRows, float thickness) {
        if (columns < 2 || columns > MAX_COLS || gridRows < 2 || grid.length < columns * gridRows * 3) {
            recorded = null;
            return;
        }
        start(player, columns, true, "bettercloaks");
        final float half = thickness / 2;
        final float spacing = 16F / (gridRows - 1);
        for (int row = 0; row < Math.min(gridRows, MAX_ROWS) && (row - 1) * spacing <= REACH; row++) {
            for (int col = 0; col < columns; col++) {
                final int at = (row * columns + col) * 3;
                // Out from the middle of the cloth to its outer face, square to the way it hangs.
                final int above = (Math.max(row - 1, 0) * columns + col) * 3;
                final int below = (Math.min(row + 1, gridRows - 1) * columns + col) * 3;
                final float dy = grid[below + 1] - grid[above + 1];
                final float dz = grid[below + 2] - grid[above + 2];
                final float length = Math.max(1.0E-4F, (float) Math.sqrt(dy * dy + dz * dz));
                put(row, col, grid[at], grid[at + 1] - half * dz / length, grid[at + 2] + half * dy / length);
            }
            rows = row + 1;
        }
    }

    /** Starts a WaveyCapes cape, made of one-pixel rows; {@link #segment} adds each. */
    public static void startSegments(AbstractClientPlayer player) {
        start(player.getUniqueID(), 2, false, "waveycapes");
    }

    /** Whether {@link #segment} still wants this row. */
    public static boolean wantsSegment(int row) {
        return row <= REACH;
    }

    /** One edge (0 or 1) of the bottom of a WaveyCapes row, on the outer face, in blocks. */
    public static void segment(AbstractClientPlayer player, int row, int edge, float x, float y, float z) {
        put(row, edge, x * 16, y * 16 - drop(player), z * 16);
        rows = row + 1;
    }

    /** The vanilla cape: a stiff board, swung by {@link BadlionCapeRenderer#vanillaSwing}. */
    public static void recordVanilla(AbstractClientPlayer player, float partialTicks) {
        start(player.getUniqueID(), 2, false, "vanilla");
        final float[] swing = BadlionCapeRenderer.vanillaSwing(player, partialTicks);
        final double pitch = Math.toRadians(swing[0]);
        final double side = Math.toRadians(swing[1] / 2);
        final float drop = drop(player);
        for (int row = 0; row <= REACH; row++) {
            for (int edge = 0; edge < 2; edge++) {
                final double x0 = edge == 0 ? 5 : -5;
                // The layer's rotations, innermost first: about Y by -side, Z by side, X by pitch.
                final double x1 = x0 * Math.cos(side) - Math.sin(side);
                final double z1 = x0 * Math.sin(side) + Math.cos(side);
                final double x2 = x1 * Math.cos(side) - row * Math.sin(side);
                final double y2 = x1 * Math.sin(side) + row * Math.cos(side);
                put(row, edge, (float) x2, (float) (y2 * Math.cos(pitch) - z1 * Math.sin(pitch)) - drop,
                        (float) (y2 * Math.sin(pitch) + z1 * Math.cos(pitch)) + 2);
            }
            rows = row + 1;
        }
    }

    private static void start(UUID player, int columns, boolean inBodySpace, String from) {
        recorded = player;
        cols = columns;
        rows = 0;
        bodySpace = inBodySpace;
        source = from;
    }

    private static void put(int row, int col, float x, float y, float z) {
        final int at = (row * cols + col) * 3;
        points[at] = x;
        points[at + 1] = y;
        points[at + 2] = z;
    }

    private static float drop(AbstractClientPlayer player) {
        return OverflowAnimationsCompat.modelDropsWhenSneaking(player) ? SNEAK_DROP : 0;
    }

    /**
     * Called as the cosmetic layer starts on a player: takes the cape just drawn for them, if any.
     * A cape is used once, so one that isn't drawn next frame (hidden, taken off) is forgotten.
     */
    static void begin(AbstractClientPlayer player, ModelPlayer model) {
        active = enabled && rows > 1 && player.getUniqueID().equals(recorded);
        recorded = null;
        lastLift = 0;
        lastLean = 0;
        lastWiden = 1;
        if (active && bodySpace) {
            leaveBody(player, model);
        }
        CapePush.begin(active ? drop(player) : 0);
    }

    private static void leaveBody(AbstractClientPlayer player, ModelPlayer model) {
        final ItemStack chest = player.getCurrentArmor(2);
        final boolean chestplate = chest != null && chest.getItem() instanceof ItemArmor;
        final float[] p = new float[3];
        for (int at = 0; at < rows * cols * 3; at += 3) {
            p[0] = points[at];
            p[1] = points[at + 1] + (chestplate ? CHESTPLATE_LIFT : 0);
            p[2] = points[at + 2] + (chestplate ? CHESTPLATE_PUSH : 0);
            fromLimb(model.bipedBody, p);
            System.arraycopy(p, 0, points, at, 3);
        }
    }

    /** What {@link CapePush} last did (dev autotest). */
    public static String lastPush() {
        return CapePush.last;
    }

    static boolean isActive() {
        return active;
    }

    // ---- the cape's shape, for CapePush ----

    /** Angles of the cape by column and distance from a hinge, a pixel apart; NaN where it isn't. */
    private static final int ANGLES = 48;
    private static final double[] angles = new double[MAX_COLS * ANGLES];

    /** The column of the cape at {@code x}, or -1 past its sides. */
    private static int column(float x) {
        int best = -1;
        float nearest = Float.MAX_VALUE;
        float low = Float.MAX_VALUE;
        float high = -Float.MAX_VALUE;
        for (int col = 0; col < cols; col++) {
            final float at = points[col * 3];
            low = Math.min(low, at);
            high = Math.max(high, at);
            if (Math.abs(at - x) < nearest) {
                nearest = Math.abs(at - x);
                best = col;
            }
        }
        return x < low - 0.5F || x > high + 0.5F ? -1 : best;
    }

    /** How far back the cape's outer face is at a height, or NaN where there's no cape. */
    static float depth(float x, float y) {
        final int col = column(x);
        float depth = Float.NaN;
        for (int row = 1; col >= 0 && row < rows; row++) {
            final int a = ((row - 1) * cols + col) * 3;
            final int b = (row * cols + col) * 3;
            final float from = points[a + 1];
            final float to = points[b + 1];
            if (y < Math.min(from, to) || y > Math.max(from, to)) {
                continue;
            }
            final float t = Math.abs(to - from) < 1.0E-4F ? 1 : (y - from) / (to - from);
            final float z = points[a + 2] + (points[b + 2] - points[a + 2]) * t;
            depth = Float.isNaN(depth) ? z : Math.max(depth, z);
        }
        return depth;
    }

    /** How far back the bottom of the cape is. */
    static float bottomDepth() {
        float sum = 0;
        for (int col = 0; col < cols; col++) {
            sum += points[((rows - 1) * cols + col) * 3 + 2];
        }
        return sum / cols;
    }

    /**
     * Measures the cape's angles (from straight down, towards the back) as seen from a hinge at the top
     * of something on the cape ({@code over}), or at the root of something under it.
     */
    static void angles(float hingeY, float hingeZ, boolean over) {
        java.util.Arrays.fill(angles, Double.NaN);
        for (int col = 0; col < cols; col++) {
            double lastReach = 0;
            double lastAngle = 0;
            for (int row = 0; row < rows; row++) {
                final int at = (row * cols + col) * 3;
                final double down = points[at + 1] - hingeY;
                final double back = points[at + 2] - hingeZ;
                final double reach = Math.sqrt(down * down + back * back);
                final double angle = Math.atan2(back, down);
                // What's over the cape only meets the part below its hinge; a tail can point up into the rest.
                if (row > 0 && (over ? down > 0 : back > 0)) {
                    final int to = Math.min(ANGLES - 1, (int) Math.floor(Math.max(reach, lastReach)));
                    for (int r = (int) Math.ceil(Math.min(reach, lastReach)); r <= to; r++) {
                        final double t = Math.abs(reach - lastReach) < 1.0E-4 ? 1 : (r - lastReach) / (reach - lastReach);
                        final double here = lastAngle + (angle - lastAngle) * t;
                        final int slot = col * ANGLES + r;
                        angles[slot] = Double.isNaN(angles[slot]) ? here
                                : over ? Math.max(angles[slot], here) : Math.min(angles[slot], here);
                    }
                }
                lastReach = reach;
                lastAngle = angle;
            }
        }
    }

    /** The cape's angle at a distance from the hinge last given to {@link #angles}, or NaN. */
    static double angle(float x, double reach) {
        final int col = column(x);
        final int r = (int) reach;
        if (col < 0 || r >= ANGLES - 1) {
            return Double.NaN;
        }
        final double a = angles[col * ANGLES + r];
        final double b = angles[col * ANGLES + r + 1];
        return Double.isNaN(a) ? b : Double.isNaN(b) ? a : a + (b - a) * (reach - r);
    }

    /**
     * Tilts a hanging hood out of the cape's way, in the space of the bone it hangs from.
     *
     * @param limb the player part the hood follows
     * @param adjustment the wearer's own offset for the cosmetic, in pixels, or null
     */
    static void pushHood(GeoModel.Box hood, ModelRenderer limb, float[] adjustment) {
        final float hingeY = Math.min(hood.maxY, NECK);
        final float hingeZ = Math.max(hood.minZ, BACK);
        final float depth = hood.maxZ - hingeZ - GAP;
        final float length = hingeY - hood.minY;
        if (depth <= 0 || length <= 0) {
            return;
        }
        final float shiftX = adjustment == null ? 0 : adjustment[0];
        final float shiftY = adjustment == null ? 0 : adjustment[1];
        final float shiftZ = adjustment == null ? 0 : adjustment[2];
        // The hood is a box: seen from the side, the cape may leave through its open bottom but not
        // through its back. "corner" is how far from the hinge the two meet.
        final double corner = Math.sqrt(depth * depth + length * length);
        double lift = 0;
        double lean = 0;
        int leans = 0;
        int count = 0;
        final float[] p = new float[3];
        for (int col = 0; col < cols; col++) {
            double lastDown = 0;
            double lastBack = 0;
            double lastX = 0;
            double topX = 0;
            boolean inside = false;
            for (int row = 0; row < rows; row++) {
                System.arraycopy(points, (row * cols + col) * 3, p, 0, 3);
                toLimb(limb, p);
                double x = -p[0] - shiftX; // GeckoLib space has X the other way round.
                double down = hingeY - (SHOULDERS - p[1]) + shiftY;
                double back = p[2] - hingeZ - shiftZ;
                double reach = Math.sqrt(down * down + back * back);
                if (row == 0) {
                    topX = x;
                }
                if (!inside) {
                    // A sneaking player's vanilla cape starts above the hood and comes in through its
                    // top; it only pushes from there on.
                    if (down < hingeY - hood.maxY || reach > corner) {
                        continue;
                    }
                    inside = true;
                    lastDown = down;
                    lastBack = back;
                    lastX = x;
                }
                final boolean leaves = reach > corner;
                if (leaves) {
                    // Only the part inside the hood pushes it: stop where the cape comes out.
                    final double before = Math.sqrt(lastDown * lastDown + lastBack * lastBack);
                    final double t = Math.max(0, Math.min(1, (corner - before) / Math.max(1.0E-4, reach - before)));
                    x = lastX + (x - lastX) * t;
                    down = lastDown + (down - lastDown) * t;
                    back = lastBack + (back - lastBack) * t;
                    reach = Math.sqrt(down * down + back * back);
                }
                if (reach > depth) {
                    lift = Math.max(lift, Math.atan2(back, down) - Math.asin(depth / reach));
                }
                within[count++] = x;
                within[count++] = reach;
                lastDown = down;
                lastBack = back;
                lastX = x;
                if (leaves) {
                    break;
                }
            }
            if (!inside) {
                continue;
            }
            lean += Math.atan2(lastX - topX, Math.max(1, Math.sqrt(lastDown * lastDown + lastBack * lastBack)));
            leans++;
        }
        final float liftDegrees = Math.min(MAX_LIFT, (float) Math.toDegrees(lift));
        final float leanDegrees = Math.max(-MAX_LEAN, Math.min(MAX_LEAN, (float) Math.toDegrees(lean / Math.max(1, leans))));
        if (count == 0) {
            return;
        }
        final double cos = Math.cos(Math.toRadians(leanDegrees));
        final double sin = Math.sin(Math.toRadians(leanDegrees));
        double widest = 0;
        for (int i = 0; i < count; i += 2) {
            widest = Math.max(widest, Math.abs(within[i] * cos - within[i + 1] * sin));
        }
        final float widen = Math.max(1, Math.min(MAX_WIDEN, (float) (widest + SIDE_GAP) / hood.halfWidth));
        lastLift = liftDegrees;
        lastLean = leanDegrees;
        lastWiden = widen;
        GlStateManager.translate(0, hingeY, hingeZ);
        GlStateManager.rotate(-liftDegrees, 1, 0, 0);
        GlStateManager.rotate(leanDegrees, 0, 0, 1);
        GlStateManager.scale(widen, 1, 1);
        GlStateManager.translate(0, -hingeY, -hingeZ);
    }

    /** From a limb's own space into the model's, as {@link ModelRenderer#postRender} does: X, then Y, then Z. */
    private static void fromLimb(ModelRenderer limb, float[] p) {
        turn(p, 1, 2, limb.rotateAngleX);
        turn(p, 2, 0, limb.rotateAngleY);
        turn(p, 0, 1, limb.rotateAngleZ);
        p[0] += limb.rotationPointX;
        p[1] += limb.rotationPointY;
        p[2] += limb.rotationPointZ;
    }

    private static void toLimb(ModelRenderer limb, float[] p) {
        p[0] -= limb.rotationPointX;
        p[1] -= limb.rotationPointY;
        p[2] -= limb.rotationPointZ;
        turn(p, 0, 1, -limb.rotateAngleZ);
        turn(p, 2, 0, -limb.rotateAngleY);
        turn(p, 1, 2, -limb.rotateAngleX);
    }

    /** Turns axis {@code a} towards axis {@code b}. */
    private static void turn(float[] p, int a, int b, float radians) {
        if (radians == 0) {
            return;
        }
        final double cos = Math.cos(radians);
        final double sin = Math.sin(radians);
        final double u = p[a] * cos - p[b] * sin;
        final double v = p[a] * sin + p[b] * cos;
        p[a] = (float) u;
        p[b] = (float) v;
    }
}
