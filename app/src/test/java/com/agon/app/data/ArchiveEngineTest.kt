package com.agon.app.data

import java.io.File
import java.io.IOException
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ArchiveEngineTest {
    @get:Rule val temp = TemporaryFolder()
    private val engine by lazy { ArchiveEngine(temp.newFolder("work"), modern = true) }

    private fun roundTrip(format: Pack) {
        val input = temp.newFolder("Résumé")
        val data = Random(9764).nextBytes(1_120_000)
        File(input, "photo.bin").writeBytes(data)
        val caption = "朝の湖.txt"
        val contents = "Mountain lake at sunrise".toByteArray()
        File(input, caption).writeBytes(contents)
        File(input, "Empty").mkdir()
        val target = File(temp.root, "Collection.${format.ext}")
        val settings = PackJob("Collection", format, 0, "Tree-line!24", 1)
        val parts = engine.write(listOf(input), target, settings, Work())
        assertEquals(2, parts.size)
        val book = engine.inspect(parts.last(), "", true, Work())
        assertTrue(book.locked)
        assertFalse(book.editable)
        assertEquals(2, book.files.size)
        val text = book.files.first { it.name == caption }
        assertArrayEquals(contents, engine.readSmall(book, text, settings.password, Work()))
        val selected = temp.newFolder("one")
        engine.unpack(book, setOf(text.path), selected, settings.password, Work())
        assertTrue(File(selected, text.path).isFile)
        assertFalse(File(selected, "Résumé/photo.bin").exists())
        val all = temp.newFolder("all")
        engine.unpack(book, emptySet(), all, settings.password, Work())
        assertArrayEquals(data, File(all, "Résumé/photo.bin").readBytes())
        assertTrue(File(all, "Résumé/Empty").isDirectory)
        assertThrows(IOException::class.java) { engine.unpack(book, emptySet(), null, "wrong", Work()) }
    }
    @Test fun protectedSplitZip() = roundTrip(Pack.Zip)
    @Test fun protectedSplitSevenZip() = roundTrip(Pack.Seven)

    /**
     * The security claim users rely on: an encrypted 7z must not leak file names or
     * content. commons-compress writes AES-256 with an encrypted header, so the raw
     * bytes must contain neither the entry name nor the payload.
     */
    @Test fun encryptedSevenZipHidesNamesAndContents() {
        val input = temp.newFolder("secret-src")
        File(input, "payroll.csv").writeText("salary,5000")
        val target = File(temp.root, "locked.7z")
        engine.write(listOf(input), target, PackJob("locked", Pack.Seven, 1, "Correct-Horse-7z", 0), Work())
        val raw = String(target.readBytes(), Charsets.ISO_8859_1)
        assertFalse("entry name leaked", raw.contains("payroll.csv"))
        assertFalse("payload leaked", raw.contains("salary"))
        // Wrong password must fail rather than return garbage.
        assertThrows(IOException::class.java) {
            engine.inspect(target, "wrong-password", true, Work())
        }
        // Correct password opens it.
        val book = engine.inspect(target, "Correct-Horse-7z", true, Work())
        assertTrue(book.locked)
        assertEquals(listOf("payroll.csv"), book.files.map { it.name })
    }

    @Test fun validationAndDirectoryBoundary() {
        listOf("../outside", "a/../b", "C:/absolute", "/absolute", "..\\outside", "x\u0000y").forEach { value ->
            assertThrows(IOException::class.java) { safeEntry(value) }
        }
        assertEquals("docs/a.txt", safeEntry("./docs\\a.txt"))
        assertFalse(included("docs2/a.txt", setOf("docs")))
        assertTrue(included("docs/nested/b.txt", setOf("docs")))
        assertThrows(IOException::class.java) { temp.root.checkedChild("../outside") }
    }

    @Test fun implicitDirectoriesAndDuplicateNames() {
        val file = Node("day/sunrise/a.txt", false, 1024)
        val records = catalog(listOf(file, Node("day/b.txt", false, 512)))
        val parent = records.first { it.path == "day" }
        assertEquals(2, parent.count)
        assertEquals(1536L, parent.bytes)
        assertThrows(IOException::class.java) { catalog(listOf(file, file)) }
        assertThrows(IOException::class.java) { catalog(listOf(file, Node("day", false, 1))) }
    }

    @Test fun searchFiltersCombineTypeSizeAndTime() {
        val now = 1_800_000_000_000L
        val archive = Node("Documents/notes.zip", false, MIB, now - 100L)
        val filters = FileFilters(Kind.Archive, size = 2, days = 7)
        assertTrue(filters.accepts(archive, now))
        assertFalse(filters.accepts(archive.copy(path = "notes.txt"), now))
        assertFalse(filters.accepts(archive.copy(bytes = MIB - 1), now))
        assertFalse(filters.accepts(archive.copy(bytes = 100 * MIB), now))
        assertFalse(filters.accepts(archive.copy(time = now - 8L * 86_400_000), now))
        assertFalse(FileFilters(size = 1).accepts(archive.copy(bytes = -1), now))
        assertFalse(FileFilters(size = 1).accepts(archive.copy(folder = true, bytes = 0), now))
    }

    @Test fun outdatedSettingsRecoverWithoutLosingBookmarks() {
        val prefs = Preferences(theme = 50, sort = -1, level = 8, format = 90,
            quick = listOf(6, 6, -1, 9), stars = setOf("notes.zip")).validated()
        assertEquals(Preferences().theme, prefs.theme)
        assertEquals(Preferences().level, prefs.level)
        assertEquals(Preferences().format, prefs.format)
        assertEquals(Preferences().sort, prefs.sort)
        assertEquals(listOf(6, 0, 1, 2), prefs.quick)
        assertEquals(setOf("notes.zip"), prefs.stars)
    }

    @Test fun videoFormatsAndDurations() {
        listOf("Film.MP4", "camera.MOV", "clip.mkv", "a.webm", "show.avi", "movie.m2ts", "demo.3gp").forEach {
            assertEquals(Kind.Video,kind(it))
        }
        assertEquals(Kind.Folder,kind("movie.mp4",true))
        assertEquals(Kind.Archive,kind("movie.mp4.zip"))
        assertEquals("0:00",playTime(-1L))
        assertEquals("2:03:04",playTime(7_384_500L))
    }

    @Test fun matchingContentNotJustMatchingSizes() {
        val first=temp.newFile("one").apply {writeText("abc")}
        val second=temp.newFile("two").apply {writeText("xyz")}
        val third=temp.newFile("three").apply {writeText("abc")}
        val work=Work()
        val (sha,crc)=hashFile(first,work)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",sha)
        assertEquals("352441c2",crc)
        val files=listOf(first,second,third).map {Node(it.name,false,it.length())}
        assertEquals(listOf(listOf(files[0],files[2])),duplicateSets(files,{File(temp.root,it)},work))
        assertTrue(first.exists() && third.exists())
    }

    @Test fun storedEntriesAndCommentsAreInteroperable() {
        val input=temp.newFolder("项目")
        val file=File(input,"élément.txt").apply {writeText("Hello from Zipvale");setLastModified(1_680_000_000_000L)}
        input.setLastModified(1_690_000_000_000L)
        val dest=File(temp.root,"uncompressed.zip")
        engine.write(listOf(input),dest,PackJob("uncompressed",Pack.Zip,STORE,comment="Test 🌱"),Work())
        val book=engine.inspect(dest,"",true,Work())
        assertEquals("Test 🌱",book.comment)
        assertEquals("Store",book.files.single().zipInfo?.method)
        assertEquals(hashFile(file,Work()).second,book.files.single().zipInfo?.crc?.toString(16)?.padStart(8,'0'))
        java.util.zip.ZipInputStream(dest.inputStream()).use {stream->
            assertTrue(stream.nextEntry.isDirectory)
            assertEquals(java.util.zip.ZipEntry.STORED,stream.nextEntry.method)
            assertArrayEquals(file.readBytes(),stream.readBytes())
        }
        val out=temp.newFolder("out")
        engine.unpack(book,emptySet(),out,"",Work())
        assertEquals(input.lastModified(),File(out,input.name).lastModified())
        assertEquals(file.lastModified(),File(out,book.files.single().path).lastModified())
    }

    @Test fun repairAfterDirectoryLossChecksEveryRecoveredPayload() {
        for (level in listOf(STORE,1)) {
            val a=temp.newFile("file$level-note.txt").apply {writeText("Unchanged".repeat(500))}
            val b=temp.newFile("file$level-empty.txt")
            val archive=File(temp.root,"test$level.zip")
            engine.write(listOf(a,b),archive,PackJob("test",Pack.Zip,level),Work())
            val data=archive.readBytes()
            val offset=data.indices.first {i->data[i]==80.toByte() && data[i+1]==75.toByte() && data[i+2]==1.toByte() && data[i+3]==2.toByte()}
            archive.writeBytes(data.copyOf(offset))
            val repaired=temp.newFolder("repaired$level")
            assertEquals(2,ZipRecovery.recover(archive,repaired,Work()))
            assertEquals(a.readText(),File(repaired,a.name).readText())
            assertTrue(File(repaired,b.name).isFile)
            assertArrayEquals(data.copyOf(offset),archive.readBytes())
        }
    }

    @Test fun corruptFileIsSkippedButLaterFileIsRecovered() {
        val first=temp.newFile("bad.txt").apply {writeText("first entry")}
        val second=temp.newFile("good.txt").apply {writeText("second entry")}
        val archive=File(temp.root,"test.zip")
        engine.write(listOf(first,second),archive,PackJob("test",Pack.Zip,STORE),Work())
        val bytes=archive.readBytes()
        val start=30+first.name.length+((bytes[28].toInt() and 255) or ((bytes[29].toInt() and 255) shl 8))
        bytes[start]=(bytes[start].toInt() xor 1).toByte();archive.writeBytes(bytes)
        val book=engine.inspect(archive,"",true,Work())
        assertThrows(IOException::class.java) {engine.unpack(book,emptySet(),null,"",Work())}
        val out=temp.newFolder("repaired")
        assertEquals(1,ZipRecovery.recover(archive,out,Work()))
        assertFalse(File(out,first.name).exists())
        assertEquals(second.readText(),File(out,second.name).readText())
    }

    @Test fun separateEncryptionHandlesDuplicateNames() {
        val inputs=listOf(temp.newFile("alpha.txt"),temp.newFile("alpha.csv"))
        inputs.forEach {it.writeText(it.name)}
        val out=temp.newFolder("batch")
        val names=listOf("alpha.zip")
        val job=PackJob("Batch",Pack.Zip,STORE,"test",comment="Batch",separate=true)
        val files=engine.writeBatch(inputs,out,names,job,Work())
        assertEquals(listOf("alpha (2).zip","alpha (3).zip"),files.map {it.name})
        files.forEachIndexed { i, file ->
            val book=engine.inspect(file,"",true,Work())
            assertEquals("Batch",book.comment)
            assertEquals("AES-256",book.files.single().zipInfo?.encryption)
            assertEquals(inputs[i].name,book.files.single().name)
            assertThrows(IOException::class.java) {engine.unpack(book,emptySet(),null,"wrong",Work())}
            assertArrayEquals(inputs[i].readBytes(),engine.readSmall(book,book.files.single(),"test",Work()))
        }
    }

    @Test fun storedSevenZipCanBeReadBack() {
        val source=temp.newFile("a.txt").apply {writeText("a".repeat(20000))}
        val out=File(temp.root,"no-compression.7z")
        engine.write(listOf(source),out,PackJob("no-compression",Pack.Seven,STORE),Work())
        assertTrue(out.length()>=source.length())
        val book=engine.inspect(out,"",true,Work())
        assertArrayEquals(source.readBytes(),engine.readSmall(book,book.files.single(),"",Work()))
    }

    @Test fun conflictPoliciesBehaveAsDocumented() {
        val source=temp.newFile("policy.txt").apply {writeText("from archive");setLastModified(1_700_000_000_000L)}
        val archive=File(temp.root,"policy.zip")
        engine.write(listOf(source),archive,PackJob("policy",Pack.Zip,STORE),Work())
        val book=engine.inspect(archive,"",true,Work())

        fun dest(name: String): File = temp.newFolder(name).also { File(it,"policy.txt").writeText("existing") }

        // Skip leaves the existing file untouched.
        val skipDir=dest("skip")
        var report=engine.unpack(book,emptySet(),skipDir,"",Work(),ExtractOptions(conflict=Conflict.Skip))
        assertEquals("existing",File(skipDir,"policy.txt").readText())
        assertEquals(1,report.skipped); assertEquals(0,report.written)

        // Overwrite replaces it.
        val overDir=dest("over")
        report=engine.unpack(book,emptySet(),overDir,"",Work(),ExtractOptions(conflict=Conflict.Overwrite))
        assertEquals("from archive",File(overDir,"policy.txt").readText())
        assertEquals(1,report.replaced)

        // KeepBoth writes a numbered copy and keeps the original.
        val bothDir=dest("both")
        report=engine.unpack(book,emptySet(),bothDir,"",Work(),ExtractOptions(conflict=Conflict.KeepBoth))
        assertEquals("existing",File(bothDir,"policy.txt").readText())
        assertEquals("from archive",File(bothDir,"policy (2).txt").readText())
        assertEquals(1,report.keptBoth)

        // NewerOnly skips because the destination file is newer than the entry.
        val newerDir=dest("newer")
        File(newerDir,"policy.txt").setLastModified(System.currentTimeMillis())
        report=engine.unpack(book,emptySet(),newerDir,"",Work(),ExtractOptions(conflict=Conflict.NewerOnly))
        assertEquals("existing",File(newerDir,"policy.txt").readText())
        assertEquals(1,report.skipped)

        // Ask receives the path and decides per entry.
        val askDir=dest("ask")
        var askedPath:String?=null
        report=engine.unpack(book,emptySet(),askDir,"",Work(),ExtractOptions(conflict=Conflict.Ask),asked={ path->askedPath=path;true })
        assertEquals("policy.txt",askedPath)
        assertEquals("from archive",File(askDir,"policy.txt").readText())

        // Flatten collapses nested folders into the destination.
        val nested=temp.newFolder("flat-src"); File(nested,"deep").mkdir(); File(File(nested,"deep"),"in.txt").writeText("x")
        val flatZip=File(temp.root,"flat.zip")
        engine.write(listOf(nested),flatZip,PackJob("flat",Pack.Zip,STORE),Work())
        val flatBook=engine.inspect(flatZip,"",true,Work())
        val flatDir=temp.newFolder("flat-out")
        engine.unpack(flatBook,emptySet(),flatDir,"",Work(),ExtractOptions(flatten=true))
        assertTrue(File(flatDir,"in.txt").isFile)
        assertTrue(!File(flatDir,"flat-src").exists())
    }

    @Test fun filtersMatchExtensionsAndWildcards() {
        val options=ExtractOptions(extensions="jpg .png",pattern="photo-*")
        assertTrue(options.accepts(Node("a/photo-1.jpg",false,1)))
        assertTrue(options.accepts(Node("a/photo-2.png",false,1)))
        assertFalse(options.accepts(Node("a/notes.txt",false,1)))
        assertFalse(options.accepts(Node("a/photo-3.jpg",false,1).copy(path="a/other-3.jpg")))
        assertTrue(options.accepts(Node("folder",true,-1)))
        assertTrue(wildcard("*.log","app.log"))
        assertTrue(wildcard("photo-2024*","Photo-2024-09.jpg"))
        assertFalse(wildcard("*.log","app.txt"))
        assertTrue(wildcard("*","anything"))
        assertTrue(wildcard("a?c","abc"))
    }

    @Test fun journalRollbackRemovesOnlyRecordedFiles() {
        val dir=temp.newFolder("journal")
        val existing=File(dir,"keep.txt").apply {writeText("user data")}
        val journal=ExtractJournal()
        val partial=File(dir,"partial.bin").apply {writeText("half")}
        journal.record(partial)
        journal.rollback()
        assertFalse(partial.exists())
        assertTrue(existing.exists())
        assertEquals("user data",existing.readText())
    }

    @Test fun refusedWritePastSpaceBudget() {
        val meter = Work()
        assertThrows(IOException::class.java) { meter.start(1024, 512) }
        meter.start(0, 128)
        assertThrows(IOException::class.java) { meter.tick(129) }
    }
}
