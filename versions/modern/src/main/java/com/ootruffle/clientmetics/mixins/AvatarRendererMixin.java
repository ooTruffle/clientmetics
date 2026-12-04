package com.ootruffle.clientmetics.mixins;

import com.mojang.blaze3d.vertex.PoseStack;
import com.ootruffle.clientmetics.render.CosmeticRenderer;
import com.ootruffle.clientmetics.render.Wearer;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Avatar;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The player renderer's side of the cosmetics layer: copies what the layer needs about a player
 * into their render state (see {@link Wearer}), and draws Essential sleeves, gloves and the like on
 * the first-person arm once vanilla has submitted it (see {@link CosmeticRenderer#renderFirstPersonArm}).
 */
@Mixin(AvatarRenderer.class)
public abstract class AvatarRendererMixin {

    @Inject(method = "extractRenderState(Lnet/minecraft/world/entity/Avatar;Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;F)V",
            at = @At("TAIL"))
    private void clientmetics$wearer(Avatar entity, AvatarRenderState state, float partialTicks, CallbackInfo ci) {
        // Mannequins use this renderer too, but never wear anything.
        state.setData(Wearer.KEY, entity instanceof AbstractClientPlayer player ? Wearer.of(player) : null);
    }

    @Inject(method = "renderRightHand", at = @At("TAIL"))
    private void clientmetics$rightArmCosmetics(PoseStack pose, SubmitNodeCollector collector, int light,
                                                Identifier skin, boolean sleeve, CallbackInfo ci) {
        CosmeticRenderer.renderFirstPersonArm(((AvatarRenderer<?>) (Object) this).getModel(), pose, collector, light, true);
    }

    @Inject(method = "renderLeftHand", at = @At("TAIL"))
    private void clientmetics$leftArmCosmetics(PoseStack pose, SubmitNodeCollector collector, int light,
                                               Identifier skin, boolean sleeve, CallbackInfo ci) {
        CosmeticRenderer.renderFirstPersonArm(((AvatarRenderer<?>) (Object) this).getModel(), pose, collector, light, false);
    }

}
