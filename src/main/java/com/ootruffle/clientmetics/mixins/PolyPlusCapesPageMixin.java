package com.ootruffle.clientmetics.mixins;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.ootruffle.clientmetics.compat.polyplus.ClientCapeCards;
import com.ootruffle.clientmetics.compat.polyplus.PolyPlusCapes;
import java.util.List;
import org.polyfrost.polyplus.client.cosmetics.capes.CapeProvider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * PolyPlus's Capes page:
 * <ul>
 * <li>{@code capeEntries}: our section gets a card per enabled Clientmetics client instead of one
 * card for all of them (see {@link ClientCapeCards}).</li>
 * <li>{@code whoSees}: the "who sees this cape" text. Since PolyPlus 2.8 it only handles PolyPlus's
 * own providers and throws for ours, which crashed the page.</li>
 * </ul>
 */
@Mixin(targets = "org.polyfrost.polyplus.client.gui.wardrobe.WardrobeCapesKt", remap = false)
public abstract class PolyPlusCapesPageMixin {

    @ModifyReturnValue(method = "capeEntries", at = @At("RETURN"), remap = false)
    private static List<?> clientmetics$clientCards(List<?> original) {
        return ClientCapeCards.replace(original);
    }

    @Inject(method = "whoSees", at = @At("HEAD"), cancellable = true, remap = false)
    private static void clientmetics$whoSeesOurs(CapeProvider provider, CallbackInfoReturnable<String> cir) {
        if (provider != null && (provider == PolyPlusCapes.provider() || ClientCapeCards.source(provider) != null)) {
            cir.setReturnValue("Players with " + PolyPlusCapes.NAME + " see this.");
        }
    }
}
