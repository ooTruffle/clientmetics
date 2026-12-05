package com.ootruffle.clientmetics.asset;

import com.ootruffle.clientmetics.Clientmetics;
import com.ootruffle.clientmetics.Config;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Badlion's cape MD5 model, posed with one of its own animations. Badlion draws capes with
 * {@code cloak_v2.md5mesh} and a {@code rect}, {@code curved} or {@code dynamic} animation selected
 * by the cosmetic's {@code cloakRenderType}. The mesh hangs down -Z, is about 10 wide at rest (the
 * animation spreads it wider), and uses the 88×92 cape atlas directly.
 *
 * <p>Loaded off the client thread; {@link #get} returns null until the model and animation are ready.
 */
public final class BadlionCapeModel {

    private static final String MODELS = "assets/minecraft/blc/textures/cosmetics/cloak/models/";
    private static final Pattern JOINT = Pattern.compile(
            "\"(\\w+)\"\\s+(-?\\d+)\\s+\\(\\s*([-0-9.]+)\\s+([-0-9.]+)\\s+([-0-9.]+)\\s*\\)\\s+"
                    + "\\(\\s*([-0-9.]+)\\s+([-0-9.]+)\\s+([-0-9.]+)\\s*\\)");
    private static final Pattern WEIGHT = Pattern.compile(
            "weight\\s+\\d+\\s+(\\d+)\\s+([-0-9.]+)\\s+\\(\\s*([-0-9.]+)\\s+([-0-9.]+)\\s+([-0-9.]+)\\s*\\)");
    private static final Pattern VERT = Pattern.compile(
            "vert\\s+(\\d+)\\s+\\(\\s*([-0-9.]+)\\s+([-0-9.]+)\\s*\\)\\s+(\\d+)\\s+(\\d+)");
    private static final Pattern TRI = Pattern.compile("tri\\s+\\d+\\s+(\\d+)\\s+(\\d+)\\s+(\\d+)");
    private static final Pattern HIERARCHY = Pattern.compile("\"(\\w+)\"\\s+(-?\\d+)\\s+(\\d+)\\s+(\\d+)");
    private static final Pattern BASE = Pattern.compile(
            "\\(\\s*([-0-9.]+)\\s+([-0-9.]+)\\s+([-0-9.]+)\\s*\\)\\s*"
                    + "\\(\\s*([-0-9.]+)\\s+([-0-9.]+)\\s+([-0-9.]+)\\s*\\)");

    private static final Map<String, BadlionCapeModel> CACHE = new ConcurrentHashMap<>();
    private static final Map<String, AtomicBoolean> LOADING = new ConcurrentHashMap<>();

    /** 3 floats per vertex, per frame. */
    private final float[][][] frames;
    /** 2 floats per vertex. */
    private final float[] uvs;
    /** 3 vertex indices per triangle. */
    private final int[] triangles;
    private final int frameCount;

    private BadlionCapeModel(float[][][] frames, float[] uvs, int[] triangles, int frameCount) {
        this.frames = frames;
        this.uvs = uvs;
        this.triangles = triangles;
        this.frameCount = frameCount;
    }

    public static BadlionCapeModel get(String model, String animation) {
        final String key = model + "/" + animation;
        final BadlionCapeModel loaded = CACHE.get(key);
        if (loaded != null) {
            return loaded;
        }
        if (LOADING.computeIfAbsent(key, k -> new AtomicBoolean()).compareAndSet(false, true)) {
            Assets.EXECUTOR.execute(() -> load(key, model, animation));
        }
        return null;
    }

    private static void load(String key, String model, String animation) {
        try {
            final byte[] meshBytes = BadlionAssets.file(MODELS + model + "/" + model + ".md5mesh");
            final byte[] animBytes = BadlionAssets.file(MODELS + model + "/" + animation + ".md5anim");
            if (meshBytes == null || animBytes == null) {
                Clientmetics.LOGGER.info("No Badlion cape model {} ({}) in the local install", model, animation);
                return;
            }
            CACHE.put(key, parse(new String(meshBytes, StandardCharsets.UTF_8),
                    new String(animBytes, StandardCharsets.UTF_8)));
            final BadlionCapeModel loaded = CACHE.get(key);
            if (Config.get().debug) {
                Clientmetics.LOGGER.info("Loaded Badlion cape model {} ({}): {} frames",
                        model, animation, loaded.frameCount());
            }
        } catch (Exception e) {
            Clientmetics.LOGGER.warn("Couldn't load Badlion cape model {} ({}): {}", model, animation, e.toString());
        }
    }

    public int frameCount() {
        return frameCount;
    }

    public float[][] frame(int index) {
        return frames[Math.floorMod(index, frameCount)];
    }

    public float[] uvs() {
        return uvs;
    }

    public int[] triangles() {
        return triangles;
    }

    // ---- parsing ----

    private static BadlionCapeModel parse(String mesh, String animation) {
        final List<String> jointNames = new ArrayList<>();
        final int[] parents = new int[64];
        final double[][] jointPos = new double[64][3];
        final double[][] jointQuat = new double[64][4];
        final Matcher joint = JOINT.matcher(mesh);
        int jointCount = 0;
        while (joint.find()) {
            jointNames.add(joint.group(1));
            parents[jointCount] = Integer.parseInt(joint.group(2));
            jointPos[jointCount] = new double[]{d(joint.group(3)), d(joint.group(4)), d(joint.group(5))};
            jointQuat[jointCount] = quat(d(joint.group(6)), d(joint.group(7)), d(joint.group(8)));
            jointCount++;
        }

        final List<double[]> weights = new ArrayList<>();
        final List<Integer> weightJoints = new ArrayList<>();
        final Matcher weight = WEIGHT.matcher(mesh);
        while (weight.find()) {
            weightJoints.add(Integer.parseInt(weight.group(1)));
            weights.add(new double[]{d(weight.group(2)), d(weight.group(3)), d(weight.group(4)), d(weight.group(5))});
        }

        final List<float[]> verts = new ArrayList<>();
        final List<int[]> vertWeights = new ArrayList<>();
        final Matcher vert = VERT.matcher(mesh);
        while (vert.find()) {
            verts.add(new float[]{(float) d(vert.group(2)), (float) d(vert.group(3))});
            final int start = Integer.parseInt(vert.group(4));
            final int count = Integer.parseInt(vert.group(5));
            final int[] indices = new int[count];
            for (int i = 0; i < count; i++) {
                indices[i] = start + i;
            }
            vertWeights.add(indices);
        }

        final List<Integer> tris = new ArrayList<>();
        final Matcher tri = TRI.matcher(mesh);
        while (tri.find()) {
            tris.add(Integer.parseInt(tri.group(1)));
            tris.add(Integer.parseInt(tri.group(2)));
            tris.add(Integer.parseInt(tri.group(3)));
        }

        // Animation hierarchy, baseframe and frames.
        final String hierarchyBlock = block(animation, "hierarchy {");
        final List<String> animJoints = new ArrayList<>();
        final List<int[]> hier = new ArrayList<>();
        final Matcher h = HIERARCHY.matcher(hierarchyBlock);
        while (h.find()) {
            animJoints.add(h.group(1));
            hier.add(new int[]{Integer.parseInt(h.group(2)), Integer.parseInt(h.group(3)), Integer.parseInt(h.group(4))});
        }
        final String baseBlock = block(animation, "baseframe {");
        final List<double[]> base = new ArrayList<>();
        final Matcher b = BASE.matcher(baseBlock);
        while (b.find()) {
            base.add(new double[]{d(b.group(1)), d(b.group(2)), d(b.group(3)), d(b.group(4)), d(b.group(5)), d(b.group(6))});
        }

        final int frameRate = intValue(animation, "frameRate");
        final int numFrames = intValue(animation, "numFrames");
        final List<float[][]> posedFrames = new ArrayList<>();
        for (int f = 0; f < numFrames; f++) {
            final String frameBlock = frameBlock(animation, f);
            if (frameBlock == null) {
                break;
            }
            final String[] parts = frameBlock.trim().split("\\s+");
            final double[] comps = new double[parts.length];
            for (int i = 0; i < parts.length; i++) {
                comps[i] = d(parts[i]);
            }
            posedFrames.add(pose(jointNames, parents, jointPos, jointQuat, hier, base, comps,
                    weights, weightJoints, verts, vertWeights));
        }

        if (posedFrames.isEmpty()) {
            posedFrames.add(pose(jointNames, parents, jointPos, jointQuat, hier, base, null,
                    weights, weightJoints, verts, vertWeights));
        }

        final float[] uv = new float[verts.size() * 2];
        for (int i = 0; i < verts.size(); i++) {
            uv[i * 2] = verts.get(i)[0];
            uv[i * 2 + 1] = verts.get(i)[1];
        }
        final int[] triangles = new int[tris.size()];
        for (int i = 0; i < tris.size(); i++) {
            triangles[i] = tris.get(i);
        }
        return new BadlionCapeModel(posedFrames.toArray(new float[posedFrames.size()][][]), uv, triangles,
                Math.max(1, posedFrames.size()));
    }

    /** Poses every vertex for one animation frame. */
    private static float[][] pose(List<String> meshJoints, int[] parents, double[][] jointPos, double[][] jointQuat,
                                 List<int[]> hier, List<double[]> base, double[] components,
                                 List<double[]> weights, List<Integer> weightJoints,
                                 List<float[]> verts, List<int[]> vertWeights) {
        final int n = hier.size();
        final double[][] gpos = new double[n][3];
        final double[][] gquat = new double[n][4];
        int component = 0;
        for (int i = 0; i < n; i++) {
            final int[] h = hier.get(i);
            final double[] b = base.get(i);
            final double[] p = {b[0], b[1], b[2]};
            double[] q = quat(b[3], b[4], b[5]);
            final int flags = h[1];
            if (components != null) {
                int c = h[2];
                if ((flags & 1) != 0) p[0] = components[c++];
                if ((flags & 2) != 0) p[1] = components[c++];
                if ((flags & 4) != 0) p[2] = components[c++];
                if ((flags & 8) != 0) {
                    q = quat(components[c], components[c + 1], components[c + 2]);
                }
            }
            final int parent = h[0];
            if (parent < 0) {
                gpos[i] = p;
                gquat[i] = q;
            } else {
                final double[] r = rotate(gquat[parent], p);
                gpos[i] = new double[]{gpos[parent][0] + r[0], gpos[parent][1] + r[1], gpos[parent][2] + r[2]};
                gquat[i] = multiply(gquat[parent], q);
            }
        }
        final float[][] out = new float[verts.size()][3];
        for (int v = 0; v < verts.size(); v++) {
            double x = 0, y = 0, z = 0;
            for (int index : vertWeights.get(v)) {
                final double[] w = weights.get(index);
                final int j = weightJoints.get(index);
                final double[] r = rotate(gquat[j], new double[]{w[1], w[2], w[3]});
                x += w[0] * (gpos[j][0] + r[0]);
                y += w[0] * (gpos[j][1] + r[1]);
                z += w[0] * (gpos[j][2] + r[2]);
            }
            out[v][0] = (float) x;
            out[v][1] = (float) y;
            out[v][2] = (float) z;
        }
        return out;
    }

    private static String block(String text, String marker) {
        final int start = text.indexOf(marker);
        if (start < 0) {
            return "";
        }
        final int end = text.indexOf('}', start);
        return end < 0 ? "" : text.substring(start + marker.length(), end);
    }

    private static String frameBlock(String text, int frame) {
        final String marker = "frame " + frame + " {";
        final int start = text.indexOf(marker);
        if (start < 0) {
            return null;
        }
        final int end = text.indexOf('}', start);
        return end < 0 ? null : text.substring(start + marker.length(), end);
    }

    private static int intValue(String text, String key) {
        final Matcher m = Pattern.compile(key + "\\s+(\\d+)").matcher(text);
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    private static double d(String s) {
        try {
            return Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** MD5 stores three quaternion components; w is the positive root. */
    private static double[] quat(double x, double y, double z) {
        final double w = Math.sqrt(Math.max(0, 1 - x * x - y * y - z * z));
        return new double[]{w, x, y, z};
    }

    private static double[] multiply(double[] a, double[] b) {
        return new double[]{
                a[0] * b[0] - a[1] * b[1] - a[2] * b[2] - a[3] * b[3],
                a[0] * b[1] + a[1] * b[0] + a[2] * b[3] - a[3] * b[2],
                a[0] * b[2] - a[1] * b[3] + a[2] * b[0] + a[3] * b[1],
                a[0] * b[3] + a[1] * b[2] - a[2] * b[1] + a[3] * b[0]};
    }

    private static double[] rotate(double[] q, double[] v) {
        final double w = q[0], x = q[1], y = q[2], z = q[3];
        final double tx = 2 * (y * v[2] - z * v[1]);
        final double ty = 2 * (z * v[0] - x * v[2]);
        final double tz = 2 * (x * v[1] - y * v[0]);
        return new double[]{
                v[0] + w * tx + (y * tz - z * ty),
                v[1] + w * ty + (z * tx - x * tz),
                v[2] + w * tz + (x * ty - y * tx)};
    }
}
