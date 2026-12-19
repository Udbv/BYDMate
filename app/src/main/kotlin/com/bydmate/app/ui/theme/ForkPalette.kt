package com.bydmate.app.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Fixed colours of the fork's own drawings. They are series and map colours, not surface or text
 * tokens, so they stay the same in the light and the dark theme (and live here, outside the
 * screens, where ThemeColorGuardTest allows a literal).
 */
object ForkPalette {
    /** Energy split of a trip minute: climate, other consumers, traction without a front/rear split. */
    val climate = Color(0xFFA78BFA)
    val other = Color(0xFFDDD6FE)
    val unsplit = Color(0xFF94A3B8)

    /** Reach bands on the map: «likely» between the sure green and the eco-only orange; out of reach. */
    val reachLikely = Color(0xFFFACC15)
    val reachOut = Color(0xFFEF4444)

    /** The dark outline under a route line: it has to read on any map tile. */
    val mapOutline = Color.Black
}
