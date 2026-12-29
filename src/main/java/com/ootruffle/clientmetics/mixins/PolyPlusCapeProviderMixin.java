package com.ootruffle.clientmetics.mixins;

import com.ootruffle.clientmetics.compat.polyplus.PolyPlusCapes;
import com.ootruffle.clientmetics.compat.polyplus.PolyPlusHook;
import java.util.Arrays;
import kotlin.enums.EnumEntries;
import kotlin.enums.EnumEntriesKt;
import org.polyfrost.polyplus.client.cosmetics.capes.CapeProvider;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Adds a {@code CLIENTMETICS} constant to PolyPlus 2.6's {@code CapeProvider} enum, last, so it's
 * in {@code values()} and {@code entries} before anything else reads them. PolyPlus sizes its
 * per-provider tables and {@code when} mappings from those. A {@code when} on providers without an
 * {@code else} throws for the new entry, so each of those needs its own hook: as of PolyPlus 2.8
 * that's only {@code whoSees} (see {@link PolyPlusCapesPageMixin}).
 */
@Mixin(targets = "org.polyfrost.polyplus.client.cosmetics.capes.CapeProvider", remap = false)
public abstract class PolyPlusCapeProviderMixin {

    @Shadow @Final @Mutable private static CapeProvider[] $VALUES;
    @Shadow @Final @Mutable private static EnumEntries<CapeProvider> $ENTRIES;

    @Inject(method = "<clinit>", at = @At("TAIL"), remap = false)
    private static void clientmetics$addProvider(CallbackInfo ci) {
        if (PolyPlusHook.isOff()) {
            return;
        }
        final CapeProvider[] values = $VALUES;
        final CapeProvider ours = PolyPlusCapeProviderAccessor.clientmetics$create(
                "CLIENTMETICS", values.length, PolyPlusCapes.ID, PolyPlusCapes.NAME);
        final CapeProvider[] grown = Arrays.copyOf(values, values.length + 1);
        grown[values.length] = ours;
        $VALUES = grown;
        $ENTRIES = EnumEntriesKt.enumEntries(grown);
        PolyPlusCapes.setProvider(ours);
    }
}
