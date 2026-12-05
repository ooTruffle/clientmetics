package com.ootruffle.clientmetics.mixins;

import com.ootruffle.clientmetics.render.BadlionCapeRenderer;
import com.ootruffle.clientmetics.render.Cloaks;
import net.minecraft.client.entity.AbstractClientPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Optional WaveyCapes (LegacyWaveyCapes / PolyPlus) compat: its CapeLayer replaces the vanilla cape
 * layer, so a Badlion cape there would otherwise draw the baked texture. When the player has a
 * Badlion cape we draw the MD5 model with the vanilla layer transforms and skip WaveyCapes' mesh.
 */
@Mixin(targets = "org.polyfrost.waveycapes.CapeLayer")
public abstract class WaveyCapesLayerMixin {

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private static void clientmetics$badlionCape(AbstractClientPlayer player, float partialTicks, CallbackInfo ci) {
        if (player != null && Cloaks.hasBadlionCape(player.getUniqueID())
                && BadlionCapeRenderer.renderOnVanillaLayer(player, partialTicks)) {
            ci.cancel();
        }
    }
}
