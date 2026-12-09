package com.ootruffle.clientmetics.mixins;

import com.ootruffle.clientmetics.compat.polyplus.ClientCapeCards;
import kotlin.jvm.functions.Function1;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * PolyPlus 2.6's Equip button on a source cape card. PolyPlus only equips capes from sources it
 * manages, so on our per-client cards (see {@link ClientCapeCards}) it did nothing; there it picks
 * which client's cape shows on you instead.
 */
@Mixin(targets = "org.polyfrost.polyplus.client.gui.wardrobe.WardrobeActionsKt", remap = false)
public abstract class PolyPlusWardrobeActionsMixin {

    @Inject(method = "toggleSourceCape", at = @At("HEAD"), cancellable = true, remap = false)
    private static void clientmetics$equipClientCape(@Coerce Object cape, Function1<? super String, ?> onStatus,
            CallbackInfo ci) {
        if (ClientCapeCards.equip(cape, onStatus)) {
            ci.cancel();
        }
    }
}
