package com.ootruffle.clientmetics.compat.compose

import com.ootruffle.clientmetics.render.Notice
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import org.polyfrost.compose.minecraft.screen.ComposeSupport
import java.util.function.Consumer

/** Java entry point for the PolyCompose notice (see [Notice]). */
object ComposeNotice {
    /** The screen, or null if PolyCompose's UI is unavailable here. */
    @JvmStatic
    fun createOrNull(title: String, message: String, yes: String, no: String, delaySeconds: Int, onAnswer: Consumer<Boolean>): Screen? =
        if (ComposeSupport.isAvailable) ComposeNoticeScreen(title, message, yes, no, delaySeconds, onAnswer) else null
}

/** [NoticeScreen] as a modern screen. */
class ComposeNoticeScreen(
    title: String,
    message: String,
    yes: String,
    no: String,
    delaySeconds: Int,
    onAnswer: Consumer<Boolean>,
) : NoticeScreen(title, message, yes, no, delaySeconds, onAnswer) {

    override fun isPauseScreen(): Boolean = false

    override fun extractRenderState(ctx: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, tickDelta: Float) {
        if (beforeFrame()) super.extractRenderState(ctx, mouseX, mouseY, tickDelta)
    }

}
