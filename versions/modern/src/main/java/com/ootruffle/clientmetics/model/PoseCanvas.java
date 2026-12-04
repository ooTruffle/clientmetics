package com.ootruffle.clientmetics.model;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.List;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import org.joml.Quaternionf;

/**
 * {@link ModelCanvas} for modern versions: a {@link PoseStack}, and each bone or OBJ handed to the
 * frame's {@link SubmitNodeCollector} as custom geometry in one render type (one texture). The
 * vertices are sent every frame: nothing is baked, so there's nothing to free.
 */
public final class PoseCanvas implements ModelCanvas {

    private final PoseStack pose;
    private final SubmitNodeCollector collector;
    private final RenderType type;
    private final int light;

    public PoseCanvas(PoseStack pose, SubmitNodeCollector collector, RenderType type, int light) {
        this.pose = pose;
        this.collector = collector;
        this.type = type;
        this.light = light;
    }

    @Override
    public void push() {
        pose.pushPose();
    }

    @Override
    public void pop() {
        pose.popPose();
    }

    @Override
    public void translate(float x, float y, float z) {
        pose.translate(x, y, z);
    }

    @Override
    public void rotate(float degrees, float x, float y, float z) {
        // GL's glRotate took any axis; JOML wants it unit length.
        final float length = (float) Math.sqrt(x * x + y * y + z * z);
        if (length == 0 || degrees == 0) {
            return;
        }
        pose.mulPose(new Quaternionf().rotateAxis((float) Math.toRadians(degrees), x / length, y / length, z / length));
    }

    @Override
    public void scale(float x, float y, float z) {
        pose.scale(x, y, z);
    }

    @Override
    public void quads(GeoModel.Bone bone) {
        submitQuads(pose, collector, type, light, bone.quads);
    }

    @Override
    public void triangles(ObjModel model) {
        final float[] v = model.vertices();
        final int l = light;
        collector.submitCustomGeometry(pose, type, (p, out) -> {
            // Entity render types draw quads: each triangle is a quad with its last corner twice.
            for (int i = 0; i + 23 < v.length; i += 24) {
                vertex(out, p, v, i, l);
                vertex(out, p, v, i + 8, l);
                vertex(out, p, v, i + 16, l);
                vertex(out, p, v, i + 16, l);
            }
        });
    }

    @Override
    public void free(Object baked) {
        // Nothing is baked on this version.
    }

    /**
     * Submits {@code quads} (each 4 x (x, y, z, u, v) then normal x, y, z, as {@link GeoModel.Bone#quads})
     * with the current matrix, untinted.
     */
    public static void submitQuads(PoseStack pose, SubmitNodeCollector collector, RenderType type, int light,
                                   List<float[]> quads) {
        collector.submitCustomGeometry(pose, type, (p, out) -> {
            for (float[] q : quads) {
                for (int i = 0; i < 4; i++) {
                    final int o = i * 5;
                    out.addVertex(p, q[o], q[o + 1], q[o + 2])
                            .setColor(-1)
                            .setUv(q[o + 3], q[o + 4])
                            .setOverlay(OverlayTexture.NO_OVERLAY)
                            .setLight(light)
                            .setNormal(p, q[20], q[21], q[22]);
                }
            }
        });
    }

    private static void vertex(VertexConsumer out, PoseStack.Pose p, float[] v, int i, int light) {
        out.addVertex(p, v[i], v[i + 1], v[i + 2])
                .setColor(-1)
                .setUv(v[i + 3], v[i + 4])
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(light)
                .setNormal(p, v[i + 5], v[i + 6], v[i + 7]);
    }

}
