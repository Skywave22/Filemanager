package com.agon.app.viewmodel

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.agon.app.data.*
import java.io.File
import java.util.concurrent.atomic.AtomicLong

enum class Group(val title: String) {
    Files("Files"), Starred("Starred"), Recent("Recent files"), Search("Search"), Archives("Archives"), Images("Images"), Documents("Documents"), Audio("Audio"), Videos("Videos"), Large("Large files")
}
enum class Purpose(val title: String) {
    PackFiles("Select files"), Unpack("Select archive"), Add("Add to archive"), Verify("Test archive"), Convert("Convert archive"), Digest("File checksums"),
    Replace("Choose replacement"), Repair("Repair ZIP"), Batch("Batch compression");
    val needsArchive get() = this == Unpack || this == Verify || this == Convert || this == Repair
}
class VideoQueue(val clips:List<VideoItem>, start:Int) {
    var index by mutableStateOf(start)
    val item get()=clips[index]
    var mini by mutableStateOf(false)
    var fullscreen by mutableStateOf(false)
    var position=0L
    var autoplay=true
    var speed=1f
    var muted=false
    var loop=false
    /** Volume as a 0..1 fraction, so the vertical swipe gesture has something to persist. */
    var volume by mutableStateOf(1f)
    /** Remembered horizontal drag position while the user scrubs across the full width. */
    var scrubbing by mutableStateOf(false)
    /** Subtitles preference survives switching clips in the same session. */
    var captions by mutableStateOf(true)
}
private val ids = AtomicLong()
sealed class Page(val tab: Int = -1) {
    val id = ids.incrementAndGet()
    var selected by mutableStateOf(emptySet<String>())
    var query by mutableStateOf<String?>(null)
    fun toggle(path: String) { selected = if (path in selected) selected - path else selected + path }
    class Home : Page(0)
    class Local(val group: Group = Group.Files, val dir: String = "") : Page(when (group) { Group.Files -> 1; Group.Starred -> 2; else -> -1 }) {
        var filters by mutableStateOf(FileFilters())
        /**
         * Results from a tool rather than a directory scan (finder hits, content-search
         * matches). When set, the browser shows exactly these rows and skips the scan.
         */
        var results by mutableStateOf<List<Node>?>(null)
        var scopeNote by mutableStateOf<String?>(null)
        init { if (group == Group.Search) query = "" }
    }
    class Picker @JvmOverloads constructor(val purpose: Purpose, val archive: Contents? = null, start: String = "", val replacing:String?=null) : Page() { var dir by mutableStateOf(start) }
    class Device(val folder: DeviceFolder? = null) : Page(1) {
        var version by mutableStateOf(0)
    }
    class Contents(initial: Book, val place: DeviceFolder? = null) : Page() {
        var book by mutableStateOf(initial)
        var dir by mutableStateOf("")
    }
    class Viewer(val file: File, val memory: ByteArray? = null) : Page()
    class Activity : Page(3)   // rendered as the Tasks tab (title kept for saved state)
    class Tools : Page(4)
    class Analysis(val breakdown: Map<Kind, Pair<Int, Long>>,val withDevice: Boolean) : Page()
    class Duplicates(val groups: List<List<Node>>) : Page()
    class Settings : Page()
    class Packages : Page()
    class Notice(val name: String) : Page()
}

data class FileClipboard(val items:List<Node>,val cut:Boolean,val documents:List<DeviceItem> = emptyList(),val source:DeviceFolder?=null)

sealed interface Panel {
    data class Options(val files: List<Node>) : Panel
    data class Details(val node: Node) : Panel
    data class New(val dir: String) : Panel
    data object Storage : Panel
    data object Shortcuts : Panel
    data class Filter(val page: Page.Local? = null) : Panel
    data object Sort : Panel
    data class DeviceOptions(val page: Page.Device, val items: List<DeviceItem>, val siblings: List<DeviceItem>) : Panel {
        val item get() = items.first()
        val label get() = items.singleOrNull()?.node?.name ?: itemCount(items.size)
    }
    data class PackFiles(val sources: List<File>, val dir: String, val place: DeviceFolder? = null, val from: Book? = null) : Panel
    data class Hashes(val name:String, val sha:String, val crc:String) : Panel
    data class Unpack(
        val book: Book, val keys: Set<String>, val dir: String, val place: DeviceFolder? = null,
        val options: ExtractOptions = ExtractOptions(conflict = Conflict.KeepBoth)
    ) : Panel
    data class ArchiveOptions(val page: Page.Contents) : Panel
    data class EntryOptions(val page:Page.Contents, val paths:Set<String>) : Panel
    data class MoveEntries(val page:Page.Contents, val paths:Set<String>) : Panel
    data class Comment(val page:Page.Contents) : Panel
    data class Target(val title: String, val start: String, val choose: (String) -> Unit) : Panel
    data class Choice(val title: String, val list: List<String>, val index: Int, val pick: (Int) -> Unit) : Panel
    data class Ask(val title: String, val initial: String, val label: String, val onSave: (String) -> Unit) : Panel
    class Editor(val dir: String, val name: String = "", val content: String = "", val modified: Long = 0L) : Panel {
        var draftName by mutableStateOf(name)
        var draftText by mutableStateOf(content)
        var error by mutableStateOf<String?>(null)
        val changed get() = draftName != name || draftText != content
    }
    data class Confirm(val title: String, val description: String, val action: String, val danger: Boolean = false, val yes: () -> Unit) : Panel
    data class Info(val title: String, val message: String, val success: Boolean = false) : Panel
    data class Password(val message: String, val use: (String) -> Unit, val archive: String = "") : Panel
    /** Free-text pattern editor: wildcards, commas, no file-name validation. */
    data class Patterns(val title: String, val description: String, val initial: String, val onSave: (String) -> Unit) : Panel
    /** Hex dump of the head of a file. [size] is the whole file length, [dump] is the shown bytes. */
    data class Hex(val name: String, val size: Long, val dump: String) : Panel
    /** Batch rename with a live preview of the first few resulting names. */
    data class Rename(val nodes: List<Node>) : Panel
}
sealed interface Call {
    data class Message(val text: String) : Call
    data class Pick(val downloads: Boolean = false) : Call
    data class Save(val name: String) : Call
    data object Tree : Call
    data object StorageAccess : Call
    data object LinkFolder : Call
    data object ReadVideos : Call
    data object OpenVideos : Call
    data object OpenAudio : Call
    data class Send(val files: List<File>, val view: Boolean, val documents: List<DeviceItem> = emptyList()) : Call
}
