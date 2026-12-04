package com.ootruffle.clientmetics.compat.compose

import com.ootruffle.clientmetics.render.Notice
import net.minecraft.client.gui.GuiScreen
import org.polyfrost.compose.minecraft.screen.ComposeSupport
import java.util.function.Consumer

/** Java entry point for the PolyCompose notice (see [Notice]). */
object ComposeNotice {
    /** The screen, or null if PolyCompose's UI is unavailable here. */
    @JvmStatic
    fun createOrNull(title: String, message: String, yes: String, no: String, delaySeconds: Int, onAnswer: Consumer<Boolean>): GuiScreen? =
        if (ComposeSupport.isAvailable) ComposeNoticeScreen(title, message, yes, no, delaySeconds, onAnswer) else null
}

/** [NoticeScreen] as a 1.8.9 screen. */
class ComposeNoticeScreen(
    title: String,
    message: String,
    yes: String,
    no: String,
    delaySeconds: Int,
    onAnswer: Consumer<Boolean>,
) : NoticeScreen(title, message, yes, no, delaySeconds, onAnswer) {

    override fun doesGuiPauseGame(): Boolean = false

    override fun drawScreen(mouseX: Int, mouseY: Int, partialTicks: Float) {
        if (beforeFrame()) super.drawScreen(mouseX, mouseY, partialTicks)
    }

}
