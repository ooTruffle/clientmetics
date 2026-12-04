package com.ootruffle.clientmetics.render;

import com.ootruffle.clientmetics.asset.AssetFiles;
import com.ootruffle.clientmetics.asset.Assets;
import com.ootruffle.clientmetics.asset.GpuTextures;
import com.ootruffle.clientmetics.asset.Textures;
import com.ootruffle.clientmetics.compat.OverflowAnimationsCompat;
import com.ootruffle.clientmetics.model.GlCanvas;
import com.ootruffle.clientmetics.model.ObjModel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.AbstractClientPlayer;
import net.minecraft.client.model.ModelPlayer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.util.ResourceLocation;

/** A seated voxel model of ArkoShark Tech. The seat is the model origin. */
final class ArkoSharkTech {
    private static final String BASE = AssetFiles.BUNDLED + "cosmetics/arkoshark_tech";

    static void render(AbstractClientPlayer player, ModelPlayer wearer, float scale) {
        ObjModel model = Assets.get("obj", BASE + ".obj", path -> ObjModel.parse(AssetFiles.read(path)));
        ResourceLocation texture = GpuTextures.get(BASE + ".png", Textures.Kind.MODEL);
        if (model == null || texture == null) return;
        GlStateManager.pushMatrix();
        try {
            if (OverflowAnimationsCompat.modelDropsWhenSneaking(player)) GlStateManager.translate(0, 0.2F, 0);
            wearer.bipedBody.postRender(scale);
            GlStateManager.translate(-6.6F * scale, -0.4F * scale, 0);
            GlStateManager.rotate(10, 0, 1, 0);
            float size = 8 * scale;
            GlStateManager.scale(size, size, size);
            Minecraft.getMinecraft().getTextureManager().bindTexture(texture);
            GlStateManager.color(1, 1, 1, 1);
            model.render(GlCanvas.INSTANCE);
        } finally {
            GlStateManager.popMatrix();
        }
    }
}
