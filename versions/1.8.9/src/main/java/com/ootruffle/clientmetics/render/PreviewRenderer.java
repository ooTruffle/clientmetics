package com.ootruffle.clientmetics.render;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.entity.EntityLivingBase;
import org.lwjgl.opengl.GL11;

/**
 * Draws a player into a GUI at any angle and zoom, wearing a {@link Preview.Outfit} instead of
 * their real outfit (the wardrobe's card thumbnails show one cosmetic each). Render thread only.
 * <p>
 * While a preview is drawn, the outfit override replaces the player's outfit in
 * {@link CosmeticRenderer} and {@link Cloaks}, and armor no longer hides cosmetics (see {@link Preview}).
 */
public final class PreviewRenderer {

    /** The rendered player (scaled 0.9375 by the player renderer) plus room for hats. */
    private static final float PLAYER_HEIGHT = 1.95f;

    /** How wide the player is (with a cloak or wings), so a narrow box still fits the whole player. */
    private static final float PLAYER_WIDTH = 1.15f;

    private PreviewRenderer() {}

    /**
     * Draws {@code entity} centred in the box, wearing {@code outfit} (null draws nothing).
     * {@code extraYaw} turns it (for dragging), added to the framing's own angle.
     */
    public static void draw(EntityLivingBase entity, Preview.Outfit outfit,
                            int boxX, int boxY, int boxW, int boxH, float extraYaw) {
        if (outfit == null) {
            return;
        }
        final Preview.Framing framing = outfit.framing;
        // Fit the height, unless the box is too narrow for the player (a tall panel on a wide screen).
        final float scale = Math.min(boxH / PLAYER_HEIGHT, boxW / PLAYER_WIDTH) * 0.9f * framing.zoom;
        final float feetY = boxY + boxH / 2f + framing.focus * PLAYER_HEIGHT * scale;
        final float yaw = framing.yaw + extraYaw;

        Preview.begin(outfit, entity.getUniqueID());
        final float renderYawOffset = entity.renderYawOffset;
        final float prevRenderYawOffset = entity.prevRenderYawOffset;
        final float rotationYaw = entity.rotationYaw;
        final float prevRotationYaw = entity.prevRotationYaw;
        final float rotationPitch = entity.rotationPitch;
        final float prevRotationPitch = entity.prevRotationPitch;
        final float rotationYawHead = entity.rotationYawHead;
        final float prevRotationYawHead = entity.prevRotationYawHead;
        // No red damage flash in previews.
        final int hurtTime = entity.hurtTime;
        final int deathTime = entity.deathTime;
        entity.hurtTime = 0;
        entity.deathTime = 0;
        try {
            GlStateManager.enableColorMaterial();
            GlStateManager.pushMatrix();
            GlStateManager.translate(boxX + boxW / 2f, feetY, 50);
            GlStateManager.scale(-scale, scale, scale);
            GlStateManager.rotate(180, 0, 0, 1);
            GlStateManager.rotate(135, 0, 1, 0);
            RenderHelper.enableStandardItemLighting();
            GlStateManager.rotate(-135, 0, 1, 0);
            GlStateManager.rotate(-8, 1, 0, 0);
            GlStateManager.rotate(yaw, 0, 1, 0);
            entity.renderYawOffset = entity.prevRenderYawOffset = 0;
            entity.rotationYaw = entity.prevRotationYaw = 0;
            entity.rotationYawHead = entity.prevRotationYawHead = 0;
            entity.rotationPitch = entity.prevRotationPitch = 0;
            // Full brightness, so previews don't go dark at night or underground.
            OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, 240f, 240f);
            // GUI drawRect leaves the GL colour at the last rectangle's colour, which the player
            // renderer would multiply the model by: reset it to white.
            GlStateManager.color(1, 1, 1, 1);
            final RenderManager rm = Minecraft.getMinecraft().getRenderManager();
            rm.setPlayerViewY(180);
            rm.setRenderShadow(false);
            rm.renderEntityWithPosYaw(entity, 0, 0, 0, 0, 1);
            rm.setRenderShadow(true);
            GlStateManager.popMatrix();
        } finally {
            entity.renderYawOffset = renderYawOffset;
            entity.prevRenderYawOffset = prevRenderYawOffset;
            entity.rotationYaw = rotationYaw;
            entity.prevRotationYaw = prevRotationYaw;
            entity.rotationPitch = rotationPitch;
            entity.prevRotationPitch = prevRotationPitch;
            entity.rotationYawHead = rotationYawHead;
            entity.prevRotationYawHead = prevRotationYawHead;
            entity.hurtTime = hurtTime;
            entity.deathTime = deathTime;
            Preview.end();
            RenderHelper.disableStandardItemLighting();
            GlStateManager.disableRescaleNormal();
            GlStateManager.setActiveTexture(OpenGlHelper.lightmapTexUnit);
            GlStateManager.disableTexture2D();
            GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
            GlStateManager.enableTexture2D();
            // So the next card's model or the text after it isn't hidden behind this one.
            GlStateManager.clear(GL11.GL_DEPTH_BUFFER_BIT);
        }
    }

}
