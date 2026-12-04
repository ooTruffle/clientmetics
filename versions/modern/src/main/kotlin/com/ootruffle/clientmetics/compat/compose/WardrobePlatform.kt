package com.ootruffle.clientmetics.compat.compose

import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.Minecraft
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.sounds.SoundEvents
import net.minecraft.util.Util
import java.util.UUID

/** What the shared Compose screens need from the game, on modern versions. */
internal object WardrobePlatform {

    const val KEY_ESCAPE = InputConstants.KEY_ESCAPE

    fun close() = Minecraft.getInstance().gui.setScreen(null)

    fun nowMillis(): Long = Util.getMillis()

    fun username(): String = Minecraft.getInstance().user.name

    fun playerId(): UUID? = Minecraft.getInstance().player?.uuid

    fun clickSound() {
        Minecraft.getInstance().soundManager.play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1f))
    }

}
