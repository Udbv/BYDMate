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
    private const val MAX_CODEPOINTS = 10
    private val SAFE = Regex("""[\p{L}\d :.<>~\-]+""")
    private val DIGITS = Regex("""\d""")
    @Volatile private var lastShape: String? = null

    fun note(rawTime: String?, parsedSeconds: Int) {
        val text = WazeGuidanceParser.normalizeLabel(rawTime ?: return)
        if (text.isEmpty()) return
        val shape = DIGITS.replace(text, "#") + if (parsedSeconds > 0) "" else "!"
        if (shape == lastShape) return
        lastShape = shape
        if (text.length > MAX_CHARS || !SAFE.matches(text)) {
            Trace.event(TraceArea.HUD, "eta-format", "len" to text.length, "known" to (parsedSeconds > 0))
            return
        }
        // The journal masks any non-ASCII value as <text>, so the string goes in as ASCII: letters
        // of other scripts become "?", exotic spaces "^", and their code points follow in "cp".
        val ascii = text.map { c -> if (c.code < 128) c else if (c.isWhitespace() || Character.isSpaceChar(c)) '^' else '?' }
            .joinToString("")
        val cps = text.filter { it.code >= 128 }.map { Integer.toHexString(it.code) }.distinct().take(MAX_CODEPOINTS)
            .joinToString(" ").ifEmpty { "-" }
        Trace.event(
            TraceArea.HUD, "eta-format", "raw" to ascii, "cp" to cps, "parsed_s" to parsedSeconds,
            "known" to (parsedSeconds > 0),
        )
    }

    internal fun reset() { lastShape = null }
}
