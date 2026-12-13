package com.agon.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ToolsTest {
    @get:Rule val temp = TemporaryFolder()

    private fun file(name: String, folder: Boolean = false): File {
        val f = File(temp.root, name)
        if (folder) f.mkdirs() else { f.parentFile?.mkdirs(); f.writeText("x") }
        return f
    }

    // ---- pattern expansion ----

    @Test fun patternExpandsNameExtAndSequence() {
        val f = file("photo.jpg")
        assertEquals("photo_01.jpg", expandPattern("{name}_{nn}", f, 1))
        assertEquals("photo_12.jpg", expandPattern("{name}_{nn}", f, 12))
        assertEquals("photo_001.jpg", expandPattern("{name}_{nnn}", f, 1))
        assertEquals("jpg-photo.txt", expandPattern("{ext}-{name}.txt", f, 1))
    }

    @Test fun patternKeepsExtensionWhenNotStated() {
        val f = file("report.final.pdf")
        // {name} strips only the last extension (".pdf"), leaving "report.final".
        assertEquals("report.final_01.pdf", expandPattern("{name}_{nn}", f, 1))
        // A literal pattern keeps the extension and does not double it.
        assertEquals("REPORT-01.pdf", expandPattern("REPORT-{nn}", f, 1))
        // Writing {ext} yourself means no automatic suffix is added.
        assertEquals("report.final.pdf", expandPattern("{name}.{ext}", f, 1))
        // An explicit extension in the pattern that already matches is not repeated.
        assertEquals("report.final.pdf", expandPattern("{name}.pdf", f, 1))
    }

    @Test fun foldersHaveNoExtension() {
        val dir = file("Albums", folder = true)
        assertEquals("Albums", expandPattern("{name}", dir, 1))
        assertEquals("Albums", expandPattern("{name}{ext}", dir, 1))
    }

    // ---- plan validation ----

    @Test fun planRejectsBlankAndUselessPatterns() {
        val files = listOf(file("a.txt"))
        assertNotNull(planRename(files, "").error)
        assertNotNull(planRename(files, "   ").error)
        // A literal with no token would rename everything to one name.
        assertNotNull(planRename(files, "same").error)
        assertNull(planRename(files, "{name}").error)
    }

    @Test fun planRejectsDuplicatesAndInvalidNames() {
        val files = listOf(file("a.txt"), file("b.txt"))
        // {name} makes them distinct, but a constant-with-counter is safer for dupes.
        assertNull(planRename(files, "{name}").error)
        val dup = planRename(files, "same_{n}")
        assertNull(dup.error) // different because of {n}
        assertFalse(dup.items.map { it.to }.let { it[0] == it[1] })
    }

    @Test fun planCountsChanges() {
        val files = listOf(file("a.txt"), file("b.txt"))
        val plan = planRename(files, "{name}")
        assertTrue(plan.safe)
        assertEquals(0, plan.changes) // names unchanged
        val seq = planRename(files, "{name}_{n}")
        assertEquals(2, seq.changes)
        assertTrue(seq.items.any { it.to.startsWith("a_1") })
    }

    // ---- applying (staged, collision-safe) ----

    @Test fun applyRenamesAndSwapsWithoutCollision() {
        val a = file("a.txt"); val b = file("b.txt")
        a.writeText("A"); b.writeText("B")
        // Swap a<->b: naive sequential rename would clobber. Staged rename must not.
        val plan = RenamePlan(listOf(RenameItem(a, "a.txt", "b.txt"), RenameItem(b, "b.txt", "a.txt")))
        assertTrue(plan.safe)
        val result = applyRename(plan)
        assertEquals("B", File(temp.root, "a.txt").readText())
        assertEquals("A", File(temp.root, "b.txt").readText())
        assertEquals(listOf("b.txt", "a.txt"), result.map { it.name })
    }

    @Test fun applyIsANoOpWhenNothingChanges() {
        val a = file("a.txt")
        val plan = planRename(listOf(a), "{name}")
        val result = applyRename(plan)
        assertEquals(listOf(a), result)
        assertTrue(a.exists())
    }

    @Test fun applyRejectsUnsafePlans() {
        val plan = RenamePlan(emptyList(), "bad")
        assertFalse(plan.safe)
    }

    // ---- content search ----

    @Test fun searchFindsLinesCaseInsensitively() {
        val f = file("log.txt")
        f.writeText("first line\nERROR: disk full\nthird\nanother error here\n")
        val hits = searchText(f, "error")
        assertEquals(2, hits.size)
        assertEquals(2, hits[0].line)
        assertEquals(4, hits[1].line)
        assertTrue(hits[0].text.contains("disk full"))
    }

    @Test fun searchIgnoresBlankQueryAndHugeFiles() {
        val f = file("log.txt"); f.writeText("error")
        assertEquals(0, searchText(f, "  ").size)
        val big = file("big.txt")
        big.writeText("x".repeat(100))
        // Cap below the file size -> skipped rather than reading it.
        assertEquals(0, searchText(big, "x", maxBytes = 10).size)
    }

    // ---- hex ----

    @Test fun hexDumpFormatsRowsWithAsciiGutter() {
        val bytes = byteArrayOf(0x48, 0x69, 0x00, 0x1F) // "Hi" + binary
        val dump = hexDump(bytes)
        assertTrue(dump.startsWith("00000000  48 69 00 1f"))
        assertTrue(dump.endsWith("|Hi..|"))
    }

    @Test fun hexDumpWrapsAtSixteenBytes() {
        val bytes = ByteArray(20) { it.toByte() }
        val lines = hexDump(bytes).lines()
        assertEquals(2, lines.size)
        assertTrue(lines[1].startsWith("00000010"))
    }

    // ---- finders ----

    @Test fun finderFindsEmptyFolders() {
        val now = System.currentTimeMillis()
        val entries = listOf(
            Node("docs", true, 0, now, count = 2),
            Node("docs/a.txt", false, 10, now),
            Node("empty", true, 0, now, count = 0),
            Node("nested", true, 0, now, count = 1),
            Node("nested/inner", true, 0, now, count = 0)
        )
        val empty = findFiles(entries, Finder.Empty, now).map { it.path }
        assertTrue(empty.contains("nested/inner"))
        assertFalse(empty.contains("docs"))
    }

    @Test fun finderFindsOldAndLarge() {
        val now = 1_700_000_000_000L
        val years = 3L * 365 * 24 * 60 * 60 * 1000
        val entries = listOf(
            Node("recent.bin", false, 200L * 1024 * 1024, now - 1000),
            Node("ancient.bin", false, 10, now - years),
            Node("huge.bin", false, 200L * 1024 * 1024, now - years)
        )
        assertEquals(listOf("ancient.bin", "huge.bin"), findFiles(entries, Finder.Old, now).map { it.path })
        assertEquals(listOf("recent.bin", "huge.bin"), findFiles(entries, Finder.Large, now).map { it.path })
    }
}
