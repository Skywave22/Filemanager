package com.agon.app.data

import java.io.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import net.lingala.zip4j.model.ExtraDataRecord
import java.util.Date
import java.util.UUID
import java.util.zip.CRC32
import me.zhanghai.android.libarchive.Archive as Native
import me.zhanghai.android.libarchive.ArchiveEntry as Entry
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.io.outputstream.SplitOutputStream
import net.lingala.zip4j.io.outputstream.ZipOutputStream
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionLevel
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.AesVersion
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.sevenz.SevenZMethod
import org.apache.commons.compress.archivers.sevenz.SevenZMethodConfiguration
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.tukaani.xz.LZMA2Options

class Book @JvmOverloads constructor(val source: File, val parts: List<File>, val nodes: List<Node>, val password: String, val writable: Boolean, val comment:String = "") {
    val locked = nodes.any { it.locked } || (password.isNotEmpty() && source.extension.lowercase() !in zipTypes)
    val files = nodes.filterNot { it.folder }
    val modified = source.lastModified()
    val packed = parts.sumOf { it.length() }
    val unpacked = files.fold(0L) { total, entry ->
        val size = entry.bytes.coerceAtLeast(0)
        if (Long.MAX_VALUE-total<size) throw IOException("Invalid archive size.")
        total+size
    }
    val editable = writable && parts.size == 1 && Pack.from(source.name)?.raw == false && source.extension != "001"
    val zip get() = source.extension.equals("zip",true)
    fun checkUnchanged() {
        if (!source.isFile || source.lastModified()!=modified || (parts.size==1 && source.length()!=packed))
            throw IOException("The archive changed. Reopen it before editing.")
    }
    fun selected(keys: Set<String>) = files.filter { keys.isEmpty() || included(it.path, keys) }
}
fun included(path: String, keys: Set<String>): Boolean {
    var s = path
    while (s.isNotEmpty()) { if (s in keys) return true; s = above(s) }
    return false
}
data class PackJob @JvmOverloads constructor(
    val name: String, val format: Pack, val level: Int = 1, val password: String = "",
    val partMb: Int = 0, val comment: String = "", val separate: Boolean = false,
    /** Wildcard patterns whose matching paths are left out of the archive. */
    val exclude: List<String> = emptyList()
)
class NeedsPassword(message: String = "Enter the password for this archive.") : IOException(message)

private typealias Reader = (OutputStream) -> Long
private typealias Visit = (Node, Reader) -> Unit
private val discard = object : OutputStream() {
    override fun write(b: Int) = Unit
    override fun write(b: ByteArray, off: Int, len: Int) = Unit
}

// Archive names never become paths before validation. Only regular files and directories are created.
fun safeEntry(original: String): String {
    val path = original.replace('\\', '/')
    val segments = path.split('/').filter { it.isNotEmpty() && it != "." }
    if (path.startsWith('/') || path.getOrNull(1) == ':' || segments.size > 64 || path.length > 3000 ||
        segments.any { it == ".." || it.any(Char::isISOControl) || it.toByteArray().size > 255 }) {
        throw IOException("Unsafe entry path. Zipvale stopped before writing outside the destination.")
    }
    return segments.joinToString("/")
}

fun volumes(input: File): List<File> {
    val ext = input.extension.lowercase()
    val base = input.nameWithoutExtension
    val dir = input.parentFile ?: return listOf(input)
    fun matching(test: (File) -> Boolean) = dir.listFiles().orEmpty().filter { it.isFile && test(it) }
    if (ext.toIntOrNull() != null && ext.length >= 3) {
        val parts = matching { it.nameWithoutExtension == base && it.extension.length >= 3 && it.extension.toIntOrNull() != null }.sortedBy { it.extension.toInt() }
        if (parts.withIndex().any { it.index + 1 != it.value.extension.toInt() }) throw IOException("Select all volumes, starting with .001.")
        return parts
    }
    val rarMatch = Regex("(.*)\\.part(\\d+)\\.rar", RegexOption.IGNORE_CASE).matchEntire(input.name)
    if (rarMatch != null) {
        val re = Regex("${Regex.escape(rarMatch.groupValues[1])}\\.part(\\d+)\\.rar", RegexOption.IGNORE_CASE)
        return matching { re.matches(it.name) }.sortedBy { re.matchEntire(it.name)!!.groupValues[1].toIntOrNull() }
    }
    if (ext == "rar" || ext == "zip" || ext.matches(splitExt)) {
        val zip = ext.startsWith('z')
        val suffix = if (zip) "zip" else "rar"
        val re = Regex(if (zip) "z\\d{2,3}" else "r\\d{2,3}", RegexOption.IGNORE_CASE)
        val found = matching { it.nameWithoutExtension == base && (it.extension.equals(suffix, true) || re.matches(it.extension)) }
        val main = if (ext == suffix) input else found.firstOrNull { it.extension.equals(suffix, true) }
            ?: throw IOException("Include the .$suffix file with the other parts.")
        val extras = found.filter { re.matches(it.extension) }.sortedBy { it.extension.drop(1).toInt() }
        return listOf(main) + extras
    }
    return listOf(input)
}

class ArchiveEngine(private val scratch: File, private val modern: Boolean) {
    fun inspect(source: File, password: String, writable: Boolean, work: Work): Book {
        val parts = volumes(source)
        val result = ArrayList<Node>()
        work.start()
        var comment=""
        walk(parts, password, work, { comment=it }) { entry, _ -> result.add(entry) }
        // A wrong password on an encrypted 7z still yields entry names, but every entry
        // carries the AES coder. Reading a few bytes proves the key: a bad key throws
        // CorruptedInputException at read time. Without this check a wrong password
        // would look like a valid, empty archive.
        if (password.isNotEmpty() && source.extension.equals("7z", true) && result.any { it.locked }) {
            verifySevenPassword(source, password)
        }
        return Book(parts.first(), parts, catalog(result), password, writable, comment)
    }

    /** Read a few bytes of the first encrypted entry to prove the password is right. */
    private fun verifySevenPassword(file: File, password: String) {
        file.inputStream().use { input ->
            val builder = SevenZFile.builder().setSeekableByteChannel(input.channel).setMaxMemoryLimitKiB(65536)
            builder.setPassword(password.toCharArray())
            builder.get().use { archive ->
                while (true) {
                    val e = archive.nextEntry ?: return
                    val encrypted = e.contentMethods?.any { it.method == SevenZMethod.AES256SHA256 } == true
                    if (e.isDirectory || !encrypted) continue
                    val probe = ByteArray(1)
                    try {
                        archive.read(probe)
                    } catch (failure: IOException) {
                        throw NeedsPassword("Incorrect password. Please try again.")
                    }
                    return
                }
            }
        }
    }

    // Text and image previews don't need a persistent decrypted file.
    fun readSmall(book: Book, node: Node, password: String, work: Work): ByteArray {
        require(node.bytes in 0..8 * MIB)
        work.start(node.bytes, node.bytes)
        val output = ByteArrayOutputStream(node.bytes.toInt())
        var found = false
        walk(book.parts, password, work) { entry, read ->
            if (entry.path == node.path && !entry.folder) {
                if (entry.locked && password.isEmpty()) throw NeedsPassword()
                if (read(output) != node.bytes) throw IOException("Incomplete preview data.")
                found = true
            }
        }
        if (!found) throw IOException("The archive has changed. Reopen it and try again.")
        return output.toByteArray()
    }

    fun unpack(book: Book, keys: Set<String>, directory: File?, password: String, work: Work) {
        unpack(book, keys, directory, password, work, ExtractOptions(conflict = Conflict.KeepBoth))
    }

    /**
     * Extract with an explicit conflict policy and optional filters.
     *
     * @param asked resolves Ask conflicts: true overwrites, false keeps both. Called off the UI thread.
     * @param journal records every file written for safe rollback on cancel/failure
     * @return counters for the completion message
     */
    fun unpack(
        book: Book, keys: Set<String>, directory: File?, password: String, work: Work,
        options: ExtractOptions, journal: ExtractJournal? = null, asked: (String) -> Boolean = { false }
    ): ExtractReport {
        val chosen = book.selected(keys)
        val bytes = chosen.sumOf { it.bytes.coerceAtLeast(0) }
        val limit = directory?.let { (it.ensureDir().usableSpace - 16 * MIB).coerceAtLeast(0) } ?: Long.MAX_VALUE
        work.start(bytes, limit)
        if (directory != null) checkFreeSpace(directory, bytes)
        var matched = 0
        var written = 0
        var replaced = 0
        var kept = 0
        var skipped = 0
        val base = directory?.canonicalPath?.let { File(it) }
        val timestamps = mutableListOf<Pair<File,Long>>()
        walk(book.parts, password, work) { node, read ->
            if (keys.isNotEmpty() && !included(node.path, keys)) return@walk
            if (options.activeFilter && !options.accepts(node)) {
                if (!node.folder) matched++
                return@walk
            }
            if (node.folder) {
                val dir = base?.let { if (options.flatten) it else it.checkedChild(node.path) }
                if (dir != null) {
                    if (!dir.isDirectory) dir.ensureDir()
                    if (node.time > 0) timestamps += dir to node.time
                }
                return@walk
            }
            if (node.locked && password.isEmpty()) throw NeedsPassword()
            var dest: File? = when {
                base == null -> null
                options.flatten -> File(base, node.name)
                else -> base.checkedChild(node.path)
            }
            // Files are written immediately, so a later flatten collision is visible to exists().
            if (dest != null && dest.exists()) {
                val target = dest
                dest = when (options.conflict) {
                    Conflict.Overwrite -> { replaced++; target }
                    Conflict.NewerOnly -> if (node.time > 0 && target.lastModified() >= node.time) { skipped++; null } else { replaced++; target }
                    Conflict.Skip -> { skipped++; null }
                    Conflict.KeepBoth -> { kept++; uniqueIsolated(target.parentFile!!, target.name) }
                    Conflict.Ask -> if (asked(node.path)) { replaced++; target } else { kept++; uniqueIsolated(target.parentFile!!, target.name) }
                }
            }
            val target = dest
            if (target == null) {
                read(discard)
            } else {
                target.parentFile?.ensureDir()
                val name = node.name
                val expected = node.bytes
                target.withSiblingPart { part ->
                    val n = part.outputStream().buffered().use { read(it) }
                    if (expected >= 0 && n != expected) throw IOException("Incomplete data in $name. Check the archive and all its parts.")
                    journal?.record(part)
                    if (target.isDirectory && !target.deleteRecursively()) throw IOException("Could not replace ${target.name}.")
                    if (!part.renameTo(target)) throw IOException("Could not save $name.")
                    journal?.record(target)
                }
                if (node.time > 0) target.setLastModified(node.time)
                written++
            }
            matched++
        }
        if (matched < chosen.size - skipped) throw IOException("The archive changed. Reopen it and try again.")
        // Creating a child changes its parent's mtime. Restore directory dates last.
        timestamps.asReversed().forEach { (dir, time) -> runCatching { dir.setLastModified(time) } }
        return ExtractReport(written = written, replaced = replaced, keptBoth = kept, skipped = skipped)
    }

    private fun walk(parts: List<File>, password: String, work: Work, comment: (String)->Unit = {}, visitor: Visit) {
        if (parts.isEmpty()) throw IOException("Archive parts not found.")
        if (parts.size > 2048) throw IOException("This archive has too many parts to open on this device.")
        val source = parts.first()
        if (!source.isFile || source.length() == 0L) throw IOException("This file is empty or no longer available.")
        var count = 0
        val visit: Visit = { node, read ->
            if (++count > MAX_ITEMS) throw IOException("Too many entries to open on this device.")
            val path = safeEntry(node.path)
            if (path.isNotEmpty()) { work.file(path.substringAfterLast('/')); visitor(node.copy(path = path), read) }
        }
        val joined = source.extension.toIntOrNull() != null
        val ext = if (joined) extension(source.nameWithoutExtension) else source.extension.lowercase()
        val concat = joined && parts.size > 1 && (ext == "7z" || ext in zipTypes)
        val file = if (concat) File(scratch.ensureDir(), "${UUID.randomUUID()}.$ext") else source
        try {
            if (concat) {
                file.outputStream().buffered().use { out ->
                    parts.forEach { f -> work.file(f.name); f.inputStream().use { i ->
                        val block = ByteArray(131072)
                        while (true) { val n = i.read(block); if (n < 0) break; work.tick(); out.write(block, 0, n) }
                    } }
                }
            }
            when {
                ext in zipTypes -> try {
                    zipRead(file, password, work, comment, visit)
                } catch (error: IOException) {
                    if (count != 0 || parts.size > 1 || error.message?.contains("compression", true) != true) throw error
                    nativeRead(listOf(file), password, work, visit)
                }
                ext == "7z" && modern -> sevenRead(file, password, work, visit)
                else -> nativeRead(parts, password, work, visit)
            }
        } catch (e: IOException) {
            if (e is NeedsPassword) throw e
            val msg = e.message.orEmpty().lowercase()
            if ("password" in msg || "passphrase" in msg || (password.isNotEmpty() && listOf("crc", "corrupt", "checksum", "bad data").any { it in msg })) {
                throw NeedsPassword(if (password.isEmpty()) "This archive is password protected." else "Incorrect password or damaged data. Please try again.")
            }
            throw e
        } finally { if (concat) file.delete() }
    }

    private fun zipRead(file: File, password: String, work: Work, comment:(String)->Unit, visit: Visit) {
        ZipFile(file, password.toCharArray()).use { zip ->
            val entries = zip.fileHeaders
            if (entries.size > MAX_ITEMS) throw IOException("This archive has too many entries.")
            comment(zip.comment.orEmpty())
            entries.forEach { e ->
                val aes=e.aesExtraDataRecord
                val method=aes?.compressionMethod ?: e.compressionMethod
                val encryption=when { !e.isEncrypted -> null; aes!=null -> "AES-${aes.aesKeyStrength.keyLength * 8}"; else -> "ZipCrypto" }
                // AE-2 uses the authentication code instead of a CRC. Zip4j checks the MAC on EOF.
                val crc=if (e.isDirectory || aes?.aesVersion==AesVersion.TWO) null else e.crc and 0xffffffffL
                val meta=ZipInfo(e.compressedSize, if (method==CompressionMethod.STORE) "Store" else "Deflate",crc,encryption,e.fileComment)
                val timestamp=e.extraDataRecords?.firstOrNull {it.header==0x5455L}?.data
                val modified=if(timestamp!=null && timestamp.size>=5 && timestamp[0].toInt() and 1!=0)
                    (ByteBuffer.wrap(timestamp).order(ByteOrder.LITTLE_ENDIAN).getInt(1).toLong() and 0xffffffffL)*1000L
                else e.lastModifiedTimeEpoch
                val item=Node(e.fileName,e.isDirectory,e.uncompressedSize,modified,e.isEncrypted,zipInfo=meta)
                visit(item) { sink ->
                    val check=CRC32()
                    val length=zip.getInputStream(e).use { input ->
                        work.transfer(input::read) { data,n ->
                            if(crc!=null) check.update(data,0,n)
                            sink.write(data,0,n)
                        }
                    }
                    if(crc!=null && check.value!=crc) throw IOException("CRC32 mismatch in ${item.name}.")
                    if(length!=e.uncompressedSize) throw IOException("Incomplete entry: ${item.name}.")
                    length
                }
            }
        }
    }

    private fun sevenRead(file: File, password: String, work: Work, visit: Visit) {
        file.inputStream().use { input ->
            val builder = SevenZFile.builder().setSeekableByteChannel(input.channel).setMaxMemoryLimitKiB(65536)
            if (password.isNotEmpty()) builder.setPassword(password.toCharArray())
            builder.get().use { archive ->
                while (true) {
                    val e = archive.nextEntry ?: break
                    val locked = e.contentMethods?.any { it.method == SevenZMethod.AES256SHA256 } == true
                    val modified = if (e.hasLastModifiedDate) e.lastModifiedDate.time else 0L
                    visit(Node(e.name ?: stem(file.name), e.isDirectory, e.size, modified, locked)) { sink ->
                        work.transfer({ archive.read(it) }) { b, n -> sink.write(b, 0, n) }
                    }
                }
            }
        }
    }

    private fun nativeRead(parts: List<File>, password: String, work: Work, visit: Visit) {
        val a = Native.readNew()
        try {
            val file = parts.first()
            Native.setCharset(a, "UTF-8".toByteArray())
            Native.readSupportFilterAll(a)
            // A raw text file can look like a directory manifest to libarchive's mtree detector.
            if (file.extension.lowercase() in streamTypes) {
                Native.readSupportFormatTar(a)
                if (file.nameWithoutExtension.endsWith(".cpio", true)) Native.readSupportFormatCpio(a)
                if (!file.nameWithoutExtension.endsWith(".tar", true)) Native.readSupportFormatRaw(a)
            } else Native.readSupportFormatAll(a)
            if (password.isNotEmpty()) Native.readAddPassphrase(a, password.toByteArray())
            if (parts.size > 1) Native.readOpenFileNames(a, parts.map { it.absolutePath.toByteArray() }.toTypedArray(), 65536)
            else Native.readOpenFileName(a, file.absolutePath.toByteArray(), 65536)
            val buffer = ByteBuffer.allocateDirect(65536)
            val bytes = ByteArray(65536)
            while (true) {
                val e = Native.readNextHeader(a)
                if (e == 0L) break
                val raw = Native.format(a) == Native.FORMAT_RAW
                if (raw && Native.filterCount(a) <= 1) throw IOException("Unrecognized compressed stream.")
                val name = if (raw) stem(file.name) else Entry.pathname(e)?.toString(Charsets.UTF_8) ?: throw IOException("Missing file name.")
                val folder = Entry.filetype(e) == Entry.AE_IFDIR
                if (Entry.hardlink(e) != null || (!folder && Entry.filetype(e) != Entry.AE_IFREG)) throw IOException("Links and special files cannot be extracted safely.")
                val size = if (Entry.sizeIsSet(e)) Entry.size(e) else -1
                val item = Node(name, folder, size, Entry.mtime(e) * 1000, Entry.isEncrypted(e))
                visit(item) { sink ->
                    var total = 0L
                    while (true) {
                        buffer.clear(); Native.readData(a, buffer)
                        val n = buffer.position()
                        if (n == 0) break
                        work.tick(n); buffer.flip(); buffer.get(bytes, 0, n); sink.write(bytes, 0, n); total += n
                    }
                    total
                }
            }
        } finally { Native.free(a) }
    }

    fun writeBatch(sources: List<File>, stage: File, existing: Collection<String>, job: PackJob, work: Work): List<File> {
        if(sources.isEmpty()) throw IOException("Choose files to compress.")
        val names=existing.mapTo(mutableSetOf()) {it.lowercase()}
        val results=mutableListOf<File>()
        sources.forEach { source ->
            val base=cleanName(if (source.isDirectory || job.format.raw) source.name else stem(source.name))
            var name=base
            var suffix=2
            fun taken()=listOf("$name.${job.format.ext}","$name.7z.001","$name.z01").any {it.lowercase() in names}
            while(taken()) name="$base (${suffix++})"
            val target=File(stage,"$name.${job.format.ext}")
            val written=write(listOf(source),target,job.copy(name=name,separate=false),work)
            written.forEach {names.add(it.name.lowercase())}
            results.addAll(written)
        }
        return results
    }

    @JvmOverloads
    fun write(sources: List<File>, target: File, job: PackJob, work: Work, relativeRoot:File?=null): List<File> {
        if (sources.isEmpty() && job.format!=Pack.Zip) throw IOException("Select at least one file or folder.")
        if (job.partMb !in 0..100000 || job.level !in levels.indices) throw IOException("Invalid compression settings.")
        if (job.comment.toByteArray().size>65535) throw IOException("ZIP comments are limited to 65,535 UTF-8 bytes.")
        if (job.password.isNotEmpty() && !job.format.multi) throw IOException("This format cannot be encrypted.")
        if (job.level==STORE && !job.format.multi && job.format!=Pack.Tar) throw IOException("Use ZIP, 7Z or TAR for uncompressed storage.")
        val entries = linkedMapOf<String, File>()
        val top = HashSet<String>()
        for (input in sources) {
            if (!input.exists() || !input.canRead()) throw IOException("Cannot read ${input.name}.")
            val orig = if(relativeRoot!=null) {
                var parent=input.parentFile
                while(parent!=null && parent!=relativeRoot) {
                    val key=safeEntry(parent.relativeTo(relativeRoot).invariantSeparatorsPath)
                    if(key !in entries) entries[key]=parent
                    parent=parent.parentFile
                }
                input.relativeTo(relativeRoot).invariantSeparatorsPath
            } else input.name
            var name = orig
            var i = 2
            while (!top.add(name)) { val base = stem(orig); name = "$base (${i++})${orig.removePrefix(base)}" }
            input.walkTopDown().onFail { _, e -> throw e }.forEach { f ->
                work.tick()
                if (entries.size >= MAX_ITEMS) throw IOException("Too many files selected.")
                val path = if (f == input) name else join(name, f.relativeTo(input).invariantSeparatorsPath)
                if (entries.put(safeEntry(path), f)!=null) throw IOException("Two files share the same archive path: $path")
            }
        }
        if (job.exclude.isNotEmpty()) {
            val kept = entries.filterKeys { !excludes(it, job.exclude) }
            entries.clear(); entries.putAll(kept)
            if (entries.isEmpty()) throw IOException("Every selected file matched your exclude patterns. Nothing to add.")
        }
        if (job.format.raw && (entries.size != 1 || sources.first().isDirectory)) throw IOException("This format requires one file.")
        val inputSize = entries.values.sumOf { if (it.isFile) it.length() else 0L }
        if (job.partMb > 0 && inputSize / (job.partMb * MIB) >= 999) throw IOException("Choose a larger part size to keep the volume count below 1,000.")
        work.start(inputSize)
        when {
            job.format == Pack.Zip -> zipWrite(entries, target, job, work)
            job.format == Pack.Seven && modern -> sevenWrite(entries, target, job, work)
            else -> nativeWrite(entries, target, job, work)
        }
        if (job.partMb > 0 && job.format == Pack.Seven && target.length() > job.partMb * MIB) {
            val result = mutableListOf<File>()
            work.start(target.length())
            target.inputStream().use { stream ->
                var remaining = target.length()
                val buffer = ByteArray(65536)
                while (remaining > 0) {
                    val f = File(target.parentFile, target.name + "." + (result.size + 1).toString().padStart(3, '0'))
                    work.file(f.name)
                    f.outputStream().use { out ->
                        var left = minOf(remaining, job.partMb * MIB)
                        while (left > 0) {
                            val n = stream.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                            if (n < 0) throw EOFException()
                            work.tick(n); out.write(buffer, 0, n); left -= n; remaining -= n
                        }
                    }
                    result += f
                }
            }
            target.delete()
            return result
        }
        return if (job.format == Pack.Zip && job.partMb > 0) volumes(target) else listOf(target)
    }

    private fun timestamp(file:File):ByteArray? {
        val seconds=file.lastModified()/1000L
        if(seconds !in 1L..0xffffffffL) return null
        // Extended UTC mtime, in addition to the ZIP header's two-second local DOS time.
        return ByteBuffer.allocate(5).order(ByteOrder.LITTLE_ENDIAN).put(1.toByte()).putInt(seconds.toInt()).array()
    }

    private fun zipWrite(files: Map<String, File>, target: File, job: PackJob, work: Work) {
        // A STORE entry must carry its CRC in the local header for sequential ZIP readers.
        if (job.level==STORE && job.partMb==0 && job.password.isEmpty()) {
            work.start(files.values.sumOf { if (it.isFile) it.length()*2 else 0L })
            java.util.zip.ZipOutputStream(target.outputStream().buffered()).use { zip ->
                zip.setComment(job.comment)
                files.forEach { (path,file) ->
                    work.file(file.name)
                    val sum=CRC32()
                    val length=if(file.isDirectory) 0L else file.inputStream().use { input ->
                        work.transfer(input::read) { b,n -> sum.update(b,0,n) }
                    }
                    zip.putNextEntry(java.util.zip.ZipEntry(if(file.isDirectory) "$path/" else path).apply {
                        time=file.lastModified();method=java.util.zip.ZipEntry.STORED
                        timestamp(file)?.let { extra=byteArrayOf(0x55,0x54,5,0)+it }
                        size=length; compressedSize=length; crc=sum.value
                    })
                    if (file.isFile) file.inputStream().use { work.copy(it,zip) }
                    zip.closeEntry()
                }
            }
            return
        }
        val output = if (job.partMb > 0) SplitOutputStream(target, job.partMb * MIB) else target.outputStream().buffered()
        ZipOutputStream(output, job.password.toCharArray(), Charsets.UTF_8).use { zip ->
            if(job.comment.isNotEmpty()) zip.setComment(job.comment)
            files.forEach { (path, file) ->
                work.file(file.name)
                val params = ZipParameters().apply {
                    fileNameInZip = if (file.isDirectory) "$path/" else path
                    lastModifiedFileTime = file.lastModified(); entrySize = if (file.isFile) file.length() else 0
                    timestamp(file)?.let { stamp ->
                        extraDataRecords=listOf(ExtraDataRecord().apply {header=0x5455L;data=stamp;sizeOfData=stamp.size})
                    }
                    if (job.level==STORE) compressionMethod=CompressionMethod.STORE
                    else compressionLevel = listOf(CompressionLevel.FAST, CompressionLevel.NORMAL, CompressionLevel.MAXIMUM)[job.level]
                    if (job.password.isNotEmpty() && file.isFile) {
                        isEncryptFiles = true; encryptionMethod = EncryptionMethod.AES; aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
                    }
                }
                zip.putNextEntry(params)
                if (file.isFile) file.inputStream().use { work.copy(it, zip) }
                zip.closeEntry()
            }
        }
    }

    private fun sevenWrite(files: Map<String, File>, target: File, job: PackJob, work: Work) {
        SevenZOutputFile(target, job.password.takeIf { it.isNotEmpty() }?.toCharArray()).use { out ->
            if (job.level==STORE) out.setContentCompression(SevenZMethod.COPY)
            else {
                val options = LZMA2Options(intArrayOf(1, 3, 5)[job.level])
                out.setContentMethods(listOf(SevenZMethodConfiguration(SevenZMethod.LZMA2, options)))
            }
            files.forEach { (path, file) ->
                work.file(file.name)
                val e = SevenZArchiveEntry().apply { name = path; isDirectory = file.isDirectory; setLastModifiedDate(Date(file.lastModified())) }
                out.putArchiveEntry(e)
                if (file.isFile) file.inputStream().use { input -> work.transfer(input::read) { b, n -> out.write(b, 0, n) } }
                out.closeArchiveEntry()
            }
        }
    }

    private fun nativeWrite(files: Map<String, File>, target: File, job: PackJob, work: Work) {
        if (job.password.isNotEmpty()) throw IOException("Password protection is not available for this format on this version of Android.")
        val a = Native.writeNew()
        try {
            Native.setCharset(a, "UTF-8".toByteArray())
            when { job.format == Pack.Seven -> Native.writeSetFormat7zip(a); job.format.raw -> Native.writeSetFormatRaw(a); else -> Native.writeSetFormatPaxRestricted(a) }
            if (job.format==Pack.Seven) {
                val key=if (job.level==STORE) "compression" else "compression-level"
                val value=if (job.level==STORE) "store" else listOf("1","3","5")[job.level]
                Native.writeSetFormatOption(a,null,key.toByteArray(),value.toByteArray())
            }
            val filter = when (job.format) {
                Pack.TarGz, Pack.Gz -> Native.FILTER_GZIP; Pack.TarBz, Pack.Bz -> Native.FILTER_BZIP2
                Pack.TarXz, Pack.Xz -> Native.FILTER_XZ; Pack.TarZst, Pack.Zst -> Native.FILTER_ZSTD
                Pack.TarLz4, Pack.Lz4 -> Native.FILTER_LZ4; else -> null
            }
            if (filter != null) {
                Native.writeAddFilter(a, filter)
                val level = if (filter == Native.FILTER_XZ) listOf("1", "3", "6")[job.level] else listOf("1", "5", "9")[job.level]
                Native.writeSetFilterOption(a, null, "compression-level".toByteArray(), level.toByteArray())
            }
            Native.writeSetBytesInLastBlock(a, 1)
            Native.writeOpenFileName(a, target.absolutePath.toByteArray())
            val buffer = ByteBuffer.allocateDirect(65536)
            files.forEach { (path, file) ->
                work.file(file.name)
                val e = Entry.new2(a)
                try {
                    Entry.setPathname(e, path.toByteArray()); Entry.setMtime(e, file.lastModified() / 1000, 0)
                    Entry.setFiletype(e, if (file.isDirectory) Entry.AE_IFDIR else Entry.AE_IFREG)
                    Entry.setPerm(e, if (file.isDirectory) 493 else 420); Entry.setSize(e, if (file.isDirectory) 0 else file.length())
                    Native.writeHeader(a, e)
                    if (file.isFile) file.inputStream().use { input ->
                        work.transfer(input::read) { b, n ->
                            buffer.clear(); buffer.put(b, 0, n); buffer.flip()
                            while (buffer.hasRemaining()) {
                                val old = buffer.position(); Native.writeData(a, buffer)
                                if (old == buffer.position()) throw IOException("The archive could not be written.")
                            }
                        }
                    }
                    Native.writeFinishEntry(a)
                } finally { Entry.free(e) }
            }
            Native.writeClose(a)
        } finally { Native.free(a) }
    }
}
