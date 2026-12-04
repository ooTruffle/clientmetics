package com.ootruffle.clientmetics.mixins;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.ootruffle.clientmetics.render.Cloaks;
import com.ootruffle.clientmetics.render.Preview;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.core.ClientAsset;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerSkin;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Wardrobe previews always show the cloak being previewed. This runs after other mods' cape hooks
 * (a higher priority), but only while a preview is drawn, so in the world those mods still decide
 * (see {@link AbstractClientPlayerMixin}).
 */
@Mixin(value = AbstractClientPlayer.class, priority = 2000)
public abstract class AbstractClientPlayerPreviewMixin {

    @ModifyReturnValue(method = "getSkin", at = @At("RETURN"))
    private PlayerSkin clientmetics$previewCloak(PlayerSkin original) {
        if (!Preview.isPreviewing()) {
            return original;
        }
        final Identifier cloak = Cloaks.capeFor(((AbstractClientPlayer) (Object) this).getUUID());
        return cloak == null ? original : new PlayerSkin(original.body(), new ClientAsset.ResourceTexture(cloak, cloak),
                original.elytra(), original.model(), original.secure());
    }

}
