package com.ootruffle.clientmetics.mixins;

import com.ootruffle.clientmetics.compat.polyplus.PolyPlusHook;
import net.minecraft.crash.CrashReport;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tells {@link PolyPlusHook} about crashes, including ones a mod like CrashPatch recovers from. */
@Mixin(CrashReport.class)
public abstract class PolyPlusCrashReportMixin {

    @Inject(method = "<init>", at = @At("RETURN"))
    private void clientmetics$checkPolyPlusHook(String description, Throwable cause, CallbackInfo ci) {
        PolyPlusHook.onError(cause);
    }
}
