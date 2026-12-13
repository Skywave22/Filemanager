package com.agon.app.data

import java.io.File
import java.io.IOException

/**
 * Conflict policy applied when an extracted entry would overwrite an existing file.
 *
 * Index values are persisted in preferences, so never reorder the first four.
 */
enum class Conflict {
    Ask, KeepBoth, Skip, Overwrite, NewerOnly;

    val label get() = when (this) {
        Ask -> "Ask on every conflict"
        KeepBoth -> "Keep both (rename new)"
        Skip -> "Skip existing files"
        Overwrite -> "Overwrite existing files"
        NewerOnly -> "Overwrite when archive file is newer"
    }

    val short get() = when (this) {
        Ask -> "Ask"
        KeepBoth -> "Keep both"
        Skip -> "Skip"
        Overwrite -> "Overwrite"
        NewerOnly -> "If newer"
    }
}

/**
 * One immutable extraction policy. Built by UnpackPanel, persisted defaults live in [Preferences].
 *
 * @param conflict what to do when the destination path already exists
 * @param flatten drop directory structure and write every file into the destination folder
 * @param extensions optional comma/space separated whitelist ("jpg png .gif")
 * @param pattern optional wildcard filename filter ("*.log", "photo-2024*")
 * @param deleteSource remove the archive after a fully successful extraction without skips
 */
data class ExtractOptions @JvmOverloads constructor(
    val conflict: Conflict = Conflict.KeepBoth,
    val flatten: Boolean = false,
    val extensions: String = "",
    val pattern: String = "",
    val deleteSource: Boolean = false
) {
    val extList: List<String>
        get() = extensions.lowercase().split(',', ' ', ';').map { it.trim().removePrefix(".") }.filter { it.isNotEmpty() }

    /** Only real file entries are filterable; folders always extract so paths survive. */
    fun accepts(node: Node): Boolean {
        if (node.folder) return true
        val exts = extList
        if (exts.isNotEmpty() && node.ext !in exts) return false
        if (pattern.isNotBlank()) return wildcard(pattern.trim(), node.name) || wildcard(pattern.trim(), node.path)
        return true
    }

    val activeFilter get() = extList.isNotEmpty() || pattern.isNotBlank()
}

/** Case-insensitive '*'/'?' wildcard matcher, no regex escaping pitfalls. Linear in pattern+text. */
fun wildcard(pattern: String, text: String): Boolean {
    val p = pattern.lowercase()
    val t = text.lowercase()
    var pi = 0
    var ti = 0
    var star = -1
    var mark = 0
    while (ti < t.length) {
        when {
            pi < p.length && (p[pi] == '?' || p[pi] == t[ti]) -> { pi++; ti++ }
            pi < p.length && p[pi] == '*' -> { star = pi++; mark = ti }
            star >= 0 -> { pi = star + 1; ti = ++mark }
            else -> return false
        }
    }
    while (pi < p.length && p[pi] == '*') pi++
    return pi == p.length
}

/** Result counters shown after extraction so the user always knows what happened. */
data class ExtractReport(
    val written: Int = 0,
    val replaced: Int = 0,
    val keptBoth: Int = 0,
    val skipped: Int = 0,
    val deletedArchive: Boolean = false
) {
    val empty get() = written == 0 && replaced == 0 && keptBoth == 0 && skipped == 0
    fun summary(): String {
        val parts = mutableListOf<String>()
        if (written > 0) parts += fileCount(written)
        if (replaced > 0) parts += "$replaced replaced"
        if (keptBoth > 0) parts += "$keptBoth kept as copies"
        if (skipped > 0) parts += "$skipped skipped"
        if (deletedArchive) parts += "archive removed"
        return parts.ifEmpty { listOf("Nothing extracted") }.joinToString("  •  ")
    }
}

/**
 * Journal of files written by one extraction so cancellation can remove partial output.
 * Only paths recorded here are ever deleted — pre-existing user files are never touched.
 */
class ExtractJournal {
    private val files = ArrayList<File>()
    @Synchronized fun record(file: File) { files += file }
    @Synchronized fun rollback() {
        for (file in files.asReversed()) runCatching { if (file.isFile) file.delete() }
        files.clear()
    }
    @Synchronized fun seal() { files.clear() }
}

internal fun uniqueIsolated(parent: File, name: String): File {
    val base = stem(name)
    val ext = name.removePrefix(base)
    var next = File(parent, name)
    var i = 2
    while (next.exists()) next = File(parent, "$base (${i++})$ext")
    return next
}

/** Write to a hidden sibling of [this] and rename over it, so a failed write never truncates the target. */
internal inline fun <T> File.withSiblingPart(block: (File) -> T): T {
    val directory = parentFile ?: throw IOException("No parent folder for $name.")
    val part = File(directory, ".${name}.zipvale-part")
    runCatching { part.delete() }
    try {
        return block(part)
    } catch (e: Throwable) {
        runCatching { part.delete() }
        throw e
    }
}

/** Refuse to extract when free space cannot hold the known contents plus a safety margin. */
internal fun checkFreeSpace(destination: File, required: Long) {
    if (required <= 0) return
    val usable = destination.usableSpace
    if (usable > 0 && required > usable - 16 * MIB) {
        throw IOException("Not enough free space. ${sizeText(required)} needed, ${sizeText(usable)} available.")
    }
}
