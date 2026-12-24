package com.ootruffle.clientmetics.mixins;

import com.ootruffle.clientmetics.render.CapeShape;
import dev.deftu.bettercloaks.core.physics.Cloth;
import dev.deftu.bettercloaks.render.CapeGeometry;
import java.util.UUID;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Optional BetterCloaks compat: hands the cloth it's about to draw to {@link CapeShape}, so hoods
 * are pushed by it. With BetterCloaks off (it returns null) the vanilla cape already recorded stays.
 */
@Mixin(targets = "dev.deftu.bettercloaks.render.CapeSimulation", remap = false)
public abstract class BetterCloaksShapeMixin {

    @Inject(method = "step", at = @At("RETURN"), remap = false)
    private void clientmetics$recordCloth(UUID player, double x, double y, double z, float yaw, float pitch,
                                          boolean sneaking, boolean upsideDown, float submersion, boolean riding,
                                          double distance, CallbackInfoReturnable<CapeGeometry> cir) {
        final CapeGeometry geometry = cir.getReturnValue();
        if (geometry == null) {
            return;
        }
        try {
            final Cloth cloth = geometry.getCloth();
            CapeShape.recordCloth(player, cloth.getRender(), cloth.getCols(), cloth.getRows(),
                    geometry.getStyle().getThickness());
        } catch (LinkageError ignored) {
            // Another BetterCloaks version: hoods keep the vanilla cape's swing.
        }
    }
}
