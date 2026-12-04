package com.ootruffle.clientmetics.compat.compose

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.onGloballyPositioned
import com.ootruffle.clientmetics.render.PreviewRenderer
import com.ootruffle.clientmetics.render.WardrobeSource
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiScreen
import net.minecraft.client.renderer.GlStateManager
import org.lwjgl.opengl.GL11
import org.polyfrost.compose.backend.drawPoly
import org.polyfrost.compose.minecraft.render.OffscreenTarget
import org.polyfrost.compose.minecraft.render.TextureRenderer

/** Java entry point for the wardrobe screen. */
object ComposeWardrobe {
    @JvmStatic
    fun create(): GuiScreen = ComposeWardrobeScreen()

    /**
     * Dev autotest only: switches the wardrobe to [theme] (a theme name such as "Minecraft Light",
     * or null to keep it) and the accent to [accent] (hex RGB, or null), returning what puts them back.
     */
    @JvmStatic
    fun devTheme(theme: String?, accent: String?): Runnable {
        WardrobeThemes.all.firstOrNull { it.name.equals(theme, true) }?.let { WardrobeThemes.themeOverride = it }
        if (accent != null) WardrobeThemes.accentOverride = 0xFF000000.toInt() or accent.removePrefix("#").toInt(16)
        return Runnable {
            WardrobeThemes.themeOverride = null
            WardrobeThemes.accentOverride = null
        }
    }
}

/**
 * [WardrobeScreen] on 1.8.9. Each 3D preview is rendered with [PreviewRenderer] into its own
 * offscreen framebuffer just before Compose draws, and Compose paints that texture inside the card
 * (as PolyPlus does for its player preview).
 */
class ComposeWardrobeScreen : WardrobeScreen() {

    /** One offscreen preview: its size in pixels (from layout) and its framebuffer. */
    private class Thumb {
        var width = 0
        var height = 0
        var target: OffscreenTarget? = null
        var ready = false
    }

    // Keyed by WardrobeSource.Item.key; BIG is the outfit preview. Render thread only.
    private val thumbs = HashMap<String, Thumb>()

    override fun doesGuiPauseGame(): Boolean = pausesGame()

    override fun drawScreen(mouseX: Int, mouseY: Int, partialTicks: Float) {
        if (!beforeFrame()) return
        renderThumbs()
        super.drawScreen(mouseX, mouseY, partialTicks)
    }

    override fun onGuiClosed() {
        super.onGuiClosed()
        for (t in thumbs.values) t.target?.dispose()
        thumbs.clear()
    }

    private fun thumb(id: String): Thumb = thumbs.getOrPut(id) { Thumb() }

    private fun releaseThumb(id: String) {
        thumbs.remove(id)?.target?.dispose()
    }

    /** Renders every preview that's on screen into its framebuffer. */
    private fun renderThumbs() {
        val mc = Minecraft.getMinecraft()
        val player = mc.thePlayer ?: return
        val source = WardrobeSource.current()
        val byKey = source.owned().associateBy { it.key }
        for ((id, t) in thumbs) {
            if (t.width <= 0 || t.height <= 0) continue
            val item = if (id == BIG) null else byKey[id]
            if (id != BIG && item == null) continue // From the other source; released when its card goes.
            if (item != null && !item.drawable) { t.ready = false; continue } // The card says "No preview".
            val target = t.target ?: OffscreenTarget().also { t.target = it }
            if (!target.resolve(t.width, t.height)) {
                t.ready = false
                continue
            }
            val fb = target.target ?: continue
            fb.bindFramebuffer(true)
            GlStateManager.clearColor(0f, 0f, 0f, 0f)
            GlStateManager.clear(GL11.GL_COLOR_BUFFER_BIT or GL11.GL_DEPTH_BUFFER_BIT)
            GlStateManager.matrixMode(GL11.GL_PROJECTION)
            GlStateManager.pushMatrix()
            GlStateManager.loadIdentity()
            GlStateManager.ortho(0.0, t.width.toDouble(), t.height.toDouble(), 0.0, 1000.0, 3000.0)
            GlStateManager.matrixMode(GL11.GL_MODELVIEW)
            GlStateManager.pushMatrix()
            GlStateManager.loadIdentity()
            GlStateManager.translate(0f, 0f, -2000f)
            try {
                if (item == null) {
                    PreviewRenderer.draw(player, source.outfit(), 0, 0, t.width, t.height, previewYaw)
                } else {
                    PreviewRenderer.draw(player, source.outfit(item), 0, 0, t.width, t.height, 0f)
                }
                t.ready = true
            } finally {
                GlStateManager.popMatrix()
                GlStateManager.matrixMode(GL11.GL_PROJECTION)
                GlStateManager.popMatrix()
                GlStateManager.matrixMode(GL11.GL_MODELVIEW)
                mc.framebuffer.bindFramebuffer(true)
            }
        }
    }

    /** Reports the box's size for rendering and paints the framebuffer. */
    @Composable
    override fun Preview(id: String, modifier: Modifier, content: @Composable () -> Unit) {
        // Reading the frame clock redraws the box every frame, so animations play.
        val frame by produceState(0L) { while (true) withFrameNanos { value = it } }
        DisposableEffect(id) { onDispose { releaseThumb(id) } }
        Box(
            modifier
                .onGloballyPositioned { val t = thumb(id); t.width = it.size.width; t.height = it.size.height }
                .drawBehind {
                    if (frame == 0L) return@drawBehind
                    val t = thumbs[id] ?: return@drawBehind
                    val fb = t.target?.target ?: return@drawBehind
                    if (!t.ready) return@drawBehind
                    val w = size.width
                    val h = size.height
                    drawPoly { ctx -> (ctx.renderer as? TextureRenderer)?.texture(fb, 0f, 0f, w, h, 0f, 1f, 1f, 0f, 1f) }
                },
        ) { content() }
    }

}
