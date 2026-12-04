package com.ootruffle.clientmetics.mixins;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.ootruffle.clientmetics.render.MaskedSkins;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.core.ClientAsset;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Gives a player wearing Essential clothing their skin with the covered outer-layer pixels cleared
 * (see {@link MaskedSkins}), as Essential's skin masks intend. Vanilla's player renderer and
 * first-person arms draw this texture, and so do mods that draw the skin differently (3D skin
 * layers and the like). Without it those layers poke through clothing and z-fight with it.
 */
@Mixin(AbstractClientPlayer.class)
public abstract class AbstractClientPlayerSkinMixin {

    @ModifyReturnValue(method = "getSkin", at = @At("RETURN"))
    private PlayerSkin clientmetics$maskedSkin(PlayerSkin original) {
        final Identifier body = original.body().texturePath();
        final Identifier masked = MaskedSkins.skinFor((AbstractClientPlayer) (Object) this, body,
                original.model() == PlayerModelType.SLIM);
        return masked == body ? original
                : new PlayerSkin(new ClientAsset.ResourceTexture(masked, masked), original.cape(), original.elytra(),
                        original.model(), original.secure());
    }

}
