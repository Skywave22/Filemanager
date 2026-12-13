package com.agon.app.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.DocumentsContract
import net.lingala.zip4j.ZipFile
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

data class Snapshot(val entries: List<Node>, val volume: Volume, val phoneFiles: List<Node> = emptyList(),
                    val fileCount: Int = entries.count { !it.folder })
data class EntryChange(val move:Set<String> = emptySet(), val destination:String = "", val replace:Pair<String,File>?=null, val overwrite:Boolean=false)

data class AppBackup(val label: String, val id: String, val files: List<File>) {
    val bytes = files.sumOf { it.length() }
}

class Library(private val context: Context) {
    val root = File(context.filesDir, "Library")
    private val temp = File(context.filesDir, "staging")
    private val previews = File(context.cacheDir, "previews")
    val engine = ArchiveEngine(temp, Build.VERSION.SDK_INT >= 26)
    val device = DeviceStorage(context)
    private val resolver get() = context.contentResolver
    @Suppress("DEPRECATION")
    private val primary: File? = runCatching { Environment.getExternalStorageDirectory() }.getOrNull()
    private val phone get() = primary ?: throw IOException("Internal storage is not mounted.")
    fun hasAccess() = primary != null && runCatching {
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager(phone)
        else context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)
    private fun shared(f: File) = primary != null && inside(f.absolutePath, phone.absolutePath)
    fun file(path: String): File = when {
        onPhone(path) -> File(phone, path.removePrefix(INTERNAL).trimStart('/'))
        else -> File(root, path)
    }
    fun key(f: File): String {
        val path = f.absolutePath
        if (shared(f)) return INTERNAL + path.removePrefix(phone.absolutePath)
        if (path == root.absolutePath) return ""
        require(path.startsWith(root.absolutePath + "/")) { "File is outside the library." }
        return path.substring(root.absolutePath.length + 1)
    }
    fun local(f: File) = f.absolutePath.startsWith(root.absolutePath + "/") || (shared(f) && f != phone)
    private val reserved = listOf("data", "obb", "sandbox").map { "${INTERNAL.lowercase()}/android/$it" }
    private fun blocked(path: String): Boolean {
        if (!path.startsWith("$INTERNAL/Android/", true)) return false
        val lower = path.lowercase()
        return reserved.any { inside(lower, it) }
    }
    private fun resolve(path: String, accessChecked: Boolean = false): File {
        if (!onPhone(path)) return root.checkedChild(path)
        if (!accessChecked && !hasAccess()) throw IOException("Allow file access or link this folder first.")
        if (blocked(path)) throw IOException("Android protects this app folder.")
        return phone.checkedChild(path.removePrefix(INTERNAL).trimStart('/'))
    }
    private fun entry(path: String): File {
        if (path.isEmpty() || path == INTERNAL || path.equals("$INTERNAL/Android",true)) throw IOException("Choose a file or subfolder instead of a storage or system root.")
        return resolve(path).also { if (!it.exists()) throw IOException("${it.name} is no longer available.") }
    }
    private fun dir(path: String) = resolve(path).also { if (!it.isDirectory) throw IOException("Destination folder unavailable.") }
    private fun notifyPhone(files: List<File>) {
        val paths = files.filter(::shared).map { it.path }
        if (paths.isNotEmpty()) runCatching { MediaScannerConnection.scanFile(context, paths.toTypedArray(), null, null) }
    }
    // Stage writes on the destination volume: renaming an internal temp file across mounts fails.
    private inline fun <T> staging(target: String = "", block: (File) -> T): T {
        val parent = if (onPhone(target)) dir(target) else temp.ensureDir()
        val stage = File(parent, ".zipvale-${UUID.randomUUID()}")
        if (!stage.mkdir()) throw IOException("Cannot write here. Choose a writable folder with enough free space.")
        try { return block(stage) } finally { stage.deleteRecursively() }
    }
    private fun move(from: File, to: File): File {
        if (to.exists() || !from.renameTo(to)) throw IOException("Could not save ${to.name}. Try a different name.")
        return to
    }
    private fun publish(files: List<File>, folder: File, exact: Boolean = false): List<File> {
        val done = mutableListOf<Pair<File, File>>()
        try {
            files.forEach { from ->
                val target = if (exact) File(folder, from.name) else folder.unique(from.name)
                move(from, target); done += from to target
            }
        } catch (e: Exception) {
            done.asReversed().forEach { (from, target) -> target.renameTo(from) }; throw e
        }
        notifyPhone(done.flatMap { listOf(it.first, it.second) })
        return done.map { it.second }
    }
    fun clearPreviews(active: List<File>, before: Long = Long.MAX_VALUE): Long {
        var recovered = 0L
        previews.listFiles().orEmpty().forEach { directory ->
            if (directory.lastModified() < before && active.none { it.path.startsWith(directory.path + File.separator) }) {
                val size = directory.walkTopDown().filter(File::isFile).sumOf { it.length() }
                if (directory.deleteRecursively()) recovered += size
            }
        }
        return recovered
    }
    fun setup() {
        temp.deleteRecursively(); previews.deleteRecursively()
        val migrated = File(context.filesDir, ".library-v2")
        if (root.isDirectory && !migrated.exists()) removeLegacyContent()
        root.ensureDir()
        migrated.createNewFile()
    }
    // Upgrade only: match the original private path AND every byte of the old bundled files.
    // Never remove edited, renamed, imported or shared-storage files.
    private fun removeLegacyContent() {
        val originals = mapOf(
            315015L to "756f0ddf2924134ba06b5228f5fe3d08607ac51a00a1ea9ee2a9762073be77b6",
            1358300L to "160e2b4723e30a96a43f64c83bb86fb1af129ca4e656f52f8128ca0714785504",
            133672L to "5aae43114faff8e0d4aa084adc7ef9b5de5a3cddaee029da1352a2048704ca79",
            682660L to "c314dd9b15b3d3941d37b49f6d83f2defddccc33abb997e98a415f6904dd0021",
            572L to "9d5c93cddbcb935ade022670f8c7efcaddd5aad07f1cd31d6539ec242692c4ba",
            465L to "96defbd485c41bb5f93b7f5c5290dc6e79fea934191922d4856377af1542011e",
            156L to "ea4cdabfa80d41003553596c379b52fa4e54e7e09e8a1298efc7b1a28a875389",
            78L to "13fb87452ab907263cc4e9eab7d89735fcfa1d7def9e3f26fda7c4349adbd7cd"
        )
        root.walkTopDown().maxDepth(2).filter { it.isFile }.forEach { f ->
            val expected = originals[f.length()] ?: return@forEach
            val digest = MessageDigest.getInstance("SHA-256")
            digest.update((key(f) + "\u0000").toByteArray())
            val hash = digest.digest(f.readBytes()).joinToString("") { "%02x".format(it) }
            if (hash == expected && f.delete() && f.parentFile != root) f.parentFile?.delete()
        }
    }
    fun node(f: File): Node {
        val folder = f.isDirectory
        return Node(key(f), folder, if (folder) -1 else f.length(), f.lastModified(), count = -1)
    }
    private fun recentOnPhone(): List<Node> {
        if (!hasAccess()) return emptyList()
        val files = mutableListOf<Node>()
        runCatching {
            resolver.query(MediaStore.Files.getContentUri("external"), arrayOf(MediaStore.MediaColumns.DATA), null, null,
                "${MediaStore.MediaColumns.DATE_MODIFIED} DESC")?.use { c ->
                while (files.size < 120 && c.moveToNext()) {
                    val f = File(c.getString(0) ?: continue)
                    if (shared(f) && !blocked(key(f)) && f.isFile && f.canRead()) files.add(node(f))
                }
            }
        }
        return files
    }
    fun byKeys(keys: Collection<String>): List<Node> {
        if (!hasAccess()) return emptyList()
        return keys.filter(::onPhone).mapNotNull { path ->
            runCatching { resolve(path, true).takeIf { it.exists() && it.canRead() }?.let(::node) }.getOrNull()
        }
    }
    fun snapshot(recent: List<String> = emptyList()): Snapshot {
        val disk = StatFs(if (hasAccess() && phone.isDirectory) phone.absolutePath else root.absolutePath)
        val files = root.walkTopDown().drop(1).map(::node).toList()
        val phoneFiles = (byKeys(recent) + recentOnPhone()).distinctBy { it.path }
        return Snapshot(catalog(files, Int.MAX_VALUE), Volume(disk.totalBytes, disk.availableBytes), phoneFiles)
    }
    suspend fun browse(path: String, hidden: Boolean, recursive: Boolean, accept: (Node) -> Boolean): List<Node> {
        val base = dir(path)
        val pending = ArrayDeque<File>()
        val result = mutableListOf<Node>()
        val context = currentCoroutineContext()
        pending.add(base)
        while (pending.isNotEmpty()) {
            context.ensureActive()
            val folder = pending.removeFirst()
            val children = folder.listFiles() ?: if (folder == base) throw IOException("This folder is unavailable or access is restricted.") else continue
            for (child in children) {
                context.ensureActive()
                if ((!hidden && child.name.startsWith('.')) || child.name.startsWith(".zipvale-")) continue
                val item = node(child)
                if (blocked(item.path) || (!item.folder && !child.isFile)) continue
                if (accept(item)) result += item
                if (recursive && item.folder && child.canonicalPath == child.absolutePath) pending.add(child)
            }
        }
        return result
    }
    fun makeFolder(parent: String, name: String): File {
        require(isValidName(name)); val f = File(dir(parent), name)
        if (!f.mkdir()) throw IOException(if (f.exists()) "This name is already in use." else "Cannot create a folder here.")
        notifyPhone(listOf(f)); return f
    }
    @JvmOverloads
    fun saveText(parent: String, name: String, content: String, replace: Boolean, modified: Long = 0L): File = staging(parent) { stage ->
        require(isValidName(name)); val dest = File(dir(parent), name)
        val tempFile = File(stage, name).apply { writeText(content) }
        if (dest.exists() && !replace) throw IOException("A file with this name already exists. Choose another name.")
        if (replace && modified > 0 && dest.lastModified() != modified) throw IOException("This file changed outside the editor. Save a copy instead.")
        if (!tempFile.renameTo(dest)) throw IOException("Could not save this file.")
        notifyPhone(listOf(dest)); dest
    }
    fun rename(path: String, name: String): File {
        require(isValidName(name)); val f = entry(path)
        return if (name == f.name) f else move(f, File(f.parentFile, name)).also { notifyPhone(listOf(f, it)) }
    }
    @JvmOverloads
    fun delete(nodes: List<Node>, work: Work = Work()) {
        val sources = nodes.map { entry(it.path) }
        sources.forEach { file ->
            work.file(file.name)
            if (!file.deleteRecursively()) throw IOException("Could not remove all selected items. Check access to ${file.name}.")
            notifyPhone(listOf(file))
        }
    }
    fun transfer(nodes: List<Node>, dest: String, cut: Boolean, work: Work): List<File> {
        if (nodes.any { it.folder && inside(dest, it.path) }) throw IOException("A folder cannot be placed inside itself.")
        val folder = dir(dest)
        val files = nodes.map { entry(it.path) }
        if (cut && files.any { it.parentFile == folder }) throw IOException("Choose a different destination.")
        if (files.any { it.isDirectory && inside(folder.canonicalPath, it.canonicalPath) }) throw IOException("Choose a destination outside the selected folders.")
        if (cut && files.all { shared(it) == shared(folder) }) return publish(files, folder)
        return staging(dest) { stage ->
            val total = if (nodes.any { it.bytes < 0 }) 0L else nodes.sumOf { it.bytes }
            work.start(total, stage.usableSpace - 16 * MIB)
            val copied = if (cut) mutableListOf<Copied>() else null
            val copies = files.map { f -> stage.unique(f.name).also { copyTree(f, it, work, copied) } }
            work.tick()
            val result = publish(copies, folder)
            // Remove only the exact originals that reached the destination, children first.
            // A new file appearing mid-transfer must never be swept up by recursive deletion.
            copied?.forEach { saved ->
                val file = saved.file
                val changed = if (saved.folder) !file.isDirectory else !file.isFile || file.length()!=saved.length || file.lastModified()!=saved.time
                if (changed || !file.delete()) throw IOException("Copies saved, but ${file.name} changed or could not be removed. Check the original location.")
            }
            if (cut) notifyPhone(files)
            result
        }
    }
    private data class Copied(val file:File, val folder:Boolean, val length:Long, val time:Long)
    private fun copyTree(src: File, dst: File, work: Work, copied: MutableList<Copied>? = null) {
        work.file(src.name)
        val modified=src.lastModified()
        if (src.isDirectory) {
            if (shared(src) && (blocked(key(src)) || src.canonicalPath != src.absolutePath)) throw IOException("Cannot copy a protected or linked folder.")
            dst.ensureDir()
            val children = src.listFiles() ?: throw IOException("Cannot read ${src.name}.")
            children.forEach { copyTree(it, File(dst, it.name), work, copied) }
            copied?.add(Copied(src,true,0,modified))
        } else {
            val length = src.inputStream().use { input -> dst.outputStream().use { work.copy(input, it) } }
            if (length != src.length() || length != dst.length() || modified != src.lastModified()) throw IOException("Incomplete copy of ${src.name}.")
            copied?.add(Copied(src,false,length,modified))
        }
        dst.setLastModified(modified)
    }
    private fun checkUri(uri: Uri) {
        if (uri.scheme != "content" || uri.authority == "${context.packageName}.files") throw IOException("Choose a file in Android's document picker.")
    }
    private fun title(uri: Uri): String {
        val name = resolver.queryDocument(uri, arrayOf(OpenableColumns.DISPLAY_NAME))?.use {
            if (it.moveToFirst() && it.columnCount > 0) it.getString(0) else null
        }
        return cleanName(name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Imported file")
    }
    fun importFrom(uris: List<Uri>, tree: Boolean, parent: String, work: Work): List<File> = staging(parent) { stage ->
        require(uris.isNotEmpty() && uris.size <= MAX_ITEMS)
        work.start(limit = stage.usableSpace - 16 * MIB)
        val files = if (tree) {
            val items = uris.map { uri ->
                val location = device.root(uri)
                DeviceItem(location.uri, Node(cleanName(location.name), true, 0), 0)
            }
            device.copyTo(items, stage, work)
        } else uris.map { uri ->
            checkUri(uri)
            val dest = stage.unique(title(uri))
            work.file(dest.name)
            val input = resolver.openInputStream(uri) ?: throw IOException("Cannot read ${dest.name}.")
            input.use { source -> dest.outputStream().use { work.copy(source, it) } }
            runCatching {
                resolver.queryDocument(uri,arrayOf(DocumentsContract.Document.COLUMN_LAST_MODIFIED))?.use { c ->
                    if (c.moveToFirst() && c.columnCount>0 && c.getLong(0)>0) dest.setLastModified(c.getLong(0))
                }
            }
            dest
        }
        work.tick()
        publish(files, dir(parent))
    }
    fun export(files: List<File>, uri: Uri, tree: Boolean, work: Work) {
        checkUri(uri)
        if (tree) {
            device.export(files, device.root(uri), work, split = files.any { it.extension.matches(splitExt) })
        } else {
            val src = files.single()
            work.start(src.length()); work.file(src.name)
            val out = resolver.openOutputStream(uri, "wt") ?: throw IOException("Could not write ${src.name}.")
            out.use { sink -> src.inputStream().use { work.copy(it, sink) } }
        }
    }
    fun transferLinked(items: List<DeviceItem>, source: DeviceFolder, destination: Uri, cut: Boolean, work: Work) =
        transferLinked(items,source,device.root(destination),cut,work)
    fun transferLinked(items: List<DeviceItem>, source: DeviceFolder, folder:DeviceFolder, cut: Boolean, work: Work): DeviceFolder {
        if (cut) device.move(items, source, folder, work)
        else staging { stage ->
            val copies = device.copyTo(items, stage, work)
            device.export(copies, folder, work, split = copies.any { it.extension.matches(splitExt) })
        }
        return folder
    }
    @JvmOverloads
    fun importDevice(items: List<DeviceItem>, work: Work, target:String=""): List<File> = staging(target) { stage ->
        val files = device.copyTo(items, stage, work)
        work.tick(); publish(files, dir(target))
    }
    // Retain relative paths for selections spanning folders, without embedding absolute
    // device paths or inadvertently including unselected siblings.
    private fun baseFor(files:List<File>):File? {
        if (files.size<2 || !files.all(::local) || files.any { shared(it)!=shared(files.first()) }) return null
        var base=files.first().parentFile ?: return null
        for(file in files) {
            while(!file.path.startsWith(base.path+File.separator)) base=base.parentFile ?: return null
        }
        return base
    }
    fun compressOnDevice(files: List<File>, folder: DeviceFolder, job: PackJob, work: Work): String = staging { stage ->
        require(isValidName(job.name))
        val generated = if (job.separate) engine.writeBatch(files,stage,device.list(folder).map {it.node.name},job,work)
            else engine.write(files, File(stage, "${job.name}.${job.format.ext}"), job, work,baseFor(files))
        val saved=device.export(generated, folder, work, split = true)
        if(job.separate) "${files.size} archives" else saved.first().name
    }
    fun extractOnDevice(book: Book, selected: Set<String>, pass: String, folder: DeviceFolder, name: String?, work: Work): DeviceFolder = staging { stage ->
        require(name == null || isValidName(name))
        val destination = if (name == null) stage else File(stage, name).ensureDir()
        engine.unpack(book, selected, destination, pass, work)
        val written = device.export(stage.listFiles().orEmpty().toList(), folder, work)
        if (name == null) folder else written.single()
    }

    /** SAF extraction keeps existing documents: the export always writes unique names (KeepBoth). */
    @JvmOverloads
    fun extractOnDevice(
        book: Book, selected: Set<String>, pass: String, folder: DeviceFolder, name: String?,
        work: Work, options: ExtractOptions = ExtractOptions(conflict = Conflict.KeepBoth)
    ): Pair<DeviceFolder, ExtractReport> = staging { stage ->
        require(name == null || isValidName(name))
        val destination = if (name == null) stage else File(stage, name).ensureDir()
        val report = engine.unpack(book, selected, destination, pass, work, options)
        val written = device.export(stage.listFiles().orEmpty().toList(), folder, work)
        val result = if (name == null) folder else written.single()
        result to report
    }
    fun compress(files: List<File>, target: String, job: PackJob, work: Work): List<File> = staging(target) { stage ->
        require(isValidName(job.name)); val folder = dir(target)
        if (files.any { it.isDirectory && inside(stage.path, it.path) }) throw IOException("Save the archive outside the folders being compressed.")
        val desired = folder.unique("${job.name}.${job.format.ext}")
        val generated = if(job.separate) engine.writeBatch(files,stage,folder.list().orEmpty().toList(),job,work)
            else engine.write(files, File(stage, desired.name), job, work,baseFor(files))
        work.tick(); publish(generated, folder, true)
    }
    fun repairZip(source:File,work:Work):Pair<File,Int> = staging { stage ->
        if (!source.extension.equals("zip",true) || volumes(source).size!=1) throw IOException("Choose a single ZIP, not a multi-part archive.")
        val content=File(stage,"files").ensureDir()
        val count=ZipRecovery.recover(source,content,work)
        val parent=if(local(source)) above(key(source)) else ""
        val name=cleanName(stem(source.name)+" recovered")
        val result=staging(parent) { build ->
            val output=File(build,"$name.zip")
            engine.write(content.listFiles().orEmpty().toList(),output,PackJob(name,Pack.Zip),work)
            val checked=engine.inspect(output,"",false,work)
            if(checked.files.size!=count) throw IOException("Recovered file count does not match.")
            engine.unpack(checked,emptySet(),null,"",work)
            work.tick();publish(listOf(output),dir(parent)).single()
        }
        result to count
    }
    fun updateComment(book:Book,text:String,work:Work):Book {
        if (!book.editable || !book.zip || !local(book.source)) throw IOException("Only single writable ZIP archives support comment editing.")
        if (text.toByteArray().size>65535) throw IOException("ZIP comments are limited to 65,535 UTF-8 bytes.")
        book.checkUnchanged()
        return staging(above(key(book.source))) { stage ->
            val copy=File(stage,"archive.zip")
            work.start(book.packed,stage.usableSpace-16*MIB)
            copyTree(book.source,copy,work)
            ZipFile(copy).use { it.setComment(text) }
            val checked=engine.inspect(copy,book.password,true,work)
            if(checked.comment!=text || checked.nodes!=book.nodes) throw IOException("Could not safely update the comment. The ZIP is unchanged.")
            work.tick(); book.checkUnchanged()
            if(!copy.renameTo(book.source)) throw IOException("Could not update ${book.source.name}.")
            notifyPhone(listOf(book.source))
            Book(book.source,listOf(book.source),book.nodes,book.password,true,text)
        }
    }
    fun unpackMany(files:List<File>,target:String,password:String,work:Work):List<File> = staging(target) { stage ->
        val read=hashSetOf<File>()
        val results=mutableListOf<File>()
        for(file in files) {
            if(file in read) continue
            val book=engine.inspect(file,password,false,work)
            read.addAll(book.parts)
            val output=stage.unique(cleanName(stem(book.source.name))).ensureDir()
            engine.unpack(book,emptySet(),output,password,work)
            results+=output
        }
        work.tick()
        return@staging publish(results,dir(target))
    }

    /** Batch extraction with a shared policy; each archive gets its own folder. */
    fun unpackMany(
        files: List<File>, target: String, password: String, work: Work, options: ExtractOptions
    ): List<Pair<File, ExtractReport>> = staging(target) { stage ->
        val read = hashSetOf<File>()
        val results = mutableListOf<Pair<File, ExtractReport>>()
        for (file in files) {
            if (file in read) continue
            val book = engine.inspect(file, password, false, work)
            read.addAll(book.parts)
            val output = stage.unique(cleanName(stem(book.source.name))).ensureDir()
            results += output to engine.unpack(book, emptySet(), output, password, work, options)
        }
        work.tick()
        val published = publish(results.map { it.first }, dir(target))
        published.mapIndexed { i, folder -> folder to results[i].second }
    }
    fun repack(book: Book, password:String, target:String, place:DeviceFolder?, job:PackJob,work:Work):File? = staging { stage ->
        val folder=File(stage,"unpacked").ensureDir()
        engine.unpack(book,emptySet(),folder,password,work)
        val inputs=folder.listFiles()?.toList().orEmpty()
        if (inputs.isEmpty()) throw IOException("There is no content to convert.")
        if(place==null) compress(inputs,target,job,work).first()
        else {compressOnDevice(inputs,place,job,work); null}
    }
    /**
     * Extract into the library or onto shared storage with a full [ExtractOptions] policy.
     *
     * Output is assembled in a staging folder so cancellation cannot leave half-written
     * trees at the destination. The journal removes only files this operation created.
     */
    @JvmOverloads
    fun extract(
        book: Book, keys: Set<String>, password: String, target: String, name: String?,
        work: Work, options: ExtractOptions = ExtractOptions(conflict = Conflict.KeepBoth),
        asked: (String) -> Boolean = { false }
    ): Pair<File, ExtractReport> = staging(target) { stage ->
        val folder = dir(target)
        val extracted = File(stage, "extracted").ensureDir()
        val journal = ExtractJournal()
        val report = try {
            engine.unpack(book, keys, extracted, password, work, options, journal, asked)
        } catch (e: Throwable) {
            journal.rollback()
            throw e
        }
        work.tick()
        val result = if (name != null) {
            require(isValidName(name))
            // An existing folder is merged into, never silently replaced.
            val destination = File(folder, name)
            if (destination.exists()) {
                if (!destination.isDirectory) throw IOException("A file named $name already exists. Choose another folder name.")
                publishInto(extracted, destination)
                destination
            } else move(extracted, destination).also { notifyPhone(listOf(it)) }
        } else {
            publish(extracted.listFiles().orEmpty().toList(), folder)
            folder
        }
        val removed = if (options.deleteSource && report.skipped == 0) deleteArchiveQuietly(book) else false
        result to report.copy(deletedArchive = removed)
    }

    /** Merge staged files into an existing folder respecting the conflict policy already applied. */
    private fun publishInto(stage: File, folder: File): List<File> {
        val done = mutableListOf<File>()
        stage.listFiles().orEmpty().forEach { from ->
            val target = folder.unique(from.name)
            if (!from.renameTo(target)) throw IOException("Could not save ${target.name}.")
            done += target
        }
        notifyPhone(done)
        return done
    }

    /** Remove the source archive after a successful extraction. Never throws: extraction already succeeded. */
    private fun deleteArchiveQuietly(book: Book): Boolean = runCatching {
        if (!local(book.source)) return@runCatching false
        var removed = true
        book.parts.forEach { part -> if (part.exists() && !part.delete()) removed = false }
        if (removed) notifyPhone(book.parts)
        removed
    }.getOrDefault(false)
    fun preview(book: Book, node: Node, password: String, work: Work): Pair<File, ByteArray?> {
        val out = File(previews, UUID.randomUUID().toString())
        val file = out.checkedChild(node.path)
        if (node.bytes in 0..8 * MIB && (node.type == Kind.Image || node.ext in textTypes)) {
            return file to engine.readSmall(book, node, password, work)
        }
        try {
            engine.unpack(book, setOf(node.path), out.ensureDir(), password, work)
            return file to null
        } catch (e: Exception) { out.deleteRecursively(); throw e }
    }
    fun materialize(file: File, memory: ByteArray) {
        if (!file.canonicalPath.startsWith(previews.canonicalPath + File.separator)) throw IOException("Invalid preview location.")
        file.parentFile?.ensureDir()
        file.writeBytes(memory)
    }
    @JvmOverloads
    fun edit(book: Book, added: List<File>, removed: Set<String>, subdir: String, password: String, work: Work, rename:Pair<String,String>?=null, change: EntryChange=EntryChange()): Book = staging { stage ->
        if (!book.editable || !local(book.source)) throw IOException("This archive is read-only.")
        book.checkUnchanged()
        val format = Pack.from(book.source.name) ?: throw IOException("This format is read-only.")
        val content = File(stage, "contents").ensureDir()
        engine.unpack(book, emptySet(), content, password, work)
        removed.forEach { if (it.isNotEmpty() && !content.checkedChild(it).deleteRecursively()) throw IOException("Could not remove $it from the archive.") }
        if (rename!=null) {
            val (path,name)=rename
            require(path.isNotEmpty() && isValidName(name))
            val file=content.checkedChild(path)
            if(file.name!=name) move(file,File(file.parentFile,name))
        }
        if (change.move.isNotEmpty()) {
            val paths=change.move.filterNot {included(above(it),change.move)}
            if (paths.any { it.isEmpty() || inside(change.destination,it) }) throw IOException("A folder can’t move into itself.")
            val parent=content.checkedChild(change.destination).ensureDir()
            for (path in paths) {
                work.tick()
                val source=content.checkedChild(path)
                if(source.parentFile!=parent) move(source,File(parent,source.name))
            }
        }
        change.replace?.let { (path,replacement) ->
            val old=content.checkedChild(path)
            if(!old.isFile || !replacement.isFile || replacement==book.source) throw IOException("Choose a different file to replace this entry.")
            work.start(replacement.length())
            copyTree(replacement,old,work)
        }
        if (added.isNotEmpty()) {
            val parent = content.checkedChild(subdir).ensureDir()
            work.start()
            added.forEach { input ->
                val target=File(parent,input.name)
                if(change.overwrite && target.isFile && input.isFile) copyTree(input,target,work)
                else copyTree(input,parent.unique(input.name),work)
            }
        }
        val inputs = content.listFiles().orEmpty().toList()
        if (inputs.isEmpty() && format!=Pack.Zip) throw IOException("Keep at least one item in the archive.")
        val dest = File(stage, "rebuilt.${format.ext}")
        val key = if (book.locked && inputs.isNotEmpty()) password else ""
        val level=if (book.zip && book.files.isNotEmpty() && book.files.all {it.zipInfo?.method=="Store"}) STORE else 1
        engine.write(inputs, dest, PackJob("rebuilt", format, level, password=key, comment=book.comment), work)
        val checked = engine.inspect(dest, key, true, work)
        engine.unpack(checked, emptySet(), null, key, work)
        work.tick();book.checkUnchanged()
        if (shared(book.source)) {
            staging(above(key(book.source))) { adjacent ->
                val replacement = File(adjacent, book.source.name)
                work.start(dest.length()); copyTree(dest, replacement, work); work.tick()
                book.checkUnchanged()
                if (!replacement.renameTo(book.source)) throw IOException("Could not update the archive on this device.")
            }
            notifyPhone(listOf(book.source))
        } else if (!dest.renameTo(book.source)) throw IOException("Could not replace the original archive.")
        Book(book.source, listOf(book.source), checked.nodes, key, true, checked.comment)
    }
    @Suppress("DEPRECATION")
    fun apps(): List<AppBackup> {
        val pm = context.packageManager
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PackageManager.MATCH_ALL)
            .distinctBy { it.activityInfo.packageName }.mapNotNull { resolve ->
                val info = resolve.activityInfo.applicationInfo
                val files = (listOf(info.sourceDir) + info.splitSourceDirs.orEmpty()).map(::File)
                if (files.isEmpty() || files.any { !it.canRead() }) null else AppBackup(resolve.loadLabel(pm).toString(), info.packageName, files)
            }.sortedBy { it.label.lowercase() }
    }
}
