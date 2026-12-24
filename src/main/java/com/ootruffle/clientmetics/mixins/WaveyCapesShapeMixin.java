package com.ootruffle.clientmetics.mixins;

import com.ootruffle.clientmetics.render.CapeShape;
import java.lang.reflect.Field;
import net.minecraft.client.entity.AbstractClientPlayer;
import org.polyfrost.waveycapes.render.CapePoses;
import org.polyfrost.waveycapes.render.Pose;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Optional WaveyCapes compat: hands the cape it just drew to {@link CapeShape}, so hoods are pushed by it.
 * Its poses are looked up by reflection rather than shadowed: a WaveyCapes without that field would
 * otherwise fail the whole mixin config, taking {@link WaveyCapesLayerMixin}'s Badlion capes with it.
 */
@Mixin(targets = "org.polyfrost.waveycapes.CapeLayer")
public abstract class WaveyCapesShapeMixin {

    /** CapeLayer's static {@code poses}; null until looked up, a dummy marker once it's known missing. */
    @Unique
    private static Object clientmetics$posesField;

    @Inject(method = "render", at = @At("TAIL"), require = 0)
    private static void clientmetics$recordSegments(AbstractClientPlayer player, float partialTicks, CallbackInfo ci) {
        try {
            if (clientmetics$posesField == null) {
                Object found = Boolean.FALSE;
                try {
                    final Field field = Class.forName("org.polyfrost.waveycapes.CapeLayer").getDeclaredField("poses");
                    field.setAccessible(true);
                    found = field;
                } catch (ReflectiveOperationException | RuntimeException ignored) {
                    // Another WaveyCapes version: hoods stay where they are.
                }
                clientmetics$posesField = found;
            }
            if (!(clientmetics$posesField instanceof Field field) || !(field.get(null) instanceof CapePoses poses)) {
                return;
            }
            final Pose[] rows = poses.getPoses();
            CapeShape.startSegments(player);
            for (int row = 0; row < rows.length && CapeShape.wantsSegment(row); row++) {
                final float y = (row + 1) / 16F;
                for (int edge = 0; edge < 2; edge++) {
                    // The outer face's bottom corners of this row, as CapeMesh draws them.
                    final float x = edge == 0 ? -0.3125F : 0.3125F;
                    CapeShape.segment(player, row, edge, rows[row].x(x, y, -0.0625F), rows[row].y(x, y, -0.0625F),
                            rows[row].z(x, y, -0.0625F));
                }
            }
        } catch (LinkageError | ReflectiveOperationException ignored) {
            // Another WaveyCapes version: hoods stay where they are.
        }
    }
}
