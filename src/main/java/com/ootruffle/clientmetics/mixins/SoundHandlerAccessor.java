package com.ootruffle.clientmetics.mixins;

import net.minecraft.client.audio.SoundHandler;
import net.minecraft.client.audio.SoundRegistry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The game's sound events, so uploaded collar sounds can be added to them (see {@code ItemSounds}). */
@Mixin(SoundHandler.class)
public interface SoundHandlerAccessor {

    @Accessor("sndRegistry")
    SoundRegistry clientmetics$registry();

}
