package com.bydmate.app.navdata

import com.bydmate.app.diagnostics.Trace
import com.bydmate.app.diagnostics.TraceArea

/**
 * The trip log's record of how Waze writes the remaining time (#111): the duration label alone,
 * once per change of its shape (digits masked), never per read. Only that one string is kept,
 * and only when it is short and made of digits, letters, spaces and ":.<>~-" - nothing that
 * could carry a street or a place name.
 */
object WazeEtaFormatLog {
    private const val MAX_CHARS = 32
    private val SAFE = Regex("""[\p{L}\d :.<>~\-]+""")
    private val DIGITS = Regex("""\d""")
    @Volatile private var lastShape: String? = null

    fun note(rawTime: String?, parsedSeconds: Int) {
        val text = WazeGuidanceParser.normalizeLabel(rawTime ?: return)
        if (text.isEmpty()) return
        val shape = DIGITS.replace(text, "#") + if (parsedSeconds > 0) "" else "!"
        if (shape == lastShape) return
        lastShape = shape
        val shown = if (text.length <= MAX_CHARS && SAFE.matches(text)) text else "(not logged: ${text.length} chars)"
        Trace.event(
            TraceArea.HUD, "eta-format", "raw" to shown, "parsed_s" to parsedSeconds,
            "known" to (parsedSeconds > 0),
        )
    }

    internal fun reset() { lastShape = null }
}
