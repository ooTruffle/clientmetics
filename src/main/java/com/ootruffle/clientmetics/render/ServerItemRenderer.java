package com.ootruffle.clientmetics.render;

import com.ootruffle.clientmetics.asset.AssetFiles;
import com.ootruffle.clientmetics.asset.Assets;
import com.ootruffle.clientmetics.asset.ServerItems;
import com.ootruffle.clientmetics.asset.Textures;
import com.ootruffle.clientmetics.compat.OverflowAnimationsCompat;
import com.ootruffle.clientmetics.model.ObjModel;
import com.ootruffle.clientmetics.net.RecolourApi;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.AbstractClientPlayer;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelPlayer;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.util.ResourceLocation;

/**
 * Draws the OBJ models and elytras uploaded to the Clientmetics server (Blockbench models go
 * through {@code CosmeticRenderer}'s GeckoLib path). Render thread only, inside the player's
 * cosmetic layer, so the matrix is the player model's (Y down, scaled by {@code scale} per pixel).
 */
final class ServerItemRenderer {

    /** 1.9's elytra: two 10x20x2 wings on a 64x32 texture, inflated by a pixel. 1.8.9 has none of its own. */
    private static final ModelRenderer LEFT_WING;
    private static final ModelRenderer RIGHT_WING;

    static {
        final ModelBase base = new ModelBase() {};
        base.textureWidth = 64;
        base.textureHeight = 32;
        LEFT_WING = new ModelRenderer(base, 22, 0);
        LEFT_WING.addBox(-10.0F, 0.0F, 0.0F, 10, 20, 2, 1.0F);
        RIGHT_WING = new ModelRenderer(base, 22, 0);
        RIGHT_WING.mirror = true;
        RIGHT_WING.addBox(0.0F, 0.0F, 0.0F, 10, 20, 2, 1.0F);
    }

    private ServerItemRenderer() {}

    /** Whether armour in this item's slot hides it: hats under helmets, and so on (never in previews). */
    static boolean hiddenByArmor(AbstractClientPlayer player, RecolourApi.Item item) {
        if (PreviewRenderer.isPreviewing()) {
            return false;
        }
        final int slot;
        switch (item.slot()) {
            case "hat": slot = 3; break;
            case "body": slot = 2; break;
            case "legs": slot = 1; break;
            case "feet": slot = 0; break;
            default: return false;
        }
        return player.getCurrentArmor(slot) != null;
    }

    /**
     * An OBJ in Blockbench's units (1 = a block, Y up, the player's feet at the origin), hung from
     * the head or body (turning about the neck) or the feet, then moved, turned and scaled as set
     * on the admin page (pixels, degrees), about that point.
     */
    static void renderObj(AbstractClientPlayer player, ModelPlayer wearer, RecolourApi.Item item, float scale) {
        if (item.model() == null || hiddenByArmor(player, item)) {
            return;
        }
        final ObjModel model = Assets.get("obj", ServerItems.model(item), path -> ObjModel.parse(AssetFiles.read(path)),
                ServerItems.RETRY_MS);
        final ResourceLocation texture = Textures.get(ServerItems.texture(item), Textures.Kind.MODEL);
        if (model == null || texture == null) {
            return;
        }
        GlStateManager.pushMatrix();
        try {
            double[] limb = null;
            final float pivot; // How far the point it hangs from is above the feet, in pixels.
            if ("feet".equals(item.attach())) {
                GlStateManager.translate(0, 24 * scale, 0);
                pivot = 0;
            } else {
                if (OverflowAnimationsCompat.modelDropsWhenSneaking(player)) {
                    GlStateManager.translate(0, 0.2F, 0);
                }
                ("head".equals(item.attach()) ? wearer.bipedHead : wearer.bipedBody).postRender(scale);
                pivot = 24;
                limb = CapePush.limb();
            }
            // Into Blockbench's axes: Y up, X un-mirrored.
            GlStateManager.scale(-1, -1, 1);
            GlStateManager.translate(item.x() * scale, item.y() * scale, item.z() * scale);
            if (item.roll() != 0) {
                GlStateManager.rotate(item.roll(), 0, 0, 1);
            }
            if (item.yaw() != 0) {
                GlStateManager.rotate(item.yaw(), 0, 1, 0);
            }
            if (item.pitch() != 0) {
                GlStateManager.rotate(item.pitch(), 1, 0, 0);
            }
            GlStateManager.scale(item.scale(), item.scale(), item.scale());
            GlStateManager.translate(0, -pivot * scale, 0);
            // OBJ units are blocks; the matrix is in pixels times scale.
            final float block = 16 * scale;
            GlStateManager.scale(block, block, block);
            // Exporters don't agree on which way faces wind: draw both sides.
            GlStateManager.disableCull();
            Minecraft.getMinecraft().getTextureManager().bindTexture(texture);
            GlStateManager.color(1, 1, 1, 1);
            CapePush.obj(model, limb, "head".equals(item.attach()));
            model.render();
            GlStateManager.enableCull();
        } finally {
            GlStateManager.popMatrix();
        }
    }

    /** The elytra on the player's back, posed like 1.9's at rest (wider apart while sneaking). */
    static void renderElytra(AbstractClientPlayer player, RecolourApi.Item item, float scale) {
        final ResourceLocation texture = Textures.get(ServerItems.texture(item), Textures.Kind.MODEL);
        if (texture == null) {
            return;
        }
        final boolean sneaking = player.isSneaking();
        LEFT_WING.rotationPointX = 5.0F;
        LEFT_WING.rotationPointY = sneaking ? 3.0F : 0.0F;
        LEFT_WING.rotateAngleX = sneaking ? 0.6981317F : 0.2617994F;
        LEFT_WING.rotateAngleY = sneaking ? 0.08726646F : 0.0F;
        LEFT_WING.rotateAngleZ = sneaking ? -(float) Math.PI / 4F : -0.2617994F;
        RIGHT_WING.rotationPointX = -LEFT_WING.rotationPointX;
        RIGHT_WING.rotationPointY = LEFT_WING.rotationPointY;
        RIGHT_WING.rotateAngleX = LEFT_WING.rotateAngleX;
        RIGHT_WING.rotateAngleY = -LEFT_WING.rotateAngleY;
        RIGHT_WING.rotateAngleZ = -LEFT_WING.rotateAngleZ;
        GlStateManager.pushMatrix();
        try {
            GlStateManager.translate(0.0F, 0.0F, 0.125F);
            GlStateManager.color(1, 1, 1, 1);
            Minecraft.getMinecraft().getTextureManager().bindTexture(texture);
            GlStateManager.disableCull();
            LEFT_WING.render(scale);
            RIGHT_WING.render(scale);
            GlStateManager.enableCull();
        } finally {
            GlStateManager.popMatrix();
        }
    }

    /** Whether this player wears an uploaded elytra, which takes the place of their cape. */
    static boolean wearsElytra(java.util.UUID uuid) {
        for (RecolourApi.Item item : PreviewRenderer.serverItemsFor(uuid)) {
            if ("elytra".equals(item.type())) {
                return true;
            }
        }
        return false;
    }
}
