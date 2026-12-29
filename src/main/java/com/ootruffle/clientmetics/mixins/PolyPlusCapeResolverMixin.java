package com.ootruffle.clientmetics.mixins;

import com.ootruffle.clientmetics.compat.polyplus.PolyPlusCapes;
import net.minecraft.client.Minecraft;
import org.polyfrost.polyplus.client.cosmetics.access.VanillaCapeLookup;
import org.polyfrost.polyplus.client.cosmetics.capes.CapeCache;
import org.polyfrost.polyplus.client.cosmetics.capes.CapeLook;
import org.polyfrost.polyplus.client.cosmetics.capes.CapeProvider;
import org.polyfrost.polyplus.client.cosmetics.capes.CapeTarget;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Hooks into PolyPlus 2.6's cape resolver:
 * <ul>
 * <li>{@code providerOf}: a cape in the {@code clientmetics} namespace came from the Clientmetics
 * provider. PolyPlus then treats the cape {@code getLocationCape} returned as ours: kept when
 * Clientmetics wins, replaced when a provider above it has a cape, gone when Clientmetics is
 * turned off.</li>
 * <li>{@code decide} and {@code localShowing}: with "Cloaks Over PolyPlus Capes" on (see
 * {@link PolyPlusCapes#overrides}), Clientmetics wins before any provider is asked, even
 * PolyPlus's own, which PolyPlus always ranks first. Since PolyPlus didn't win, its drawn capes
 * stay hidden too ({@code hidesPolyPlusCape}).</li>
 * </ul>
 */
@Mixin(targets = "org.polyfrost.polyplus.client.cosmetics.CapeResolver", remap = false)
public abstract class PolyPlusCapeResolverMixin {

    @Inject(method = "providerOf", at = @At("HEAD"), cancellable = true, remap = false)
    private void clientmetics$ourNamespace(String namespace, CallbackInfoReturnable<CapeProvider> cir) {
        final CapeProvider ours = PolyPlusCapes.provider();
        if (ours != null && PolyPlusCapes.ID.equals(namespace)) {
            cir.setReturnValue(ours);
        }
    }

    /**
     * Kotlin ends internal names with the module's name, which PolyPlus 2.8 changed, so this lists
     * the name before and since.
     */
    @Inject(method = {"decide$org_polyfrost_polyplus", "decide$PolyPlus_polyplus"},
            at = @At("HEAD"), cancellable = true, remap = false)
    private void clientmetics$overPolyPlus(CapeTarget target, VanillaCapeLookup vanilla, CapeCache cache, CallbackInfo ci) {
        if (PolyPlusCapes.overrides(target.getId())
                && PolyPlusCapes.settle(cache, CapeLook.Below.INSTANCE)) {
            ci.cancel();
        }
    }

    /** What PolyPlus's Capes page says you're showing. */
    @Inject(method = "localShowing", at = @At("HEAD"), cancellable = true, remap = false)
    private void clientmetics$localOverPolyPlus(CallbackInfoReturnable<CapeProvider> cir) {
        if (PolyPlusCapes.overrides(Minecraft.getMinecraft().getSession().getProfile().getId())) {
            cir.setReturnValue(PolyPlusCapes.provider());
        }
    }
}
