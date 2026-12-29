package com.ootruffle.clientmetics.mixins;

import com.ootruffle.clientmetics.compat.polyplus.ClientCapeCards;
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
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Registers {@link ClientmeticsCapeSource} in PolyPlus 2.6's provider-to-source table, and finds our cards' sources. */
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

    /** The source behind a client's card. */
    @Inject(method = "of", at = @At("HEAD"), cancellable = true, remap = false)
    private void clientmetics$cardSource(CapeProvider provider, CallbackInfoReturnable<CapeSource> cir) {
        final ClientmeticsCapeSource card = ClientCapeCards.source(provider);
        if (card != null) {
            cir.setReturnValue(card);
        }
    }
}
