package com.agon.app.data

import java.io.File

/**
 * Batch rename planning.
 *
 * A pattern is a plain template with three tokens:
 *
 *   {name}  original file name without its extension
 *   {ext}   original extension, without the dot (empty for folders and files without one)
 *   {n}     sequence number, padded to two digits as {nn} or three as {nnn}
 *
 * Example: "{name}_{nn}" renames `photo.jpg` to `photo_01.jpg`.
 *
 * Renames are computed in two phases so a plan can never half-apply: every target name
 * is validated (illegal characters, length, duplicates) before anything touches disk,
 * and [RenamePlan.safe] tells the caller whether the whole batch can run as-is.
 */
data class RenameItem(val file: File, val from: String, val to: String) {
    val changed get() = from != to
}

data class RenamePlan(val items: List<RenameItem>, val error: String? = null) {
    val safe get() = error == null && items.isNotEmpty()
    val changes get() = items.count { it.changed }
}

private val seqToken = Regex("\\{n{1,4}}")

/**
 * Expand one name through [pattern] with sequence number [index] (1-based).
 *
 * The extension is preserved automatically unless the pattern already spelled it out
 * with {ext} or ended in an explicit extension of its own.
 */
fun expandPattern(pattern: String, file: File, index: Int): String {
    val ext = if (file.isDirectory) "" else file.extension
    val stem = if (file.isDirectory || ext.isEmpty()) file.name else file.name.removeSuffix(".$ext")
    var out = pattern.replace("{name}", stem).replace("{ext}", ext)
    out = seqToken.replace(out) { match ->
        val width = match.value.length - 2 // minus the two braces
        if (width <= 0) index.toString() else index.toString().padStart(width.coerceIn(1, 9), '0')
    }
    if (ext.isEmpty() || "{ext}" in pattern) return out
    // Keep the original extension unless the expanded name already ends with it.
    return if (out.endsWith(".$ext", ignoreCase = true)) out else "$out.$ext"
}

/** Remove characters a file name can never contain, then bound the byte length. */
fun sanitizeName(raw: String): String = cleanName(raw)

/**
 * Build and validate a rename plan. Pure: takes the files and pattern, returns names.
 * Never throws — problems are reported through [RenamePlan.error] so the UI can show
 * a reason before the user commits.
 */
fun planRename(files: List<File>, pattern: String): RenamePlan {
    if (files.isEmpty()) return RenamePlan(emptyList(), "Select at least one file.")
    if (pattern.isBlank()) return RenamePlan(emptyList(), "Enter a pattern.")
    if ("{name}" !in pattern && "{ext}" !in pattern && !seqToken.containsMatchIn(pattern))
        return RenamePlan(emptyList(), "Include {name}, {ext} or {n} so names can be built.")

    val items = ArrayList<RenameItem>(files.size)
    val seen = HashSet<String>()
    files.forEachIndexed { i, file ->
        val target = sanitizeName(expandPattern(pattern, file, i + 1).trim())
        if (!isValidName(target)) return RenamePlan(emptyList(), "\"$target\" isn't a valid file name.")
        if (!seen.add(target.lowercase())) return RenamePlan(emptyList(), "Two files would be named \"$target\".")
        items += RenameItem(file, file.name, target)
    }
    return RenamePlan(items)
}

/**
 * Apply a validated plan. Staged through temporary names first so a swap
 * (`a.txt` -> `b.txt` while `b.txt` -> `c.txt`) can never collide with itself.
 * Returns the new files in input order. Stops and reports on the first failure.
 */
fun applyRename(plan: RenamePlan): List<File> {
    require(plan.safe) { plan.error ?: "The plan is not safe to apply." }
    val touched = plan.items.filter { it.changed }
    if (touched.isEmpty()) return plan.items.map { it.file }
    // Phase 1: move every source out of the way to a unique temporary name.
    val staged = ArrayList<Pair<RenameItem, File>>(touched.size)
    try {
        touched.forEachIndexed { i, item ->
            val temp = File(item.file.parentFile, ".zipvale-rn-${System.nanoTime()}-$i")
            if (!item.file.renameTo(temp)) throw java.io.IOException("Could not rename ${item.from}.")
            staged += item to temp
        }
        // Phase 2: move temporaries to their final names.
        staged.forEach { (item, temp) ->
            val target = File(item.file.parentFile, item.to)
            if (target.exists()) throw java.io.IOException("${item.to} already exists.")
            if (!temp.renameTo(target)) throw java.io.IOException("Could not rename ${item.from}.")
        }
    } catch (e: Exception) {
        // Roll back whatever is still staged so the user is left with the original names.
        staged.forEach { (item, temp) ->
            if (temp.exists()) runCatching { temp.renameTo(File(item.file.parentFile, item.from)) }
        }
        throw e
    }
    return plan.items.map { item ->
        if (item.changed) File(item.file.parentFile, item.to) else item.file
    }
}

/** A located text match for content search. */
data class TextMatch(val file: File, val line: Int, val text: String)

/**
 * Search one file's text for [query]. Case-insensitive, bounded so a huge log file
 * cannot stall the worker: at most [limit] matches and [maxBytes] bytes are read.
 */
fun searchText(file: File, query: String, limit: Int = 50, maxBytes: Long = 2L * 1024 * 1024): List<TextMatch> {
    if (query.isBlank()) return emptyList()
    if (file.length() > maxBytes) return emptyList()
    val results = ArrayList<TextMatch>()
    var line = 0
    file.bufferedReader(Charsets.UTF_8).useLines { lines ->
        for (raw in lines) {
            line++
            if (results.size >= limit) break
            if (raw.contains(query, ignoreCase = true)) results += TextMatch(file, line, raw.take(300).trimEnd())
        }
    }
    return results
}

/** Hex dump of up to [maxBytes] bytes, 16 per row with an ASCII gutter. */
fun hexDump(bytes: ByteArray): String = buildString {
    var offset = 0
    while (offset < bytes.size) {
        val end = minOf(offset + 16, bytes.size)
        append(offset.toString(16).padStart(8, '0')).append("  ")
        for (i in offset until end) {
            append((bytes[i].toInt() and 0xFF).toString(16).padStart(2, '0')).append(' ')
            if (i - offset == 7) append(' ')
        }
        for (i in end until offset + 16) { append("   "); if (i - offset == 7) append(' ') }
        append(" |")
        for (i in offset until end) {
            val b = bytes[i].toInt() and 0xFF
            append(if (b in 32..126) b.toChar() else '.')
        }
        append('|')
        if (end < bytes.size) append('\n')
        offset = end
    }
}

/** Why a file appears in a finder. */
enum class Finder(val title: String, val description: String) {
    Empty("Empty folders", "Folders that contain no files at all"),
    Old("Old files", "Not modified in the last 2 years"),
    Large("Large files", "Larger than 100 MB")
}

/**
 * Run a finder over a scanned file list. Pure so the rules stay testable.
 * [now] is injected for deterministic tests.
 */
fun findFiles(entries: List<Node>, finder: Finder, now: Long = System.currentTimeMillis()): List<Node> {
    val twoYears = 730L * 24 * 60 * 60 * 1000
    return when (finder) {
        Finder.Empty -> {
            // A folder is "empty" when no other entry lives beneath it.
            val dirs = entries.filter { it.folder }.map { it.path }
            val files = entries.filterNot { it.folder }.map { it.path }
            dirs.filter { dir ->
                val prefix = dir.trimEnd('/')
                files.none { it.startsWith("$prefix/") } && dirs.none { it != dir && it.startsWith("$prefix/") }
            }.map { path -> entries.first { it.path == path } }
        }
        Finder.Old -> entries.filter { !it.folder && it.time > 0 && now - it.time > twoYears }
        Finder.Large -> entries.filter { !it.folder && it.bytes > 100L * 1024 * 1024 }
    }
}
