package com.ootruffle.clientmetics.model;

import net.minecraft.client.renderer.GLAllocation;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.WorldRenderer;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import org.lwjgl.opengl.GL11;

/**
 * {@link ModelCanvas} for 1.8.9: GL's own matrix stack, and each bone or OBJ baked into a display
 * list on first draw. Render thread only.
 */
public final class GlCanvas implements ModelCanvas {

    public static final GlCanvas INSTANCE = new GlCanvas();

    private GlCanvas() {}

    @Override
    public void push() {
        GlStateManager.pushMatrix();
    }

    @Override
    public void pop() {
        GlStateManager.popMatrix();
    }

    @Override
    public void translate(float x, float y, float z) {
        GlStateManager.translate(x, y, z);
    }

    @Override
    public void rotate(float degrees, float x, float y, float z) {
        GlStateManager.rotate(degrees, x, y, z);
    }

    @Override
    public void scale(float x, float y, float z) {
        GlStateManager.scale(x, y, z);
    }

    @Override
    public void quads(GeoModel.Bone bone) {
        if (bone.baked == null) {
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
            bone.baked = list;
        }
        GlStateManager.callList((Integer) bone.baked);
    }

    @Override
    public void triangles(ObjModel model) {
        if (model.baked == null) {
            final float[] vertices = model.vertices();
            final int list = GLAllocation.generateDisplayLists(1);
            GL11.glNewList(list, GL11.GL_COMPILE);
            final Tessellator tess = Tessellator.getInstance();
            final WorldRenderer wr = tess.getWorldRenderer();
            wr.begin(GL11.GL_TRIANGLES, DefaultVertexFormats.POSITION_TEX_NORMAL);
            for (int i = 0; i + 7 < vertices.length; i += 8) {
                wr.pos(vertices[i], vertices[i + 1], vertices[i + 2])
                        .tex(vertices[i + 3], vertices[i + 4])
                        .normal(vertices[i + 5], vertices[i + 6], vertices[i + 7])
                        .endVertex();
            }
            tess.draw();
            GL11.glEndList();
            model.baked = list;
        }
        GlStateManager.callList((Integer) model.baked);
    }

    @Override
    public void free(Object baked) {
        GLAllocation.deleteDisplayLists((Integer) baked);
    }

}
