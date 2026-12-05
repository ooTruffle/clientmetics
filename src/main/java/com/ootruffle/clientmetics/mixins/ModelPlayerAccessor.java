package com.ootruffle.clientmetics.mixins;

import net.minecraft.client.model.ModelPlayer;
import net.minecraft.client.model.ModelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Exposes the cape part of the player model, so a custom cape can use its pivot/lean. */
@Mixin(ModelPlayer.class)
public interface ModelPlayerAccessor {

    @Accessor("bipedCape")
    ModelRenderer clientmetics$cape();
}
