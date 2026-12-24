package com.ootruffle.clientmetics.mixins;

import com.ootruffle.clientmetics.render.BadlionCapeRenderer;
import com.ootruffle.clientmetics.render.CapeShape;
import com.ootruffle.clientmetics.render.Cloaks;
import net.minecraft.client.entity.AbstractClientPlayer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.entity.layers.LayerCape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces the vanilla cape box with Badlion's own cape model when the player has a Badlion cape.
 * The layer has already pushed the matrix and applied the cape's swing/sneak transforms at the
 * call; the handler draws the model and exits the layer, doing the matching pop itself. Also records
 * the cape's swing for {@link CapeShape}; BetterCloaks replaces it with its cloth's just after.
 */
@Mixin(LayerCape.class)
public abstract class LayerCapeMixin {

    @Inject(
            method = "doRenderLayer",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/model/ModelPlayer;renderCape(F)V"),
            cancellable = true)
    private void clientmetics$badlionCape(AbstractClientPlayer player, float limbSwing, float limbSwingAmount,
                                          float partialTicks, float ageInTicks, float netHeadYaw, float headPitch,
                                          float scale, CallbackInfo ci) {
        CapeShape.recordVanilla(player, partialTicks);
        if (Cloaks.hasBadlionCape(player.getUniqueID()) && BadlionCapeRenderer.render(player, partialTicks)) {
            GlStateManager.popMatrix();
            ci.cancel();
        }
    }
}
