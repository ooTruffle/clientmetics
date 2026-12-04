package com.ootruffle.clientmetics.compat.compose

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.ootruffle.clientmetics.render.PreviewRenderer
import com.ootruffle.clientmetics.render.WardrobeSource
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import org.polyfrost.compose.minecraft.preview.McContent

/** Java entry point for the wardrobe screen. */
object ComposeWardrobe {
    @JvmStatic
    fun create(): Screen = ComposeWardrobeScreen()
}

/**
 * [WardrobeScreen] on modern versions. Each 3D preview is a PolyCompose [McContent]: it hands us
 * an offscreen target sized to the box, bound and with a pixel projection, right before the UI
 * draws, and [PreviewRenderer] draws the player into it there and then.
 */
class ComposeWardrobeScreen : WardrobeScreen() {

    override fun isPauseScreen(): Boolean = pausesGame()

    override fun extractRenderState(ctx: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, tickDelta: Float) {
        if (beforeFrame()) super.extractRenderState(ctx, mouseX, mouseY, tickDelta)
    }

    @Composable
    override fun Preview(id: String, modifier: Modifier, content: @Composable () -> Unit) {
        Box(modifier) {
            // Live, so the outfit keeps turning and animated cosmetics play.
            McContent(Modifier.matchParentSize(), live = true, key = id) { _, w, h -> draw(id, w, h) }
            content()
        }
    }

    /** Draws preview [id] into the bound target; false when there's nothing to draw. */
    private fun draw(id: String, w: Int, h: Int): Boolean {
        val player = Minecraft.getInstance().player ?: return false
        val source = WardrobeSource.current()
        val outfit = if (id == BIG) {
            source.outfit()
        } else {
            // From the other source, or a card that says "No preview": nothing.
            val item = source.owned().firstOrNull { it.key == id } ?: return false
            if (!item.drawable) return false
            source.outfit(item)
        } ?: return false
        PreviewRenderer.draw(player, outfit, 0, 0, w, h, if (id == BIG) previewYaw else 0f)
        return true
    }

}
