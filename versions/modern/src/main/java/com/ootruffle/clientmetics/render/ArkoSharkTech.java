package com.ootruffle.clientmetics.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.ootruffle.clientmetics.asset.AssetFiles;
import com.ootruffle.clientmetics.asset.Assets;
import com.ootruffle.clientmetics.asset.GpuTextures;
import com.ootruffle.clientmetics.asset.Textures;
import com.ootruffle.clientmetics.model.ObjModel;
import com.ootruffle.clientmetics.model.PoseCanvas;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;

/** A seated voxel model of ArkoShark Tech. The seat is the model origin. */
final class ArkoSharkTech {
    private static final String BASE = AssetFiles.BUNDLED + "cosmetics/arkoshark_tech";

    static void render(PoseStack pose, SubmitNodeCollector collector, int light, PlayerModel wearer) {
        ObjModel model = Assets.get("obj", BASE + ".obj", path -> ObjModel.parse(AssetFiles.read(path)));
        Identifier texture = GpuTextures.get(BASE + ".png", Textures.Kind.MODEL);
        if (model == null || texture == null) return;
        pose.pushPose();
        try {
            wearer.body.translateAndRotate(pose);
            pose.translate(-6.6F / 16, -0.4F / 16, 0);
            pose.mulPose(Axis.YP.rotationDegrees(10));
            float size = 8 / 16F;
            pose.scale(size, size, size);
            model.render(new PoseCanvas(pose, collector, RenderTypes.entityTranslucent(texture), light));
        } finally {
            pose.popPose();
        }
    }
}
