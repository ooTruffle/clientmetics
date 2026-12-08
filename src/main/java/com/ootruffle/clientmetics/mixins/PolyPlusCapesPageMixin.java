package com.ootruffle.clientmetics.mixins;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.ootruffle.clientmetics.compat.polyplus.ClientCapeCards;
import java.util.List;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * PolyPlus 2.6's Capes page: our section gets a card per enabled Clientmetics client instead of
 * one card for all of them (see {@link ClientCapeCards}).
 */
@Mixin(targets = "org.polyfrost.polyplus.client.gui.wardrobe.WardrobeCapesKt", remap = false)
public abstract class PolyPlusCapesPageMixin {

    @ModifyReturnValue(method = "capeEntries", at = @At("RETURN"), remap = false)
    private static List<?> clientmetics$clientCards(List<?> original) {
        return ClientCapeCards.replace(original);
    }
}
