@file:OptIn(ExperimentalOneConfigUiApi::class)

package com.ootruffle.clientmetics.compat.compose

import com.ootruffle.clientmetics.Clientmetics
import com.ootruffle.clientmetics.compat.OneConfigCompat
import org.polyfrost.oneconfig.api.ui.v1.ExperimentalOneConfigUiApi
import org.polyfrost.oneconfig.api.ui.v1.theme.OneConfigTheme
import org.polyfrost.oneconfig.api.ui.v1.theme.OneConfigUITheme

/**
 * Reads OneConfig's active theme through its public UI API. That covers every theme, the Glass ones
 * and the player's own custom themes included, so the wardrobe uses the theme's real colours,
 * shapes and font. Only touched while OneConfig is active, and it turns itself off if the API is
 * missing or changes, so the wardrobe then falls back to matching the theme's name.
 */
internal object OneConfigThemeBridge {
    @Volatile private var broken = false
    private var lastSource: OneConfigUITheme? = null
    private var lastTheme: WardrobeTheme? = null

    /** The wardrobe version of OneConfig's active theme, or null without OneConfig (or if it can't be read). */
    fun active(): WardrobeTheme? {
        if (broken || !OneConfigCompat.isActive()) return null
        return try {
            val source = OneConfigTheme.active ?: return null
            synchronized(this) {
                // The same instance (or an equal one) keeps the same WardrobeTheme, so the provider only recomposes on a real change.
                lastTheme?.takeIf { source == lastSource } ?: convert(source).also {
                    lastSource = source
                    lastTheme = it
                }
            }
        } catch (t: Throwable) {
            broken = true
            Clientmetics.LOGGER.warn("Couldn't read OneConfig's theme; the wardrobe matches it by name instead: {}", t.toString())
            null
        }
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
    )
}
