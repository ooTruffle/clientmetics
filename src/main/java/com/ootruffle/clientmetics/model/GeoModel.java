package com.ootruffle.clientmetics.model;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.GLAllocation;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.WorldRenderer;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import org.lwjgl.opengl.GL11;

/**
 * A Bedrock {@code .geo.json} model (format 1.12), drawn with GeckoLib's conventions so Lunar's
 * GeckoLib cosmetics come out the way they were authored: X is mirrored into Java's model space,
 * X and Y rotations are negated, and rotations apply Z, then Y, then X about each bone's pivot.
 * Units are pixels; the caller scales by 1/16. Each bone's cubes are baked into a display list on
 * first draw.
 */
public final class GeoModel {

    public static final class Bone {
        public final String name;
        final String parentName;
        /** Pivot in Java space (X already mirrored). */
        final float[] pivot;
        /** Base rotation in degrees, in Bedrock's sign convention. */
        final float[] rotation;
        final List<float[]> quads = new ArrayList<>();
        final List<Bone> children = new ArrayList<>();
        int displayList = -1;
        boolean root;
        /** The bone this one hangs from, or null for a top-level one. */
        public Bone parent;
        /** For a hood hanging down the back: its box, so the cape can push it; otherwise null. */
        public Box hangingHood;
        /** How the cape moves it, worked out by the renderer the first time it's needed. */
        public Object capeMount;
        /** Points all over its cubes, for the cape to push against. */
        private float[] surface;
        /** {@link GeoModel#cloud} at rest, kept: most cosmetics in the cape's way never animate. */
        private float[] restCloud;

        /** A top-level bone (no parent, or a parent the file doesn't define). */
        public boolean isRoot() {
            return root;
        }

        Bone(String name, String parentName, float[] pivot, float[] rotation) {
            this.name = name;
            this.parentName = parentName;
            this.pivot = pivot;
            this.rotation = rotation;
        }

        /** Its name and those of everything under it. */
        public void names(StringBuilder out) {
            out.append(name).append(' ');
            for (Bone child : children) {
                child.names(out);
            }
        }

        /** Whether a hanging hood, which is pushed on its own, is under it. */
        public boolean holdsHood() {
            for (Bone child : children) {
                if (child.hangingHood != null || child.holdsHood()) {
                    return true;
                }
            }
            return false;
        }

        private float[] surface() {
            if (surface == null) {
                final Points out = new Points();
                for (float[] q : quads) {
                    out.quad(q, 5);
                }
                surface = out.toArray();
            }
            return surface;
        }
    }

    /** Collects x, y, z points. */
    static final class Points {
        /** How far apart points on a face are, at most, in its own units. */
        private static final float SPACING = 2.5F;
        private static final int MOST = 8;
        private float[] data = new float[96];
        private int size;

        void add(float x, float y, float z) {
            if (size + 3 > data.length) {
                data = java.util.Arrays.copyOf(data, data.length * 2);
            }
            data[size++] = x;
            data[size++] = y;
            data[size++] = z;
        }

        /** A grid over a quad of 4 corners, {@code stride} floats apart. */
        void quad(float[] q, int stride) {
            final int across = steps(q, 0, stride);
            final int down = steps(q, 0, stride * 3);
            for (int i = 0; i <= across; i++) {
                for (int j = 0; j <= down; j++) {
                    final float u = i / (float) across;
                    final float v = j / (float) down;
                    add(q[0] + (q[stride] - q[0]) * u + (q[stride * 3] - q[0]) * v,
                            q[1] + (q[stride + 1] - q[1]) * u + (q[stride * 3 + 1] - q[1]) * v,
                            q[2] + (q[stride + 2] - q[2]) * u + (q[stride * 3 + 2] - q[2]) * v);
                }
            }
        }

        private static int steps(float[] q, int a, int b) {
            final float dx = q[b] - q[a];
            final float dy = q[b + 1] - q[a + 1];
            final float dz = q[b + 2] - q[a + 2];
            return Math.max(1, Math.min(MOST, (int) Math.ceil(Math.sqrt(dx * dx + dy * dy + dz * dz) / SPACING)));
        }

        float[] toArray() {
            return java.util.Arrays.copyOf(data, size);
        }
    }

    /**
     * Points all over a bone and everything under it, in the space the bone is drawn in, posed by
     * {@code hook} (or at rest with null). Must match {@link #renderBone}'s transforms. The array may be
     * shared between calls: don't change it.
     */
    public static float[] cloud(Bone bone, BoneHook hook) {
        if (hook == null || atRest(bone, hook)) {
            if (bone.restCloud == null) {
                bone.restCloud = build(bone, null);
            }
            return bone.restCloud;
        }
        return build(bone, hook);
    }

    /** Whether nothing under {@code bone} is posed or left out this time, so it's in its rest shape. */
    private static boolean atRest(Bone bone, BoneHook hook) {
        if (hook.skip(bone) || hook.pose(bone) != null) {
            return false;
        }
        for (Bone child : bone.children) {
            if (!atRest(child, hook)) {
                return false;
            }
        }
        return true;
    }

    private static float[] build(Bone bone, BoneHook hook) {
        final Points out = new Points();
        final double[] identity = {1, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0};
        collect(bone, hook, identity, out);
        return out.toArray();
    }

    /** {@code m} is three rows of a rotation and scale, then an offset. */
    private static void collect(Bone bone, BoneHook hook, double[] m, Points out) {
        if (hook != null && hook.skip(bone)) {
            return;
        }
        final GeoAnimation.Pose pose = hook == null ? null : hook.pose(bone);
        double[] at = m;
        if (pose != null || bone.rotation[0] != 0 || bone.rotation[1] != 0 || bone.rotation[2] != 0) {
            final double rx = Math.toRadians(-(bone.rotation[0] + (pose == null ? 0 : pose.rotation[0])));
            final double ry = Math.toRadians(-(bone.rotation[1] + (pose == null ? 0 : pose.rotation[1])));
            final double rz = Math.toRadians(bone.rotation[2] + (pose == null ? 0 : pose.rotation[2]));
            final double cx = Math.cos(rx);
            final double sx = Math.sin(rx);
            final double cy = Math.cos(ry);
            final double sy = Math.sin(ry);
            final double cz = Math.cos(rz);
            final double sz = Math.sin(rz);
            final double[] r = {
                cz * cy, cz * sy * sx - sz * cx, cz * sy * cx + sz * sx,
                sz * cy, sz * sy * sx + cz * cx, sz * sy * cx - cz * sx,
                -sy, cy * sx, cy * cx};
            final double[] move = {bone.pivot[0], bone.pivot[1], bone.pivot[2]};
            if (pose != null) {
                if (pose.scale[0] == 0 && pose.scale[1] == 0 && pose.scale[2] == 0) {
                    return;
                }
                for (int i = 0; i < 9; i++) {
                    r[i] *= pose.scale[i % 3];
                }
                move[0] -= pose.position[0];
                move[1] += pose.position[1];
                move[2] += pose.position[2];
            }
            for (int row = 0; row < 3; row++) {
                move[row] -= r[row * 3] * bone.pivot[0] + r[row * 3 + 1] * bone.pivot[1] + r[row * 3 + 2] * bone.pivot[2];
            }
            at = new double[12];
            for (int row = 0; row < 3; row++) {
                for (int col = 0; col < 3; col++) {
                    at[row * 3 + col] = m[row * 3] * r[col] + m[row * 3 + 1] * r[3 + col] + m[row * 3 + 2] * r[6 + col];
                }
                at[9 + row] = m[row * 3] * move[0] + m[row * 3 + 1] * move[1] + m[row * 3 + 2] * move[2] + m[9 + row];
            }
        }
        final float[] p = bone.surface();
        for (int i = 0; i < p.length; i += 3) {
            out.add((float) (at[0] * p[i] + at[1] * p[i + 1] + at[2] * p[i + 2] + at[9]),
                    (float) (at[3] * p[i] + at[4] * p[i + 1] + at[5] * p[i + 2] + at[10]),
                    (float) (at[6] * p[i] + at[7] * p[i + 1] + at[8] * p[i + 2] + at[11]));
        }
        for (Bone child : bone.children) {
            collect(child, hook, at, out);
        }
    }

    /** Works out each bone's pose once per drawing, as animations may change variables as they go. */
    public static final class Poses {
        private final Map<Bone, GeoAnimation.Pose> known = new java.util.IdentityHashMap<>();

        public GeoAnimation.Pose get(Bone bone, java.util.function.Function<Bone, GeoAnimation.Pose> pose) {
            if (known.containsKey(bone)) {
                return known.get(bone);
            }
            final GeoAnimation.Pose made = pose.apply(bone);
            known.put(bone, made);
            return made;
        }
    }

    /** A bone's extent in pixels (Y up from the feet, Z towards the back). */
    public static final class Box {
        /** Furthest it reaches to either side of the middle. */
        public float halfWidth;
        public float minY = Float.MAX_VALUE;
        public float maxY = -Float.MAX_VALUE;
        public float minZ = Float.MAX_VALUE;
        public float maxZ = -Float.MAX_VALUE;

        private void add(Bone bone) {
            for (float[] q : bone.quads) {
                for (int i = 0; i < 4; i++) {
                    halfWidth = Math.max(halfWidth, Math.abs(q[i * 5]));
                    minY = Math.min(minY, q[i * 5 + 1]);
                    maxY = Math.max(maxY, q[i * 5 + 1]);
                    minZ = Math.min(minZ, q[i * 5 + 2]);
                    maxZ = Math.max(maxZ, q[i * 5 + 2]);
                }
            }
            for (Bone child : bone.children) {
                add(child);
            }
        }

        /**
         * The box of a hood worn down: a bone named for a hood, entirely behind the wearer's neck.
         * One that's up (round the head) or a shoulder cloak reaches in front of the back.
         */
        private static Box hangingHood(Bone bone) {
            if (!bone.name.toLowerCase(java.util.Locale.ROOT).contains("hood")
                    || bone.rotation[0] != 0 || bone.rotation[1] != 0 || bone.rotation[2] != 0) {
                return null;
            }
            final Box box = new Box();
            box.add(bone);
            return box.minZ >= 0 && box.maxZ > 3 && box.minY >= 14 && box.minY < 23 && box.maxY <= 28 ? box : null;
        }
    }

    /** Per-bone hooks while drawing: animation pose and attachment to the player's limbs. */
    public interface BoneHook {
        /** Called in the parent bone's space, before this bone's own transform. */
        void beforeBone(Bone bone);

        /** The animation pose for this bone, or null for none. */
        GeoAnimation.Pose pose(Bone bone);

        /** Restores any render state set for this bone and its children. */
        default void afterBone(Bone bone) {}

        /** Whether to leave this bone, and everything under it, out. */
        default boolean skip(Bone bone) {
            return false;
        }

        /**
         * Whether this bone's cubes, and everything under it, are drawn. A bone that isn't still
         * moves its children, so a subtree can be drawn on its own (an arm in first person).
         */
        default boolean draws(Bone bone) {
            return true;
        }
    }

    public final float textureWidth;
    public final float textureHeight;
    private final List<Bone> roots = new ArrayList<>();

    private GeoModel(float textureWidth, float textureHeight) {
        this.textureWidth = textureWidth;
        this.textureHeight = textureHeight;
    }

    public static GeoModel parse(JsonObject root) {
        final JsonArray geometries = root.getAsJsonArray("minecraft:geometry");
        if (geometries == null || geometries.size() == 0) {
            throw new IllegalArgumentException("no minecraft:geometry");
        }
        final JsonObject geo = geometries.get(0).getAsJsonObject();
        final JsonObject desc = geo.has("description") ? geo.getAsJsonObject("description") : new JsonObject();
        final GeoModel model = new GeoModel(
                desc.has("texture_width") ? desc.get("texture_width").getAsFloat() : 64,
                desc.has("texture_height") ? desc.get("texture_height").getAsFloat() : 64);

        final Map<String, Bone> byName = new HashMap<>();
        final List<Bone> all = new ArrayList<>();
        if (geo.has("bones")) {
            for (JsonElement e : geo.getAsJsonArray("bones")) {
                final JsonObject b = e.getAsJsonObject();
                final float[] pivot = vec(b.get("pivot"), 0);
                pivot[0] = -pivot[0];
                final Bone bone = new Bone(b.get("name").getAsString(),
                        b.has("parent") ? b.get("parent").getAsString() : null, pivot, vec(b.get("rotation"), 0));
                if (b.has("cubes")) {
                    for (JsonElement c : b.getAsJsonArray("cubes")) {
                        model.addCube(bone, c.getAsJsonObject());
                    }
                }
                byName.put(bone.name, bone);
                all.add(bone);
            }
        }
        for (Bone bone : all) {
            final Bone parent = bone.parentName == null ? null : byName.get(bone.parentName);
            if (parent != null && parent != bone) {
                parent.children.add(bone);
                bone.parent = parent;
            } else {
                bone.root = true;
                model.roots.add(bone);
            }
        }
        // From the roots down, so a hood's own sub-bones are never taken for a second hood whatever
        // order the file lists them in (and bones in a parent loop, which are never drawn, are left out).
        for (Bone top : model.roots) {
            markHoods(top, false);
        }
        return model;
    }

    private static void markHoods(Bone bone, boolean underHood) {
        bone.hangingHood = underHood ? null : Box.hangingHood(bone);
        for (Bone child : bone.children) {
            markHoods(child, underHood || bone.hangingHood != null);
        }
    }

    /** Whether the model has nothing to draw (only locators, as particle effects have). */
    public boolean isEmpty() {
        final List<Bone> stack = new ArrayList<>(roots);
        while (!stack.isEmpty()) {
            final Bone b = stack.remove(stack.size() - 1);
            if (!b.quads.isEmpty()) {
                return false;
            }
            stack.addAll(b.children);
        }
        return true;
    }

    public void render(BoneHook hook) {
        for (Bone bone : roots) {
            renderBone(bone, hook, false);
        }
    }

    private void renderBone(Bone bone, BoneHook hook, boolean parentDrawn) {
        if (hook.skip(bone)) {
            return;
        }
        final boolean drawn = parentDrawn || hook.draws(bone);
        GlStateManager.pushMatrix();
        hook.beforeBone(bone);
        final GeoAnimation.Pose pose = hook.pose(bone);
        double rx = bone.rotation[0];
        double ry = bone.rotation[1];
        double rz = bone.rotation[2];
        if (pose != null) {
            GlStateManager.translate(-pose.position[0], pose.position[1], pose.position[2]);
            rx += pose.rotation[0];
            ry += pose.rotation[1];
            rz += pose.rotation[2];
        }
        GlStateManager.translate(bone.pivot[0], bone.pivot[1], bone.pivot[2]);
        if (rz != 0) {
            GlStateManager.rotate((float) rz, 0, 0, 1);
        }
        if (ry != 0) {
            GlStateManager.rotate((float) -ry, 0, 1, 0);
        }
        if (rx != 0) {
            GlStateManager.rotate((float) -rx, 1, 0, 0);
        }
        if (pose != null && (pose.scale[0] != 1 || pose.scale[1] != 1 || pose.scale[2] != 1)) {
            GlStateManager.scale(pose.scale[0], pose.scale[1], pose.scale[2]);
        }
        GlStateManager.translate(-bone.pivot[0], -bone.pivot[1], -bone.pivot[2]);
        final boolean hidden = pose != null && pose.scale[0] == 0 && pose.scale[1] == 0 && pose.scale[2] == 0;
        if (!hidden) {
            if (drawn && !bone.quads.isEmpty()) {
                if (bone.displayList < 0) {
                    bone.displayList = compile(bone);
                }
                GlStateManager.callList(bone.displayList);
            }
            for (Bone child : bone.children) {
                renderBone(child, hook, drawn);
            }
        }
        GlStateManager.popMatrix();
        hook.afterBone(bone);
    }

    /** Frees the display lists (render thread). */
    public void delete() {
        final List<Bone> stack = new ArrayList<>(roots);
        while (!stack.isEmpty()) {
            final Bone b = stack.remove(stack.size() - 1);
            if (b.displayList >= 0) {
                GLAllocation.deleteDisplayLists(b.displayList);
                b.displayList = -1;
            }
            stack.addAll(b.children);
        }
    }

    private static int compile(Bone bone) {
        final int list = GLAllocation.generateDisplayLists(1);
        GL11.glNewList(list, GL11.GL_COMPILE);
        final Tessellator tess = Tessellator.getInstance();
        final WorldRenderer wr = tess.getWorldRenderer();
        wr.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_TEX_NORMAL);
        for (float[] q : bone.quads) {
            // q: 4 x (x, y, z, u, v) then normal x, y, z
            for (int i = 0; i < 4; i++) {
                final int o = i * 5;
                wr.pos(q[o], q[o + 1], q[o + 2]).tex(q[o + 3], q[o + 4]).normal(q[20], q[21], q[22]).endVertex();
            }
        }
        tess.draw();
        GL11.glEndList();
        return list;
    }

    // ---- cube building ----

    private static final String[] FACES = {"north", "south", "east", "west", "up", "down"};

    private void addCube(Bone bone, JsonObject c) {
        final float[] origin = vec(c.get("origin"), 0);
        final float[] size = vec(c.get("size"), 0);
        final float inflate = c.has("inflate") ? c.get("inflate").getAsFloat() : 0;
        final boolean mirror = c.has("mirror") && c.get("mirror").getAsBoolean();
        // Java space: X mirrored.
        final float x1 = -(origin[0] + size[0]) - inflate;
        final float x2 = -origin[0] + inflate;
        final float y1 = origin[1] - inflate;
        final float y2 = origin[1] + size[1] + inflate;
        final float z1 = origin[2] - inflate;
        final float z2 = origin[2] + size[2] + inflate;

        final float[] cubePivot = vec(c.get("pivot"), 0);
        cubePivot[0] = -cubePivot[0];
        final float[] cubeRot = vec(c.get("rotation"), 0);

        final Map<String, float[]> uvs = faceUvs(c.get("uv"), size, mirror);
        for (String face : FACES) {
            final float[] uv = uvs.get(face);
            if (uv == null) {
                continue;
            }
            final float[][] corners = corners(face, x1, x2, y1, y2, z1, z2);
            final float[] normal = normal(face);
            final float u0 = uv[0] / textureWidth;
            final float v0 = uv[1] / textureHeight;
            final float u1 = (uv[0] + uv[2]) / textureWidth;
            final float v1 = (uv[1] + uv[3]) / textureHeight;
            final float[][] tex = {{u0, v0}, {u1, v0}, {u1, v1}, {u0, v1}};
            final float[] quad = new float[23];
            for (int i = 0; i < 4; i++) {
                final float[] p = rotate(corners[i], cubePivot, cubeRot);
                quad[i * 5] = p[0];
                quad[i * 5 + 1] = p[1];
                quad[i * 5 + 2] = p[2];
                quad[i * 5 + 3] = tex[i][0];
                quad[i * 5 + 4] = tex[i][1];
            }
            final float[] n = rotate(normal, new float[3], cubeRot);
            quad[20] = n[0];
            quad[21] = n[1];
            quad[22] = n[2];
            bone.quads.add(quad);
        }
    }

    /** Face UVs as {u, v, width, height} in texture pixels (negative sizes flip). */
    private static Map<String, float[]> faceUvs(JsonElement uvJson, float[] size, boolean mirror) {
        final Map<String, float[]> out = new HashMap<>();
        if (uvJson == null) {
            return out;
        }
        if (uvJson.isJsonArray()) {
            // Box UV, laid out like a vanilla ModelBox.
            final float u = uvJson.getAsJsonArray().get(0).getAsFloat();
            final float v = uvJson.getAsJsonArray().get(1).getAsFloat();
            final float w = (float) Math.floor(size[0]);
            final float h = (float) Math.floor(size[1]);
            final float d = (float) Math.floor(size[2]);
            out.put("east", new float[]{u, v + d, d, h});
            out.put("north", new float[]{u + d, v + d, w, h});
            out.put("west", new float[]{u + d + w, v + d, d, h});
            out.put("south", new float[]{u + d + w + d, v + d, w, h});
            out.put("up", new float[]{u + d, v, w, d});
            out.put("down", new float[]{u + d + w, v + d, w, -d});
            if (mirror) {
                for (float[] f : out.values()) {
                    f[0] += f[2];
                    f[2] = -f[2];
                }
                final float[] east = out.get("east");
                out.put("east", out.get("west"));
                out.put("west", east);
            }
            return out;
        }
        final JsonObject faces = uvJson.getAsJsonObject();
        for (String face : FACES) {
            final JsonElement f = faces.get(face);
            if (f == null || !f.isJsonObject()) {
                continue;
            }
            final JsonObject o = f.getAsJsonObject();
            final float[] uv = vec(o.get("uv"), 0);
            final float[] uvSize = vec(o.get("uv_size"), 0);
            out.put(face, new float[]{uv[0], uv[1], uvSize[0], uvSize[1]});
        }
        return out;
    }

    /** Corners top-left, top-right, bottom-right, bottom-left as seen from outside the face. */
    private static float[][] corners(String face, float x1, float x2, float y1, float y2, float z1, float z2) {
        switch (face) {
            case "north":
                return new float[][]{{x2, y2, z1}, {x1, y2, z1}, {x1, y1, z1}, {x2, y1, z1}};
            case "south":
                return new float[][]{{x1, y2, z2}, {x2, y2, z2}, {x2, y1, z2}, {x1, y1, z2}};
            case "east":
                return new float[][]{{x2, y2, z2}, {x2, y2, z1}, {x2, y1, z1}, {x2, y1, z2}};
            case "west":
                return new float[][]{{x1, y2, z1}, {x1, y2, z2}, {x1, y1, z2}, {x1, y1, z1}};
            case "up":
                return new float[][]{{x1, y2, z1}, {x2, y2, z1}, {x2, y2, z2}, {x1, y2, z2}};
            default:
                return new float[][]{{x1, y1, z2}, {x2, y1, z2}, {x2, y1, z1}, {x1, y1, z1}};
        }
    }

    private static float[] normal(String face) {
        switch (face) {
            case "north":
                return new float[]{0, 0, -1};
            case "south":
                return new float[]{0, 0, 1};
            case "east":
                return new float[]{1, 0, 0};
            case "west":
                return new float[]{-1, 0, 0};
            case "up":
                return new float[]{0, 1, 0};
            default:
                return new float[]{0, -1, 0};
        }
    }

    /** Rotates {@code p} about {@code pivot}: X, then Y, then Z (GeckoLib signs: X and Y negated). */
    private static float[] rotate(float[] p, float[] pivot, float[] rotDeg) {
        double x = p[0] - pivot[0];
        double y = p[1] - pivot[1];
        double z = p[2] - pivot[2];
        if (rotDeg[0] != 0) {
            final double a = Math.toRadians(-rotDeg[0]);
            final double ny = y * Math.cos(a) - z * Math.sin(a);
            final double nz = y * Math.sin(a) + z * Math.cos(a);
            y = ny;
            z = nz;
        }
        if (rotDeg[1] != 0) {
            final double a = Math.toRadians(-rotDeg[1]);
            final double nx = x * Math.cos(a) + z * Math.sin(a);
            final double nz = -x * Math.sin(a) + z * Math.cos(a);
            x = nx;
            z = nz;
        }
        if (rotDeg[2] != 0) {
            final double a = Math.toRadians(rotDeg[2]);
            final double nx = x * Math.cos(a) - y * Math.sin(a);
            final double ny = x * Math.sin(a) + y * Math.cos(a);
            x = nx;
            y = ny;
        }
        return new float[]{(float) (x + pivot[0]), (float) (y + pivot[1]), (float) (z + pivot[2])};
    }

    private static float[] vec(JsonElement e, float def) {
        final float[] out = {def, def, def};
        if (e != null && e.isJsonArray()) {
            final JsonArray a = e.getAsJsonArray();
            for (int i = 0; i < Math.min(3, a.size()); i++) {
                out[i] = a.get(i).getAsFloat();
            }
        }
        return out;
    }

}
