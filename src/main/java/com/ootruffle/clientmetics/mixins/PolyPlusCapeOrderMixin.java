package com.ootruffle.clientmetics.mixins;

import com.ootruffle.clientmetics.compat.polyplus.ClientCapeCards;
import com.ootruffle.clientmetics.compat.polyplus.ClientmeticsCapeSource;
import com.ootruffle.clientmetics.compat.polyplus.PolyPlusCapes;
import org.polyfrost.polyplus.client.PolyPlusCosmeticsConfig;
import org.polyfrost.polyplus.client.cosmetics.capes.CapeProvider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Puts Clientmetics just under PolyPlus in PolyPlus 2.6's cape order until the player has saved an
 * order that includes it. Unlisted providers would otherwise go last, under Minecraft capes.
 * PolyPlus saves every provider whenever the order or a toggle changes, so after that their choice
 * is kept as is. Also answers for our per-client cards (see {@link ClientCapeCards}).
 */
@Mixin(targets = "org.polyfrost.polyplus.client.cosmetics.capes.CapeOrder", remap = false)
public abstract class PolyPlusCapeOrderMixin {

    /** {@code load()} builds the order once and returns the same array it stores. */
    @Inject(method = "load", at = @At("RETURN"), remap = false)
    private void clientmetics$defaultUnderPolyPlus(CallbackInfoReturnable<CapeProvider[]> cir) {
        final CapeProvider ours = PolyPlusCapes.provider();
        final CapeProvider[] order = cir.getReturnValue();
        if (ours == null || order == null || saved(PolyPlusCosmeticsConfig.getCapeOrder())) {
            return;
        }
        int at = -1;
        for (int i = 0; i < order.length; i++) {
            if (order[i] == ours) {
                at = i;
                break;
            }
        }
        // Index 0 is always PolyPlus.
        if (at > 1) {
            System.arraycopy(order, 1, order, 2, at - 1);
            order[1] = ours;
        }
    }

    /** A client's card is on when that client's cape is the one shown. */
    @Inject(method = "isEnabled", at = @At("HEAD"), cancellable = true, remap = false)
    private void clientmetics$cardShown(CapeProvider provider, CallbackInfoReturnable<Boolean> cir) {
        final ClientmeticsCapeSource card = ClientCapeCards.source(provider);
        if (card != null) {
            cir.setReturnValue(ClientCapeCards.isShown(card));
        }
    }

    /** Show and Hide on a client's card. */
    @Inject(method = "setEnabled", at = @At("HEAD"), cancellable = true, remap = false)
    private void clientmetics$toggleCard(CapeProvider provider, boolean show, CallbackInfo ci) {
        final ClientmeticsCapeSource card = ClientCapeCards.source(provider);
        if (card != null) {
            ClientCapeCards.toggle(card, show);
            ci.cancel();
        }
    }

    private static boolean saved(String order) {
        if (order == null) {
            return false;
        }
        for (String id : order.split(",")) {
            if (PolyPlusCapes.ID.equals(id.trim())) {
                return true;
            }
        }
        return false;
    }
}
