package com.agon.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExcludeTest {
    @Test fun patternsSplitOnEverySeparator() {
        assertEquals(listOf("*.tmp", ".DS_Store"), excludePatterns(" *.tmp , .DS_Store "))
        assertEquals(listOf("a.log", "b.log"), excludePatterns("a.log;b.log"))
        assertEquals(listOf("x", "y", "z"), excludePatterns("x\ny\tz"))
        assertEquals(emptyList<String>(), excludePatterns("  ,  ; \n "))
        // Duplicates collapse so the chip count stays honest.
        assertEquals(listOf("*.tmp"), excludePatterns("*.tmp,*.tmp"))
    }

    @Test fun patternCountIsBounded() {
        val many = (1..300).joinToString(",") { "p$it" }
        assertEquals(MAX_EXCLUDE_PATTERNS, excludePatterns(many).size)
    }

    @Test fun wildcardMatchesFileNamesAnywhere() {
        val patterns = excludePatterns("*.tmp, Thumbs.db")
        assertTrue(excludes("photos/IMG_1.jpg.tmp", patterns))
        assertTrue(excludes("a/b/c/Thumbs.db", patterns))
        assertFalse(excludes("photos/IMG_1.jpg", patterns))
        // Case-insensitive, consistent with extraction filters.
        assertTrue(excludes("X/THUMBS.DB", patterns))
    }

    @Test fun folderPatternsExcludeTheirContents() {
        val patterns = excludePatterns("__MACOSX, node_modules")
        assertTrue(excludes("__MACOSX", patterns))
        assertTrue(excludes("__MACOSX/._photo.jpg", patterns))
        assertTrue(excludes("app/node_modules/left-pad/index.js", patterns))
        assertEquals(emptyList<String>(), excludePatterns(""))
        assertFalse(excludes("app/node_modules_notes.txt", patterns))
    }

    @Test fun emptyPatternListNeverExcludes() {
        assertFalse(excludes("anything/at/all.txt", emptyList()))
    }

    @Test fun csvQuotesOnlyWhenNeeded() {
        val rows = listOf(
            Triple("plain.txt", 10L, false),
            Triple("has,comma.txt", 2048L, false),
            Triple("has \"quotes\".txt", 5L, false),
            Triple("a", -1L, true)
        )
        val csv = archiveListing("demo.zip", rows, Listing.CSV)
        val lines = csv.trim().split("\r\n")
        assertEquals("Path,Type,Size (bytes),Size", lines[0])
        assertEquals("plain.txt,File,10,10 B", lines[1])
        assertEquals("\"has,comma.txt\",File,2048,2.0 KB", lines[2])
        assertEquals("\"has \"\"quotes\"\".txt\",File,5,5 B", lines[3])
        assertEquals("a,Folder,,", lines[4])
    }

    @Test fun textListingHasHeaderAndRows() {
        val rows = listOf(Triple("docs", -1L, true), Triple("docs/a.txt", 1500L, false))
        val text = archiveListing("docs.zip", rows, Listing.TXT)
        val lines = text.lines()
        assertEquals("docs.zip", lines[0])
        assertTrue("expected counts, got ${lines[1]}", lines[1].contains("1 files") && lines[1].contains("1 folders"))
        assertTrue(lines.any { it.startsWith("docs") && it.endsWith("<folder>") })
        assertTrue(lines.any { it.startsWith("docs/a.txt") && it.endsWith("1.5 KB") })
    }

    @Test fun humanSizeIsReadableAtEveryMagnitude() {
        assertEquals("0 B", humanSize(0))
        assertEquals("512 B", humanSize(512))
        assertEquals("1.0 KB", humanSize(1024))
        assertEquals("1.5 KB", humanSize(1536))
        assertEquals("2.0 MB", humanSize(2L * 1024 * 1024))
        assertEquals("1.0 GB", humanSize(1024L * 1024 * 1024))
        assertEquals("100 KB", humanSize(102_400))
        assertEquals("?", humanSize(-5))
    }
}
