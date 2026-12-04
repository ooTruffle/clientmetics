package com.ootruffle.clientmetics.render;

import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

/**
 * Draws a player into an offscreen target at any angle and zoom, wearing a {@link Preview.Outfit}
 * instead of their real outfit (the wardrobe's card thumbnails show one cosmetic each). Render
 * thread only, with the target bound (PolyCompose's {@code McContent} does that).
 * <p>
 * The player's render state is extracted, submitted and drawn all at once, between
 * {@link Preview#begin} and {@link Preview#end}, so the cosmetic layer and the skin and cape hooks
 * see the override the whole way through.
 */
public final class PreviewRenderer {

    /** The rendered player (scaled 0.9375 by the player renderer) plus room for hats. */
    private static final float PLAYER_HEIGHT = 1.95f;

    /** How wide the player is (with a cloak or wings), so a narrow box still fits the whole player. */
    private static final float PLAYER_WIDTH = 1.15f;

    /** Degrees the view looks down on the player. */
    private static final float TILT = 8;

    /** Full sky and block light, so previews don't go dark at night or underground. */
    private static final int FULL_BRIGHT = 0xF000F0;

    private PreviewRenderer() {}

    /**
     * Draws {@code entity} centred in the box, wearing {@code outfit} (null draws nothing).
     * {@code extraYaw} turns it (for dragging), added to the framing's own angle.
     */
    public static void draw(LivingEntity entity, Preview.Outfit outfit,
                            int boxX, int boxY, int boxW, int boxH, float extraYaw) {
        if (outfit == null) {
            return;
        }
        final Minecraft mc = Minecraft.getInstance();
        final Preview.Framing framing = outfit.framing;
        // Fit the height, unless the box is too narrow for the player (a tall panel on a wide screen).
        final float scale = Math.min(boxH / PLAYER_HEIGHT, boxW / PLAYER_WIDTH) * 0.9f * framing.zoom;
        final float feetY = boxY + boxH / 2f + framing.focus * PLAYER_HEIGHT * scale;
        final float yaw = framing.yaw + extraYaw;

        Preview.begin(outfit, entity.getUUID());
        try {
            final float partialTick = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
            final EntityRenderState extracted = mc.getEntityRenderDispatcher().extractEntity(entity, partialTick);
            if (!(extracted instanceof LivingEntityRenderState state)) {
                return;
            }
            state.lightCoords = FULL_BRIGHT;
            // No nametag, shadow or red damage flash in previews.
            state.nameTag = null;
            state.scoreText = null;
            state.shadowRadius = 0;
            state.hasRedOverlay = false;
            state.deathTime = 0;
            // The renderer turns the body by 180 - bodyRot; the head looks straight ahead.
            state.bodyRot = 180 - yaw;
            state.yRot = 0;
            state.xRot = 0;

            final PoseStack pose = new PoseStack();
            pose.translate(boxX + boxW / 2f, feetY, 0);
            pose.scale(scale, scale, -scale);
            pose.mulPose(new Quaternionf().rotateZ((float) Math.PI).rotateX((float) Math.toRadians(TILT)));
            mc.gameRenderer.lighting().setupFor(Lighting.Entry.ENTITY_IN_UI);
            final CameraRenderState camera = new CameraRenderState();
            camera.orientation = new Quaternionf().rotateY((float) Math.PI).rotateX((float) Math.toRadians(TILT));
            camera.pos = Vec3.ZERO;
            final SubmitNodeStorage storage = new SubmitNodeStorage();
            mc.getEntityRenderDispatcher().submit(state, camera, 0, 0, 0, pose, storage);
            mc.gameRenderer.featureRenderDispatcher().renderAllFeatures(storage);
        } finally {
            Preview.end();
        }
    }

}
