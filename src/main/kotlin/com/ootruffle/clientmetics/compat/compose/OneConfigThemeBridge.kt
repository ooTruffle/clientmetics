@file:OptIn(ExperimentalOneConfigUiApi::class)

package com.ootruffle.clientmetics.compat.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.Dp
import org.polyfrost.compose.effect.polyGlassSplit
import org.polyfrost.oneconfig.api.ui.v1.components.liquidGlass
import com.ootruffle.clientmetics.Clientmetics
import com.ootruffle.clientmetics.compat.OneConfigCompat
import org.polyfrost.oneconfig.api.ui.v1.ExperimentalOneConfigUiApi
import org.polyfrost.oneconfig.api.ui.v1.theme.OneConfigTheme
import org.polyfrost.oneconfig.api.ui.v1.theme.OneConfigUITheme
import org.polyfrost.oneconfig.api.ui.v1.theme.ProvideOneConfigTheme
import org.polyfrost.oneconfig.api.ui.v1.theme.ThemeStyle

/**
 * Themes the wardrobe with OneConfig's own theme provider, so it gets the theme exactly as
 * OneConfig's menu draws it: every built-in and custom theme, the theme's palette accent, accent
 * text recoloured to stay readable, Reduce Transparency, and the animation when the theme changes.
 * Only used while OneConfig is active and its UI API answers; otherwise the wardrobe falls back to
 * [WardrobeThemes.current].
 */
internal object OneConfigThemeBridge {
    @Volatile private var broken = false

    /** Whether OneConfig's theme API can be used (checked outside composition, where errors can be caught). */
    fun usable(): Boolean {
        if (broken || !OneConfigCompat.isActive()) return false
        return try {
            OneConfigTheme.ensureLoaded()
            OneConfigTheme.active != null
        } catch (t: Throwable) {
            broken = true
            Clientmetics.LOGGER.warn("Couldn't use OneConfig's theme; the wardrobe matches it by name instead: {}", t.toString())
            false
        }
    }

    @Composable
    fun Provide(appearance: Appearance, content: @Composable () -> Unit) {
        ProvideOneConfigTheme {
            val source = OneConfigTheme.current
            val accent = OneConfigTheme.accent
            val theme = remember(source) { convert(source) }
            // A gradient shows as a non-solid brush; its end comes from the player's accent setting.
            val gradient = source.accentBrush !is SolidColor
            val pair = accent to (if (gradient) WardrobeThemes.accent().second else accent)
            SideEffect { setAccent(pair) }
            CompositionLocalProvider(LocalTheme provides theme, LocalAppearance provides appearance, content = content)
        }
    }

    /**
     * OneConfig's PolyGlass window: the glass rim and highlight, then the game behind it frosted and
     * tinted, the sidebar and page each at their opacity setting (as OneConfig's own shell does it).
     */
    @Composable
    fun Modifier.windowGlass(shape: Shape, splitX: Dp, sidebarOpacity: Float, pageOpacity: Float): Modifier =
        liquidGlass(shape, frosted = false).polyGlassSplit(
            shape, splitX,
            (sidebarOpacity / DEFAULT_SIDEBAR_OPACITY).coerceIn(0f, 1f),
            (pageOpacity / DEFAULT_PAGE_OPACITY).coerceIn(0f, 1f),
            tint = ::glassTint,
            opaque = { OneConfigPrefs.bool("reduceTransparency", false) },
        )

    /** The glass rim and highlight OneConfig gives its cards with a glass theme. */
    @Composable
    fun Modifier.cardGlass(shape: Shape): Modifier = liquidGlass(shape, frosted = false)

    // OneConfig's glass tint (its accent, or the biome colour), which isn't in its public API.
    private val tintFill: Pair<Any, java.lang.reflect.Method>? by lazy {
        runCatching {
            val cls = Class.forName("org.polyfrost.oneconfig.internal.ui.themes.GlassTintColor")
            cls.getField("INSTANCE").get(null) to cls.getMethod("getFill-0d7_KjU")
        }.getOrNull()
    }

    private fun glassTint(): Color {
        val (owner, getter) = tintFill ?: return Color.Transparent
        return runCatching { Color((getter.invoke(owner) as Long).toULong()) }.getOrDefault(Color.Transparent)
    }

    private fun convert(t: OneConfigUITheme) = WardrobeTheme(
        name = t.name,
        pageBackground = t.pageBackground,
        sidebarBackground = t.sidebarBackground,
        chipBackground = t.chipBackground,
        modCardBackground = t.modCardBackground,
        componentBackground = t.componentBackground,
        borderColor = t.borderColor,
        textColor = t.textColor,
        textColorSecondary = t.textColorSecondary,
        accentTextColor = t.accentTextColor,
        shadowColor = t.shadowColor,
        shadowEnabled = t.shadowEnabled,
        backgroundShape = t.backgroundShape,
        navEntryShape = t.sideBarNavigationEntryShape,
        modCardShape = t.modCardShape,
        checkBoxShape = t.checkBoxShape,
        buttonShape = t.buttonShape,
        circleShape = t.circleShape,
        fontFamily = t.fontFamily,
        // OneConfig's glass themes scale their own alpha by the opacity sliders and have no accent glow.
        glass = t.style == ThemeStyle.Glass,
        glow = t.style != ThemeStyle.Glass,
        translucentSelection = t.translucentSelection,
    )
}
