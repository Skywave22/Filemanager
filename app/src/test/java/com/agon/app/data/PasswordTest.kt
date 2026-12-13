package com.agon.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PasswordTest {
    @Test fun lengthDominatesStrength() {
        assertEquals("Empty", PasswordStrength.of("").label)
        assertTrue(PasswordStrength.of("abc12").level <= 1)
        val strong = PasswordStrength.of("Tr0ub4dor&3xtra-Long-Phrase!9")
        assertTrue("expected strong, got ${strong.label}", strong.level >= 3)
    }

    @Test fun commonPasswordsScoreLowRegardlessOfLength() {
        listOf("password","123456","qwerty","letmein").forEach {
            assertTrue("$it should be weak", PasswordStrength.of(it).level <= 1)
        }
    }

    @Test fun runsAndRepeatsArePenalised() {
        // 16 sequential characters must never beat 16 unrelated ones ...
        val sequential = PasswordStrength.of("abcdefghijklmnop")
        val mixed = PasswordStrength.of("k3vq9mz2x7pf4twj")
        assertTrue("runs must score below random", sequential.bits < mixed.bits)
        // ... and a single repeated character carries almost no entropy at all.
        val repeats = PasswordStrength.of("aaaaaaaaaaaaaaaa")
        assertTrue("repeats stay weak, got ${repeats.label}", repeats.level <= 1)
        assertTrue(repeats.bits < 12)
        // Digit runs are as guessable as letter runs.
        val digits = PasswordStrength.of("1234567890123456")
        assertTrue(digits.bits < mixed.bits)
    }

    @Test fun generatorIsLongRandomAndMixed() {
        val a = PasswordGenerator.generate(24)
        val b = PasswordGenerator.generate(24)
        assertEquals(24, a.length)
        assertTrue(a != b)
        assertTrue("digits", a.any { it.isDigit() })
        assertTrue("upper", a.any { it.isUpperCase() })
        assertTrue("lower", a.any { it.isLowerCase() })
        assertTrue("symbol", a.any { !it.isLetterOrDigit() })
    }

    @Test fun generatorWithoutSymbolsOmitsThem() {
        repeat(20) {
            val value = PasswordGenerator.generate(16, symbols = false)
            assertTrue(value.all { it.isLetterOrDigit() })
        }
    }

    @Test fun strengthIsBoundedNullSafe() {
        listOf("", "a", "P@ssw0rd!P@ssw0rd!", "\uD83D\uDE00\uD83D\uDE00\uD83D\uDE00\uD83D\uDE00").forEach {
            val s = PasswordStrength.of(it)
            assertTrue(s.level in 0..4)
            assertFalse(s.bits < 0)
        }
    }
}
