package com.ootruffle.clientmetics.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.ootruffle.clientmetics.asset.AssetFiles;
import com.ootruffle.clientmetics.asset.GpuTextures;
import com.ootruffle.clientmetics.asset.Textures;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;

/** Seated ArkoShark Plush shoulder companion. Coordinates are in miniature model pixels. */
final class ArkoShark {
    private static final String TEXTURE = AssetFiles.BUNDLED + "cosmetics/arkoshark.png";
    private static final ModelPart MODEL = createModel();

    private static ModelPart createModel() {
        final MeshDefinition mesh = new MeshDefinition();
        mesh.getRoot().addOrReplaceChild("shape", CubeListBuilder.create()
                .texOffs(0, 0).addBox(-3F, -7F, -2F, 6, 6, 4) // Jacket
                .texOffs(21, 0).addBox(-4F, -14F, -3F, 8, 7, 6) // Head
                .texOffs(50, 0).addBox(-2.5F, -9F, -4.5F, 5, 2, 2) // Muzzle
                .texOffs(65, 0).addBox(-4F, -15F, -3F, 8, 2, 6) // Hair crown
                .texOffs(94, 0).addBox(-4F, -13F, -3.4F, 4, 3, 1) // Fringe
                .texOffs(105, 0).addBox(-4F, -10F, -3.5F, 2, 3, 1) // Long fringe tip
                .texOffs(112, 0).addBox(-4F, -17F, 0F, 2, 3, 2) // Ear
                .texOffs(121, 0).addBox(-4F, -18F, 0F, 1, 1, 2) // Ear point
                .texOffs(0, 14).addBox(-4.5F, -13F, 0F, 2, 6, 3) // Side lock
                .texOffs(11, 14).addBox(-5F, -7F, -1F, 2, 4, 3) // Sleeve
                .texOffs(22, 14).addBox(-5F, -3F, -1F, 2, 2, 2) // Paw
                .texOffs(31, 14).addBox(-3F, -2F, -3F, 2, 2, 4) // Boot
                .texOffs(44, 14).addBox(2F, -17F, 0F, 2, 3, 2) // Ear
                .texOffs(53, 14).addBox(3F, -18F, 0F, 1, 1, 2) // Ear point
                .texOffs(60, 14).addBox(3F, -13F, 0F, 2, 6, 3) // Side lock
                .texOffs(71, 14).addBox(3F, -7F, -1F, 2, 4, 3) // Sleeve
                .texOffs(82, 14).addBox(3F, -3F, -1F, 2, 2, 2) // Paw
                .texOffs(91, 14).addBox(1F, -2F, -3F, 2, 2, 4) // Boot
                .texOffs(104, 14).addBox(-1F, -4F, 2F, 3, 3, 4) // Tail base
                .texOffs(0, 24).addBox(0F, -5F, 5F, 2, 2, 3) // Tail tip
                .texOffs(11, 24).addBox(0F, -7F, 7F, 1, 5, 2), // Tail fin
                PartPose.ZERO);
        return LayerDefinition.create(mesh, 128, 128).bakeRoot();
    }

    static void render(PoseStack pose, SubmitNodeCollector collector, int light, PlayerModel wearer) {
        Identifier texture = GpuTextures.get(TEXTURE, Textures.Kind.MODEL);
        if (texture == null) return;
        pose.pushPose();
        try {
            wearer.body.translateAndRotate(pose);
            pose.translate(6.4F / 16, 0, 0);
            pose.scale(0.44F, 0.44F, 0.44F);
            collector.submitModelPart(MODEL, pose, RenderTypes.entityTranslucent(texture), light, OverlayTexture.NO_OVERLAY, null);
        } finally {
            pose.popPose();
        }
    }
}
