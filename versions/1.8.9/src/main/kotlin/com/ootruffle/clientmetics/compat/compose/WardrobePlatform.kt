package com.ootruffle.clientmetics.compat.compose

import net.minecraft.client.Minecraft
import net.minecraft.client.audio.PositionedSoundRecord
import net.minecraft.util.ResourceLocation
import org.polyfrost.compose.minecraft.legacy.InputConstants
import java.util.UUID

/** What the shared Compose screens need from the game, on 1.8.9. */
internal object WardrobePlatform {

    const val KEY_ESCAPE = InputConstants.KEY_ESCAPE

    fun close() = Minecraft.getMinecraft().displayGuiScreen(null)

    fun nowMillis(): Long = Minecraft.getSystemTime()

    fun username(): String = Minecraft.getMinecraft().session.username

    fun playerId(): UUID? = Minecraft.getMinecraft().thePlayer?.uniqueID

    fun clickSound() {
        Minecraft.getMinecraft().soundHandler.playSound(PositionedSoundRecord.create(ResourceLocation("gui.button.press"), 1f))
    }

}
