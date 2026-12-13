package com.agon.app.data

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract as Documents
import android.provider.DocumentsContract.Document as Doc
import java.io.File
import java.io.IOException
import java.util.UUID

internal fun ContentResolver.queryDocument(uri: Uri, columns: Array<String>): Cursor? =
    if (Build.VERSION.SDK_INT >= 26) query(uri, columns, Bundle.EMPTY, null)
    else query(uri, columns, null, null, null)

/** A document URI, not a filesystem path. Access is limited to the tree the user picked. */
data class DeviceFolder(val address: String, val name: String) : java.io.Serializable {
    val uri: Uri get() = Uri.parse(address)
    val tree: Uri get() = Documents.buildTreeDocumentUri(uri.authority!!, Documents.getTreeDocumentId(uri))
}

data class DeviceItem(val uri: Uri, val node: Node, val flags: Int, val videoMime:Boolean = false) {
    val folder get() = DeviceFolder(uri.toString(), node.name)
    val canRename get() = flags and Doc.FLAG_SUPPORTS_RENAME != 0
    val canDelete get() = flags and Doc.FLAG_SUPPORTS_DELETE != 0
    val canMove get() = flags and Doc.FLAG_SUPPORTS_MOVE != 0
}

class DeviceStorage(private val context: Context) {
    private val resolver get() = context.contentResolver
    private val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
    private val write = Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    private val columns = arrayOf(Doc.COLUMN_DOCUMENT_ID, Doc.COLUMN_DISPLAY_NAME, Doc.COLUMN_MIME_TYPE,
        Doc.COLUMN_SIZE, Doc.COLUMN_LAST_MODIFIED, Doc.COLUMN_FLAGS)

    private fun checkUri(uri: Uri) {
        if (uri.scheme != "content" || uri.authority == "${context.packageName}.files" || !Documents.isTreeUri(uri)) {
            throw IOException("Choose a device folder with Android’s folder picker.")
        }
    }
    fun root(tree: Uri): DeviceFolder {
        checkUri(tree)
        val id = Documents.getTreeDocumentId(tree)
        val doc = Documents.buildDocumentUriUsingTree(tree, id)
        val name = runCatching {
            resolver.queryDocument(doc, arrayOf(Doc.COLUMN_DISPLAY_NAME))?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull()
        return DeviceFolder(doc.toString(), name ?: id.substringAfterLast(':').substringAfterLast('/').ifBlank { "Device folder" })
    }
    fun connect(tree: Uri): DeviceFolder {
        checkUri(tree)
        try { resolver.takePersistableUriPermission(tree, read or write) }
        catch (_: SecurityException) { resolver.takePersistableUriPermission(tree, read) }
        return root(tree)
    }
    fun linked() = resolver.persistedUriPermissions.filter { it.isReadPermission && Documents.isTreeUri(it.uri) }
        .mapNotNull { runCatching { root(it.uri) }.getOrNull() }.sortedBy { it.name.lowercase() }
    fun forget(folder: DeviceFolder) {
        val permission = resolver.persistedUriPermissions.find { it.uri == folder.tree } ?: return
        resolver.releasePersistableUriPermission(permission.uri, if (permission.isWritePermission) read or write else read)
    }
    fun list(folder: DeviceFolder): List<DeviceItem> {
        val uri = folder.uri
        checkUri(uri)
        val childUri = Documents.buildChildDocumentsUriUsingTree(uri, Documents.getDocumentId(uri))
        val rows = ArrayList<DeviceItem>()
        val cursor = resolver.queryDocument(childUri, columns) ?: throw IOException("Folder unavailable. Check access or reconnect the folder.")
        cursor.use { c ->
            val idIndex = c.getColumnIndexOrThrow(Doc.COLUMN_DOCUMENT_ID)
            val nameIndex = c.getColumnIndexOrThrow(Doc.COLUMN_DISPLAY_NAME)
            val mimeIndex = c.getColumnIndexOrThrow(Doc.COLUMN_MIME_TYPE)
            val sizeIndex = c.getColumnIndex(Doc.COLUMN_SIZE)
            val dateIndex = c.getColumnIndex(Doc.COLUMN_LAST_MODIFIED)
            val flagsIndex = c.getColumnIndex(Doc.COLUMN_FLAGS)
            val seen = HashSet<String>()
            while (c.moveToNext()) {
                val id = c.getString(idIndex) ?: continue
                if (!seen.add(id)) continue
                val name = cleanName(c.getString(nameIndex) ?: id.substringAfterLast('/'))
                val isDir = c.getString(mimeIndex) == Doc.MIME_TYPE_DIR
                val docUri = Documents.buildDocumentUriUsingTree(uri, id)
                val bytes = if (sizeIndex < 0 || c.isNull(sizeIndex)) -1 else c.getLong(sizeIndex)
                val modified = if (dateIndex < 0) 0L else c.getLong(dateIndex)
                val node = Node("${Uri.encode(id)}/$name", isDir, bytes, modified, count = -1)
                rows.add(DeviceItem(docUri, node, if (flagsIndex < 0) 0 else c.getInt(flagsIndex), c.getString(mimeIndex)?.startsWith("video/")==true))
            }
        }
        return rows
    }
    fun createFolder(folder: DeviceFolder, name: String) {
        checkUri(folder.uri); require(isValidName(name))
        if (Documents.createDocument(resolver, folder.uri, Doc.MIME_TYPE_DIR, name) == null) throw IOException("The folder could not be created here.")
    }
    fun rename(item: DeviceItem, name: String) {
        checkUri(item.uri); require(item.canRename && isValidName(name))
        if (Documents.renameDocument(resolver, item.uri, name) == null) throw IOException("The file provider couldn’t rename this item.")
    }
    fun delete(item: DeviceItem) {
        checkUri(item.uri); require(item.canDelete)
        if (!Documents.deleteDocument(resolver, item.uri)) throw IOException("This item could not be deleted.")
    }

    fun move(items: List<DeviceItem>, source: DeviceFolder, target: DeviceFolder, work: Work) {
        checkUri(source.uri); checkUri(target.uri)
        if (source.uri.authority != target.uri.authority || items.any { !it.canMove }) {
            throw IOException("This provider can only move files within its own storage. Use Copy to instead.")
        }
        val destination = Documents.getDocumentId(target.uri)
        if (destination == Documents.getDocumentId(source.uri)) throw IOException("Choose a different folder.")
        val names = list(target).mapTo(hashSetOf()) { it.node.name.lowercase() }
        items.forEach { item ->
            checkUri(item.uri)
            if (item.node.folder && inside(destination, Documents.getDocumentId(item.uri))) throw IOException("Choose a folder outside the selection.")
            if (!names.add(item.node.name.lowercase())) throw IOException("${item.node.name} already exists there. Nothing was moved.")
        }
        items.forEach { item ->
            work.file(item.node.name)
            if (Documents.moveDocument(resolver, item.uri, source.uri, target.uri) == null) throw IOException("Could not move ${item.node.name}.")
        }
    }

    fun related(item: DeviceItem, siblings: List<DeviceItem>): List<DeviceItem> {
        if (item.node.type != Kind.Archive) return listOf(item)
        val name = item.node.name
        val ext = item.node.ext
        val base = Regex.escape(name.substringBeforeLast('.'))
        val rar = Regex("(.*)\\.part\\d+\\.rar", RegexOption.IGNORE_CASE).matchEntire(name)
        val expression = when {
            rar != null -> Regex.escape(rar.groupValues[1]) + "\\.part\\d+\\.rar"
            ext == "zip" || ext.matches(Regex("z\\d{2,3}")) -> "$base\\.(?:zip|z\\d{2,3})"
            ext == "rar" || ext.matches(Regex("r\\d{2,3}")) -> "$base\\.(?:rar|r\\d{2,3})"
            ext.toIntOrNull() != null -> "$base\\.\\d{3,5}"
            else -> return listOf(item)
        }
        val pattern = Regex(expression, RegexOption.IGNORE_CASE)
        return listOf(item) + siblings.filter { it.uri != item.uri && !it.node.folder && pattern.matches(it.node.name) }
    }

    fun copyTo(items: List<DeviceItem>, directory: File, work: Work): List<File> {
        val bytes = if (items.all { !it.node.folder && it.node.bytes >= 0 }) items.sumOf { it.node.bytes } else 0L
        work.start(bytes, directory.usableSpace - 16 * MIB)
        var count = 0
        fun copy(item: DeviceItem, to: File, depth: Int): File {
            if (++count > MAX_ITEMS || depth > 64) throw IOException("Too many files or folder levels.")
            checkUri(item.uri); work.file(item.node.name)
            if (item.node.name == directory.name && directory.name.startsWith(".zipvale-")) throw IOException("A folder can’t be copied inside itself.")
            val dest = to.unique(item.node.name)
            if (item.node.folder) {
                dest.ensureDir()
                list(item.folder).forEach { copy(it, dest, depth + 1) }
            } else {
                val input = resolver.openInputStream(item.uri) ?: throw IOException("Cannot read ${item.node.name}.")
                val bytesRead = input.use { stream -> dest.outputStream().use { work.copy(stream, it) } }
                if (item.node.bytes > 0 && bytesRead != item.node.bytes) throw IOException("Could not read all of ${item.node.name}.")
            }
            if (item.node.time>0L) dest.setLastModified(item.node.time)
            return dest
        }
        return items.map { copy(it, directory, 0) }
    }
    fun temporary(items: List<DeviceItem>, work: Work): List<File> {
        val dir = File(File(context.cacheDir, "previews"), UUID.randomUUID().toString()).ensureDir()
        try { return copyTo(items, dir, work) } catch (e: Exception) { dir.deleteRecursively(); throw e }
    }

    private fun unique(original: String, used: MutableSet<String>): String {
        val base = stem(original)
        val ext = original.removePrefix(base)
        var n = 2
        var name = original
        while (!used.add(name.lowercase())) name = "$base (${n++})$ext"
        return name
    }
    fun export(files: List<File>, target: DeviceFolder, work: Work, split: Boolean = false): List<DeviceFolder> {
        checkUri(target.uri)
        // Capture the source tree before creating documents, even if the user selected a nested destination.
        val children = mutableMapOf<File, List<File>>()
        fun measure(f: File): Long {
            work.tick()
            if (!f.isDirectory) return f.length()
            val entries = f.listFiles()?.toList() ?: throw IOException("Cannot read ${f.name}.")
            children[f] = entries
            return entries.sumOf(::measure)
        }
        work.start(files.sumOf(::measure))
        val present = list(target).mapTo(HashSet()) { it.node.name.lowercase() }
        if (split && files.size > 1 && files.any { it.name.lowercase() in present }) throw IOException("An archive with that name already exists here. Choose a new name so all parts stay together.")
        val created = mutableListOf<DeviceFolder>()
        fun save(file: File, parent: DeviceFolder, name: String, top: Boolean) {
            work.file(file.name)
            val type = if (file.isDirectory) Doc.MIME_TYPE_DIR else mime(name)
            val entry = Documents.createDocument(resolver, parent.uri, type, name) ?: throw IOException("Could not create $name here.")
            val item = DeviceFolder(entry.toString(), name)
            if (top) created.add(item)
            if (file.isDirectory) {
                val names = hashSetOf<String>()
                children.getValue(file).forEach { save(it, item, unique(it.name, names), false) }
            } else {
                val stream = resolver.openOutputStream(entry, "w") ?: throw IOException("Could not write $name.")
                val written=stream.use { out -> file.inputStream().use { work.copy(it, out) } }
                if(written!=file.length()) throw IOException("Incomplete write for ${file.name}.")
            }
            // Most providers choose their own timestamp. Propagate it when updates are supported.
            if (file.lastModified()>0) runCatching {
                resolver.update(entry, android.content.ContentValues().apply {put(Doc.COLUMN_LAST_MODIFIED,file.lastModified())},null,null)
            }
        }
        try {
            files.forEach { save(it, target, unique(it.name, present), true) }
            return created
        } catch (e: Exception) {
            // Roll back only documents this operation created, never existing files.
            created.asReversed().forEach { runCatching { Documents.deleteDocument(resolver, it.uri) } }
            throw e
        }
    }
}
