package com.ootruffle.clientmetics.mixins;

import org.polyfrost.polyplus.client.cosmetics.capes.CapeProvider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** PolyPlus 2.6's {@code CapeProvider(name, ordinal, id, displayName)} enum constructor. */
@Mixin(targets = "org.polyfrost.polyplus.client.cosmetics.capes.CapeProvider", remap = false)
public interface PolyPlusCapeProviderAccessor {

    @Invoker(value = "<init>", remap = false)
    static CapeProvider clientmetics$create(String name, int ordinal, String id, String displayName) {
        throw new AssertionError();
    }
}
