package com.ootruffle.clientmetics.mixins;

import com.ootruffle.clientmetics.compat.polyplus.ClientmeticsCapeSource;
import com.ootruffle.clientmetics.compat.polyplus.PolyPlusCapes;
import org.polyfrost.polyplus.client.cosmetics.capes.CapeProvider;
import org.polyfrost.polyplus.client.cosmetics.capes.CapeSource;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Registers {@link ClientmeticsCapeSource} in PolyPlus 2.6's provider-to-source table. */
@Mixin(targets = "org.polyfrost.polyplus.client.cosmetics.capes.CapeSources", remap = false)
public abstract class PolyPlusCapeSourcesMixin {

    /** Indexed by provider ordinal, sized from {@code CapeProvider.entries} (ours included). */
    @Shadow @Final private static CapeSource[] sources;

    @Inject(method = "<clinit>", at = @At("TAIL"), remap = false)
    private static void clientmetics$addSource(CallbackInfo ci) {
        final CapeProvider ours = PolyPlusCapes.provider();
        if (ours != null && ours.ordinal() < sources.length) {
            sources[ours.ordinal()] = new ClientmeticsCapeSource();
        }
    }
}
