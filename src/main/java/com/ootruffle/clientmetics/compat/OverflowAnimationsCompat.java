package com.ootruffle.clientmetics.compat;

import com.ootruffle.clientmetics.Clientmetics;
import java.lang.reflect.Method;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.entity.Entity;

/**
 * OverflowAnimations support, found at runtime. Its 1.7 sneak animation takes away the player
 * model's own sneak drop (the 0.2 block {@code ModelBiped} moves the whole model down by) and
 * lowers the entity instead, so layers that copy vanilla's drop would end up lower than the body.
 */
public final class OverflowAnimationsCompat {

    private static final Method OLD_SNEAK_MODEL = find();

    private OverflowAnimationsCompat() {}

    private static Method find() {
        if (!FabricLoader.getInstance().isModLoaded("overflowanimations")) {
            return null;
        }
        try {
            return Class.forName("org.polyfrost.overflowanimations.legacy.model.LegacyEyeHeight")
                    .getMethod("isOldSneakModel");
        } catch (ReflectiveOperationException | LinkageError e) {
            Clientmetics.LOGGER.warn("Couldn't find OverflowAnimations' sneak setting; cosmetics sneak as in vanilla: {}", e.toString());
            return null;
        }
    }

    /** Whether the player model moves down while {@code entity} sneaks, as vanilla's does. */
    public static boolean modelDropsWhenSneaking(Entity entity) {
        if (!entity.isSneaking()) {
            return false;
        }
        if (OLD_SNEAK_MODEL == null) {
            return true;
        }
        try {
            return !(Boolean) OLD_SNEAK_MODEL.invoke(null);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return true;
        }
    }
}
