package com.agon.app.data

import android.webkit.MimeTypeMap
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.serialization.Serializable

const val MIB = 1048576L
const val MAX_ITEMS = 100000
// App-private keys are relative. This namespace never contains raw absolute paths.
const val INTERNAL = "/Internal storage"
fun onPhone(path: String) = inside(path, INTERNAL)
fun location(path: String) = if (onPhone(path)) path.drop(1) else join("Zipvale files", path).trimEnd('/')
fun isHidden(path: String) = path.startsWith('.') || "/." in path
val themes = listOf("System", "Light", "Dark")
val sorts = listOf("Name", "Date modified", "Size", "File type")
// Keep the three original preference IDs stable across upgrades.
const val STORE = 3
val levels = listOf("Fast", "Normal", "Maximum", "Store")
val levelOrder = listOf(STORE, 0, 1, 2)
val shortcuts = listOf("Downloads", "Archives", "Images", "Documents", "Audio", "Videos", "Apps", "Large files")
val categoryOrder = listOf(1, 5, 2, 4, 0, 3, 6, 7)

@Serializable
data class Event(val action: String, val name: String, val path: String?, val time: Long = System.currentTimeMillis())

@Serializable
data class Preferences(
    val theme: Int = 2, val sort: Int = 0, val descending: Boolean = false, val foldersFirst: Boolean = true,
    val grid: Boolean = false, val hidden: Boolean = false, val format: Int = 0, val level: Int = 1,
    val quick: List<Int> = categoryOrder.take(4), val stars: Set<String> = emptySet(),
    val recent: List<String> = emptyList(), val log: List<Event> = emptyList(),
    // Extraction defaults. conflict stores a Conflict ordinal for forward compatibility.
    val conflict: Int = Conflict.KeepBoth.ordinal,
    val flatten: Boolean = false,
    val newFolder: Boolean = true,
    val deleteAfter: Boolean = false,
    /** Default wildcard exclusions applied when creating archives ("*.tmp, .DS_Store"). */
    val exclude: String = ""
) {
    val extractOptions get() = ExtractOptions(
        conflict = Conflict.entries.getOrNull(conflict) ?: Conflict.KeepBoth,
        flatten = flatten,
        deleteSource = deleteAfter
    )
    fun validated() = copy(
        theme = theme.takeIf { it in themes.indices } ?: 2,
        sort = sort.takeIf { it in sorts.indices } ?: 0,
        level = level.takeIf { it in levels.indices } ?: 1,
        format = format.takeIf { Pack.entries.getOrNull(it)?.raw == false } ?: 0,
        conflict = conflict.takeIf { it in Conflict.entries.indices } ?: Conflict.KeepBoth.ordinal,
        quick = (quick.filter { it in shortcuts.indices } + shortcuts.indices).distinct().take(4)
    )
}

// Search filters belong to a search screen, not to persistent file browser preferences.
data class FileFilters(val type: Kind? = null, val size: Int = 0, val days: Int = 0) {
    val active get() = type != null || size != 0 || days != 0
    fun accepts(node: Node, now: Long): Boolean {
        if (type != null && node.type != type) return false
        if (days > 0 && (node.time <= 0 || node.time < now - days * 86_400_000L)) return false
        if (size != 0 && (node.folder || node.bytes < 0)) return false
        return when (size) {
            1 -> node.bytes < MIB
            2 -> node.bytes in MIB until 100 * MIB
            3 -> node.bytes >= 100 * MIB
            else -> true
        }
    }
}

enum class Pack(val ext: String, val raw: Boolean = false) {
    Zip("zip"), Seven("7z"), Tar("tar"), TarGz("tar.gz"), TarXz("tar.xz"), TarBz("tar.bz2"), TarZst("tar.zst"), TarLz4("tar.lz4"),
    Gz("gz", true), Xz("xz", true), Bz("bz2", true), Zst("zst", true), Lz4("lz4", true);
    val label get() = when (this) { Gz -> "GZIP"; Bz -> "BZIP2"; Zst -> "ZSTD"; else -> ext.uppercase() }
    val multi get() = this == Zip || this == Seven
    companion object {
        fun from(name: String): Pack? {
            val n = name.lowercase()
            return entries.firstOrNull { n.endsWith(".${it.ext}") } ?: when (n.substringAfterLast('.')) {
                "tgz" -> TarGz; "txz" -> TarXz; "tbz", "tbz2" -> TarBz; "tzst" -> TarZst; "mtz" -> Zip; else -> null
            }
        }
    }
}

enum class Kind { Folder, Archive, Image, Document, Audio, Video, Other }
val zipTypes = setOf("zip", "jar", "apk", "apks", "xapk", "mtz", "aab", "cbz", "obb", "epub", "ipa", "war")
val archiveTypes = zipTypes + "7z rar tar gz gzip tgz bz bz2 bzip2 tbz tbz2 xz txz lzma lz lzip lz4 z zst zstd tzst iso cab xar lha lzh cpio ar deb rpm zipx cbr warc 001".split(' ')
val textTypes = "txt md log ini csv tsv json kt java html htm css js xml yaml yml sql py toml srt vtt properties conf svg".split(' ').toSet()
val streamTypes = setOf("gz", "xz", "bz2", "bz", "bzip2", "lz4", "zst", "zstd", "gzip", "z", "lz", "lzip", "lzma")
private val imageTypes = setOf("png", "jpg", "jpeg", "webp", "bmp", "gif", "heic", "heif", "avif")
private val docTypes = textTypes + setOf("pdf", "doc", "docx", "xlsx", "xls", "pptx", "ppt", "rtf", "odt", "ods")
private val audioTypes = "mp3 wav aac opus ogg oga flac amr m4a m4b mka alac aiff aif wma mid midi ac3 eac3 dts aacp".split(' ').toSet()
private val videoTypes = ("mp4 mkv webm mov avi m4v 3gp 3gpp 3g2 3gpp2 mp4v mpg mpeg mpe m2v m1v mpv vob ts mts m2ts m2t " +
    "flv f4v ogv divx xvid wmv asf mxf rm rmvb qt mk3d m4s trp hevc h264 h265 av1 y4m dv mpegts amv mod tod").split(' ').toSet()
val splitExt = Regex("(?:[rz]\\d{2,3}|\\d{3,5})", RegexOption.IGNORE_CASE)
fun extension(name: String) = name.substringAfterLast('.', "").lowercase()
fun archiveName(name: String) = extension(name) in archiveTypes || extension(name).matches(splitExt)
fun stem(name: String): String {
    val first = if (name.contains('.') && name.substringBeforeLast('.').isNotBlank()) name.substringBeforeLast('.') else name
    return when {
        first.endsWith(".tar", true) -> first.dropLast(4)
        extension(name).matches(splitExt) && (first.endsWith(".7z", true) || first.endsWith(".zip", true)) -> first.substringBeforeLast('.')
        else -> first
    }.ifBlank { "Archive" }
}
fun join(parent: String, name: String) = if (parent.isEmpty()) name else "$parent/$name"
fun above(path: String) = path.substringBeforeLast('/', "")
fun inside(path: String, root: String) = path == root || path.startsWith("$root/")
fun isValidName(n: String) = n.isNotBlank() && n != "." && n != ".." && n.none { it == '/' || it == '\\' || it.isISOControl() } && n.toByteArray().size <= 230
fun cleanName(input: String): String {
    val bounded = if (input.length <= 225) input else input.take(193) + input.takeLast(32)
    var n = bounded.map { if (it == '/' || it == '\\' || it.isISOControl()) '_' else it }.joinToString("").trim()
    if (n == "." || n == ".." || n.isBlank()) n = "File"
    while (n.toByteArray().size > 222) n = n.removeRange(n.length / 2, n.length / 2 + 1)
    return n
}
fun File.unique(name: String): File {
    val base = stem(name)
    val ext = name.removePrefix(base)
    var next = File(this, name)
    var i = 2
    while (next.exists()) next = File(this, "$base (${i++})$ext")
    return next
}
fun File.checkedChild(path: String): File {
    val result = File(this, path)
    if (path.isEmpty()) return this
    if (!result.canonicalPath.startsWith(canonicalPath + File.separator)) throw IOException("Invalid path. No files were changed.")
    return result
}
fun File.ensureDir(): File {
    if (!isDirectory && !mkdirs()) throw IOException("Could not create the folder. Check your free space.")
    return this
}
fun mime(name: String) = when (val ext = extension(name)) {
    "7z" -> "application/x-7z-compressed"; "rar" -> "application/vnd.rar"; "zip" -> "application/zip"; "apk" -> "application/vnd.android.package-archive"
    "gz" -> "application/gzip"; "tar" -> "application/x-tar"; "csv" -> "text/csv"; "json" -> "application/json"
    else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: when(ext) {
        in videoTypes -> "video/*"
        in audioTypes -> "audio/*"
        in textTypes -> "text/plain"
        else -> "application/octet-stream"
    }
}
fun kind(name: String, folder: Boolean = false): Kind {
    if (folder) return Kind.Folder
    return when (val ext = extension(name)) {
        in imageTypes -> Kind.Image; in docTypes -> Kind.Document; in audioTypes -> Kind.Audio; in videoTypes -> Kind.Video
        in archiveTypes -> Kind.Archive; else -> if (ext.matches(splitExt)) Kind.Archive else Kind.Other
    }
}

data class ZipInfo(val packed:Long, val method:String, val crc:Long?, val encryption:String?, val comment:String?)
data class Node @JvmOverloads constructor(val path: String, val folder: Boolean, val bytes: Long, val time: Long = 0L, val locked: Boolean = false, val count: Int = 0, val zipInfo:ZipInfo?=null) {
    val name get() = path.substringAfterLast('/')
    val parent get() = above(path)
    val ext get() = extension(name)
    val type get() = kind(name, folder)
    val typeName get() = when (type) {
        Kind.Folder -> "Folder"; Kind.Archive -> when (ext) { "apk" -> "Android package"; "7z" -> "7Z archive"; else -> "${Pack.from(name)?.label ?: ext.uppercase()} archive" }
        Kind.Image -> "${ext.uppercase()} image"; Kind.Document -> if (ext in textTypes) "Text document" else "${ext.uppercase()} document"
        Kind.Audio -> "Audio"; Kind.Video -> "${ext.uppercase()} video"; Kind.Other -> if (ext.isBlank()) "File" else "${ext.uppercase()} file"
    }
    val summary get() = when {
        folder && count >= 0 -> itemCount(count)
        folder && time > 0 -> dateText(time)
        folder || bytes < 0 -> typeName
        else -> "$typeName  •  ${sizeText(bytes)}"
    }
}
fun itemCount(n: Int) = "$n ${if (n == 1) "item" else "items"}"
fun fileCount(n: Int) = "$n ${if (n == 1) "file" else "files"}"
fun decimal(n: Double): String = String.format(Locale.US, "%.1f", n).removeSuffix(".0")
fun sizeText(bytes: Long): String = when {
    bytes < 0 -> "Unknown size"; bytes < 1024 -> "$bytes B"; bytes < MIB -> "${decimal(bytes / 1024.0)} KB"
    bytes < 1024 * MIB -> "${decimal(bytes.toDouble() / MIB)} MB"; bytes < 1024 * 1024 * MIB -> "${decimal(bytes.toDouble() / (1024 * MIB))} GB"
    else -> "${decimal(bytes.toDouble() / (1024 * 1024 * MIB))} TB"
}
fun dateText(millis: Long) = if (millis <= 0) "Unknown" else SimpleDateFormat("MMM d, yyyy  ·  h:mm a", Locale.getDefault()).format(Date(millis))
fun List<Node>.order(prefs: Preferences): List<Node> {
    var cmp = when (prefs.sort) {
        1 -> compareBy<Node> { it.time }; 2 -> compareBy { it.bytes }; 3 -> compareBy { it.ext }; else -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }
    }
    if (prefs.descending) cmp = cmp.reversed()
    if (prefs.foldersFirst) cmp = compareByDescending<Node> { it.folder }.then(cmp)
    return sortedWith(cmp.thenBy { it.name.lowercase() })
}

fun catalog(items: List<Node>, maxEntries: Int = MAX_ITEMS): List<Node> {
    val index = linkedMapOf<String, Node>()
    for (entry in items) {
        var dir = entry.parent
        while (dir.isNotEmpty() && dir !in index) {
            index[dir] = Node(dir, true, 0, entry.time)
            dir = above(dir)
        }
        val old = index[entry.path]
        if (old != null && (!old.folder || !entry.folder)) throw IOException("This archive contains duplicate or conflicting paths.")
        index[entry.path] = entry
        if (index.size > maxEntries) throw IOException("Too many entries for this device.")
    }
    val sizes = HashMap<String, Long>()
    val counts = HashMap<String, Int>()
    index.values.forEach { e ->
        counts[e.parent] = (counts[e.parent] ?: 0) + 1
        if (!e.folder) {
            var dir = e.parent
            while (dir.isNotEmpty()) {
                if (index[dir]?.folder != true) throw IOException("A folder name conflicts with a file.")
                sizes[dir] = (sizes[dir] ?: 0L) + e.bytes.coerceAtLeast(0)
                dir = above(dir)
            }
        }
    }
    return index.values.map { if (it.folder) it.copy(bytes = sizes[it.path] ?: 0, count = counts[it.path] ?: 0) else it }
}

data class Volume(val total: Long = 0, val free: Long = 0) {
    val used get() = (total - free).coerceAtLeast(0)
    val ratio get() = if (total > 0) (used.toFloat() / total).coerceIn(0f,1f) else 0f
}

data class Tick(val detail: String, val done: Long, val total: Long)
class Work(private val check: () -> Unit = {}, private val report: (Tick) -> Unit = {}) {
    private var name = ""
    private var last = 0L
    private var total = 0L
    private var done = 0L
    private var max = Long.MAX_VALUE
    private val bytes by lazy(LazyThreadSafetyMode.NONE) { ByteArray(65536) }
    fun start(bytes: Long = 0, limit: Long = Long.MAX_VALUE) {
        total = bytes; done = 0; max = limit; last = 0
        if (bytes < 0 || bytes > max) throw IOException("Not enough space. Free some storage and try again.")
        tick()
    }
    fun file(n: String) { name = n; tick() }
    fun tick(bytes: Int = 0) {
        check()
        done += bytes
        if (done > max) throw IOException("Not enough available space for these files.")
        val now = System.nanoTime()
        if (last == 0L || now - last > 80000000L) { last = now; report(Tick(name, done, total)) }
    }
    fun copy(input: InputStream, output: OutputStream) = transfer(input::read) { data, n -> output.write(data, 0, n) }
    fun transfer(read: (ByteArray) -> Int, write: (ByteArray, Int) -> Unit): Long {
        var count = 0L
        while (true) {
            val n = read(bytes)
            if (n <= 0) break
            tick(n); write(bytes, n); count += n
        }
        return count
    }
}
