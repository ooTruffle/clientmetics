package com.ootruffle.clientmetics.mixins;

import com.ootruffle.clientmetics.compat.polyplus.PolyPlusHook;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** PolyCompose logs an error while drawing a screen and closes it, with no crash report (see {@link PolyPlusHook}). */
@Mixin(targets = "org.polyfrost.compose.minecraft.screen.ComposeScreen", remap = false)
public abstract class PolyPlusScreenErrorMixin {

    @Inject(method = "poisonScene", at = @At("HEAD"), remap = false)
    private void clientmetics$checkPolyPlusHook(Throwable error, CallbackInfo ci) {
        PolyPlusHook.onError(error);
    }
}
