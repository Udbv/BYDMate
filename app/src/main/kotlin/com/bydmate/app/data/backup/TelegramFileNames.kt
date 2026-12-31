package com.bydmate.app.data.backup

import java.io.File

private val ALLOWED_EXTENSIONS = setOf("apk", "zip", "txt", "log", "json", "pdf", "png", "jpg")

/** Refused by the FUSE storage of Android, or a path trick. */
private val ILLEGAL_CHARS = setOf(':', '*', '?', '"', '<', '>', '|')

/** Room under the 255-byte limit of a file name for `-99` and `.part`. */
private const val MAX_NAME_BYTES = 200

/**
 * The name a file from the chat is saved under: the base name only, without control characters or
 * leading dots, shortened to fit a file system. Null when nothing is left or the extension is not
 * one we accept; the extension itself is kept as sent.
 */
internal fun safeFileName(raw: String): String? {
    val name = raw.substringAfterLast('/').substringAfterLast('\\')
        .filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }
        .map { if (it in ILLEGAL_CHARS) '_' else it }
        .joinToString("")
        .trim()
        .trimStart('.', ' ')
    val extension = name.substringAfterLast('.', "")
    if (extension.lowercase() !in ALLOWED_EXTENSIONS) return null
    var stem = name.dropLast(extension.length + 1)
    while (stem.isNotEmpty() && "$stem.$extension".toByteArray().size > MAX_NAME_BYTES) {
        stem = stem.dropLast(if (stem.last().isLowSurrogate()) 2 else 1)
    }
    return if (stem.isEmpty()) null else "$stem.$extension"
}

/**
 * Where [name] of [size] bytes goes in [dir]: the first of `name`, `name-1`, `name-2`... that is
 * free, or that already is a file of that size (downloaded before).
 */
internal fun downloadTarget(dir: File, name: String, size: Long?): File {
    val stem = name.substringBeforeLast('.')
    val extension = name.substringAfterLast('.')
    return generateSequence(0) { it + 1 }
        .map { File(dir, if (it == 0) name else "$stem-$it.$extension") }
        .first { !it.exists() || (it.isFile && it.length() == size) }
}
