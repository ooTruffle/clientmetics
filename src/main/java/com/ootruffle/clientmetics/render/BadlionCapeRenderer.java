package com.ootruffle.clientmetics.render;

import com.ootruffle.clientmetics.asset.BadlionCapeModel;
import com.ootruffle.clientmetics.asset.BadlionFiles;
import com.ootruffle.clientmetics.asset.Textures;
import com.ootruffle.clientmetics.cosmetic.BadlionCosmetic;
import com.ootruffle.clientmetics.cosmetic.BadlionCosmeticManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.AbstractClientPlayer;
import net.minecraft.client.model.ModelPlayer;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.WorldRenderer;
import net.minecraft.client.renderer.entity.RenderPlayer;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.opengl.GL11;

/**
 * Draws Badlion's own cape model (the {@code cloak_v2} MD5 mesh and its animation) instead of the
 * vanilla cape box. The model hangs down its -Z axis; a +90° X rotation maps that onto the cape
 * layer's +Y (down), and the layer's existing swing/sneak transforms are inherited.
 */
public final class BadlionCapeRenderer {

    private BadlionCapeRenderer() {}

    private static final java.util.Set<String> REPORTED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static void report(String message) {
        if (REPORTED.add(message)) {
            com.ootruffle.clientmetics.Clientmetics.LOGGER.info("[badlion] {}", message);
        }
    }

    /** Draws the cape after applying the vanilla LayerCape transforms (for renderers that don't). */
    public static boolean renderOnVanillaLayer(AbstractClientPlayer player, float partialTicks) {
        GlStateManager.pushMatrix();
        try {
            GlStateManager.color(1f, 1f, 1f, 1f);
            GlStateManager.translate(0f, 0f, 0.125f);
            CapeShape.recordVanilla(player, partialTicks);
            final float[] swing = vanillaSwing(player, partialTicks);
            GlStateManager.rotate(swing[0], 1f, 0f, 0f);
            GlStateManager.rotate(swing[1] / 2f, 0f, 0f, 1f);
            GlStateManager.rotate(-swing[1] / 2f, 0f, 1f, 0f);
            GlStateManager.rotate(180f, 0f, 1f, 0f);
            return render(player, partialTicks);
        } finally {
            GlStateManager.popMatrix();
        }
    }

    /** The vanilla cape's swing in degrees: how far it lifts off the back, and its sideways strafe (applied halved). */
    static float[] vanillaSwing(AbstractClientPlayer player, float partialTicks) {
        final double dx = player.prevChasingPosX + (player.chasingPosX - player.prevChasingPosX) * partialTicks
                - (player.prevPosX + (player.posX - player.prevPosX) * partialTicks);
        final double dy = player.prevChasingPosY + (player.chasingPosY - player.prevChasingPosY) * partialTicks
                - (player.prevPosY + (player.posY - player.prevPosY) * partialTicks);
        final double dz = player.prevChasingPosZ + (player.chasingPosZ - player.prevChasingPosZ) * partialTicks
                - (player.prevPosZ + (player.posZ - player.prevPosZ) * partialTicks);
        final float yaw = player.prevRenderYawOffset + (player.renderYawOffset - player.prevRenderYawOffset) * partialTicks;
        final double sin = Math.sin(yaw * Math.PI / 180.0);
        final double cos = -Math.cos(yaw * Math.PI / 180.0);
        float swing = (float) dy * 10f;
        swing = Math.max(-6f, Math.min(32f, swing));
        float side = (float) (dx * sin + dz * cos) * 100f;
        float strafe = (float) (dx * cos - dz * sin) * 100f;
        if (side < 0f) {
            side = 0f;
        }
        final float cameraYaw = player.prevCameraYaw + (player.cameraYaw - player.prevCameraYaw) * partialTicks;
        final float walked = player.prevDistanceWalkedModified
                + (player.distanceWalkedModified - player.prevDistanceWalkedModified) * partialTicks;
        swing += net.minecraft.util.MathHelper.sin(walked * 6f) * 32f * cameraYaw;
        if (player.isSneaking()) {
            swing += 25f;
        }
        return new float[]{6f + side / 2f + swing, strafe};
    }

    /** Starts loading the cape model and atlas as soon as an outfit is known, before it renders. */
    public static void preload(BadlionCosmetic cosmetic) {
        if (cosmetic == null || !cosmetic.isCape()) {
            return;
        }
        BadlionCapeModel.get("cloak_v2", animation(cosmetic));
        final String atlas = BadlionFiles.atlasPath(cosmetic.id);
        if (atlas != null) {
            Textures.preload(atlas, Textures.Kind.MODEL);
        }
    }

    /** Returns true if the Badlion model was drawn; false means fall back to the vanilla layer. */
    public static boolean render(AbstractClientPlayer player, float partialTicks) {
        final BadlionCosmetic cosmetic = BadlionCosmeticManager.capeCosmetic(player.getUniqueID());
        if (cosmetic == null) {
            return false;
        }
        final String animation = animation(cosmetic);
        final BadlionCapeModel model = BadlionCapeModel.get("cloak_v2", animation);
        if (model == null) {
            report("model not ready for " + player.getUniqueID());
            return false;
        }
        final ResourceLocation texture = Textures.get(BadlionFiles.atlasPath(cosmetic.id), Textures.Kind.MODEL);
        if (texture == null) {
            report("atlas not ready for " + player.getUniqueID());
            return false;
        }
        // Rest pose: the curved animation moves the vertices but keeps the UVs fixed, which
        // stretches the design; use the clean rest pose until the texture coordinates animate too.
        final int frame = 0;
        final float[][] vertices = model.frame(frame);
        final float[] uvs = model.uvs();
        final int[] triangles = model.triangles();

        Minecraft.getMinecraft().getTextureManager().bindTexture(texture);
        final Render<?> render = Minecraft.getMinecraft().getRenderManager().getEntityRenderObject(player);
        final ModelPlayer modelPlayer = render instanceof RenderPlayer ? ((RenderPlayer) render).getMainModel() : null;
        final ModelRenderer cloak = modelPlayer == null ? null
                : ((com.ootruffle.clientmetics.mixins.ModelPlayerAccessor) modelPlayer).clientmetics$cape();
        GlStateManager.pushMatrix();
        final boolean cull = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        final boolean lighting = GL11.glIsEnabled(GL11.GL_LIGHTING);
        final boolean blend = GL11.glIsEnabled(GL11.GL_BLEND);
        try {
            // The vanilla cape layer's transforms end at the body, not the cloak part: apply the
            // cloak's own pivot/lean the way ModelPlayer.renderCape does, then draw in model units.
            if (cloak != null) {
                cloak.postRender(0.0625f);
            }
            GlStateManager.disableCull();
            GlStateManager.disableLighting();
            GlStateManager.enableBlend();
            GlStateManager.tryBlendFuncSeparate(770, 771, 1, 0);
            GlStateManager.color(1f, 1f, 1f, 1f);
            // The layer's matrix is in block space; the MD5 vertices are model pixels, so the 0.0625
            // scale is needed. Map the rest pose into the vanilla cape part's local box exactly:
            // -Z length becomes +Y (0 at the shoulders), and the 5-px depth becomes the 1-px cape
            // thickness, so the cape sits against the back instead of standing off it.
            GlStateManager.scale(0.0625f, 0.0625f, 0.0625f);
            final Tessellator tessellator = Tessellator.getInstance();
            final WorldRenderer renderer = tessellator.getWorldRenderer();
            renderer.begin(GL11.GL_TRIANGLES, DefaultVertexFormats.POSITION_TEX);
            for (int i = 0; i < triangles.length; i += 3) {
                for (int j = 0; j < 3; j++) {
                    final int vertex = triangles[i + j];
                    final float x = vertices[vertex][0];
                    final float y = 1f - vertices[vertex][2];
                    final float z = -1f - vertices[vertex][1] * 0.15f;
                    renderer.pos(x, y, z)
                            .tex(atlasU(x, uvs[vertex * 2]), atlasV(uvs[vertex * 2 + 1]))
                            .endVertex();
                }
            }
            tessellator.draw();
        } finally {
            GlStateManager.color(1f, 1f, 1f, 1f);
            if (lighting) {
                GlStateManager.enableLighting();
            } else {
                GlStateManager.disableLighting();
            }
            if (cull) {
                GlStateManager.enableCull();
            } else {
                GlStateManager.disableCull();
            }
            if (blend) {
                GlStateManager.enableBlend();
            } else {
                GlStateManager.disableBlend();
            }
            GlStateManager.popMatrix();
        }
        report("rendering model for " + player.getUniqueID());
        return true;
    }

    // The mesh's own UVs are shifted inside Badlion's 88×92 atlas; remap the front and back panels
    // onto the actual design rectangles so the lion isn't cropped at the cape's edge.
    private static final float UV_FRONT_LEFT = 0.036F;
    private static final float UV_FRONT_RIGHT = 0.393F;
    private static final float UV_BACK_LEFT = 0.429F;
    private static final float UV_BACK_RIGHT = 0.786F;
    private static final float UV_TOP = 0.042F;
    private static final float UV_BOTTOM = 0.708F;

    private static float atlasU(float x, float u) {
        if (u <= UV_FRONT_RIGHT) {
            return panelU(BadlionFiles.ATLAS_FRONT_X, x);
        }
        if (u >= UV_BACK_LEFT) {
            return panelU(BadlionFiles.ATLAS_BACK_X, x);
        }
        // The thin side gap between the two panels.
        final float panelRight = BadlionFiles.ATLAS_FRONT_X + BadlionFiles.ATLAS_FRONT_W;
        final float t = (u - UV_FRONT_RIGHT) / (UV_BACK_LEFT - UV_FRONT_RIGHT);
        return panelRight + t * (BadlionFiles.ATLAS_BACK_X - panelRight);
    }

    /** Maps the mesh's width onto the design panel, so the mesh's own UV offset never crops it. */
    private static float panelU(float panelLeft, float x) {
        float t = (x + 5f) / 10f;
        t = Math.max(0f, Math.min(1f, t));
        return panelLeft + t * BadlionFiles.ATLAS_FRONT_W;
    }

    private static float atlasV(float v) {
        return BadlionFiles.ATLAS_FRONT_Y
                + (v - UV_TOP) * BadlionFiles.ATLAS_FRONT_H / (UV_BOTTOM - UV_TOP);
    }

    private static String animation(BadlionCosmetic cosmetic) {
        final String type = cosmetic.global != null && cosmetic.global.has("cloakRenderType")
                ? cosmetic.global.get("cloakRenderType").getAsString() : "";
        switch (type) {
            case "DYNAMIC_CURVE":
            case "CURVED":
                return "curved";
            default:
                return "rect";
        }    }
}
