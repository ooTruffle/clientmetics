package com.ootruffle.clientmetics.render;

import com.ootruffle.clientmetics.asset.ServerItems;
import com.ootruffle.clientmetics.asset.Textures;
import com.ootruffle.clientmetics.compat.OverflowAnimationsCompat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.AbstractClientPlayer;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelPlayer;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.util.ResourceLocation;

/**
 * Seated ArkoShark Plush shoulder companion: an item of type {@code plush} uploaded to the
 * Clientmetics server, which gives its texture (128x128). On the left shoulder, or the right if
 * that is its slot. Coordinates are in miniature model pixels.
 */
final class ArkoShark {
    private static final ModelRenderer MODEL = createModel();

    private static ModelRenderer createModel() {
        ModelBase base = new ModelBase() {};
        base.textureWidth = 128;
        base.textureHeight = 128;
        ModelRenderer shape = new ModelRenderer(base);
        shape.setTextureOffset(0, 0).addBox(-3F, -7F, -2F, 6, 6, 4); // Jacket
        shape.setTextureOffset(21, 0).addBox(-4F, -14F, -3F, 8, 7, 6); // Head
        shape.setTextureOffset(50, 0).addBox(-2.5F, -9F, -4.5F, 5, 2, 2); // Muzzle
        shape.setTextureOffset(65, 0).addBox(-4F, -15F, -3F, 8, 2, 6); // Hair crown
        shape.setTextureOffset(94, 0).addBox(-4F, -13F, -3.4F, 4, 3, 1); // Fringe
        shape.setTextureOffset(105, 0).addBox(-4F, -10F, -3.5F, 2, 3, 1); // Long fringe tip
        shape.setTextureOffset(112, 0).addBox(-4F, -17F, 0F, 2, 3, 2); // Ear
        shape.setTextureOffset(121, 0).addBox(-4F, -18F, 0F, 1, 1, 2); // Ear point
        shape.setTextureOffset(0, 14).addBox(-4.5F, -13F, 0F, 2, 6, 3); // Side lock
        shape.setTextureOffset(11, 14).addBox(-5F, -7F, -1F, 2, 4, 3); // Sleeve
        shape.setTextureOffset(22, 14).addBox(-5F, -3F, -1F, 2, 2, 2); // Paw
        shape.setTextureOffset(31, 14).addBox(-3F, -2F, -3F, 2, 2, 4); // Boot
        shape.setTextureOffset(44, 14).addBox(2F, -17F, 0F, 2, 3, 2); // Ear
        shape.setTextureOffset(53, 14).addBox(3F, -18F, 0F, 1, 1, 2); // Ear point
        shape.setTextureOffset(60, 14).addBox(3F, -13F, 0F, 2, 6, 3); // Side lock
        shape.setTextureOffset(71, 14).addBox(3F, -7F, -1F, 2, 4, 3); // Sleeve
        shape.setTextureOffset(82, 14).addBox(3F, -3F, -1F, 2, 2, 2); // Paw
        shape.setTextureOffset(91, 14).addBox(1F, -2F, -3F, 2, 2, 4); // Boot
        shape.setTextureOffset(104, 14).addBox(-1F, -4F, 2F, 3, 3, 4); // Tail base
        shape.setTextureOffset(0, 24).addBox(0F, -5F, 5F, 2, 2, 3); // Tail tip
        shape.setTextureOffset(11, 24).addBox(0F, -7F, 7F, 1, 5, 2); // Tail fin
        return shape;
    }

    static void render(AbstractClientPlayer player, ModelPlayer wearer, com.ootruffle.clientmetics.net.RecolourApi.Item item, float scale) {
        if (item.texture() == null || ServerItemRenderer.hiddenByArmor(player, item)) return;
        ResourceLocation texture = Textures.get(ServerItems.texture(item), Textures.Kind.MODEL);
        if (texture == null) return;
        GlStateManager.pushMatrix();
        try {
            if (OverflowAnimationsCompat.modelDropsWhenSneaking(player)) {
                GlStateManager.translate(0, 0.2F, 0);
            }
            wearer.bipedBody.postRender(scale);
            GlStateManager.translate(("right_shoulder".equals(item.slot()) ? -6.4F : 6.4F) * scale, 0, 0);
            GlStateManager.color(1, 1, 1, 1);
            Minecraft.getMinecraft().getTextureManager().bindTexture(texture);
            MODEL.render(scale * 0.44F);
        } finally {
            GlStateManager.popMatrix();
        }
    }
}
