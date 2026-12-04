package com.ootruffle.clientmetics.mixins;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.ootruffle.clientmetics.render.Cloaks;
import com.ootruffle.clientmetics.render.Preview;
import java.util.UUID;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.core.ClientAsset;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerSkin;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Swaps in the player's equipped cloak as their cape texture, in the skin the game hands every
 * renderer (the cape layer, elytra, and cape mods all ask for it).
 * <p>
 * It changes the return value (rather than cancelling the method), so other mods' hooks on the
 * same method still see the result; cloak textures are in the {@code clientmetics} namespace, so a
 * cape mod can tell them apart from its own.
 * <p>
 * In a wardrobe preview the player's own cape is noise, so no cape is reported at all when no
 * cloak cosmetic applies.
 */
@Mixin(value = AbstractClientPlayer.class, priority = 1200)
public abstract class AbstractClientPlayerMixin {

    @ModifyReturnValue(method = "getSkin", at = @At("RETURN"))
    private PlayerSkin clientmetics$cloak(PlayerSkin original) {
        final UUID uuid = ((AbstractClientPlayer) (Object) this).getUUID();
        final Identifier cloak = Cloaks.capeFor(uuid);
        if (cloak != null) {
            return withCape(original, new ClientAsset.ResourceTexture(cloak, cloak));
        }
        // Essential's "Cape Disabled", or an Essential cape that's still loading.
        if (Cloaks.hidesVanillaCape(uuid) || Preview.isPreviewing()) {
            return original.cape() == null ? original : withCape(original, null);
        }
        return original;
    }

    private static PlayerSkin withCape(PlayerSkin skin, ClientAsset.Texture cape) {
        return new PlayerSkin(skin.body(), cape, skin.elytra(), skin.model(), skin.secure());
    }

}
