package com.agon.app.data

import android.content.Context
import kotlin.math.ln
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.io.IOException
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Password strength for the create-archive flow.
 *
 * Deliberately simple and honest: length dominates, character variety adds, repeated
 * or sequential runs subtract. It is guidance, not a guarantee — the UI says so.
 */
data class PasswordStrength(val score: Int, val label: String, val bits: Double) {
    val level get() = score.coerceIn(0, 4)
    companion object {
        private const val POOL_LOWER = 26.0
        private const val POOL_UPPER = 26.0
        private const val POOL_DIGIT = 10.0
        private const val POOL_SYMBOL = 33.0

        fun of(password: String): PasswordStrength {
            if (password.isEmpty()) return PasswordStrength(0, "Empty", 0.0)
            var pool = 0.0
            if (password.any { it in 'a'..'z' }) pool += POOL_LOWER
            if (password.any { it in 'A'..'Z' }) pool += POOL_UPPER
            if (password.any { it.isDigit() }) pool += POOL_DIGIT
            if (password.any { !it.isLetterOrDigit() }) pool += POOL_SYMBOL
            if (pool == 0.0) pool = POOL_LOWER
            // Count characters a pattern-guessing attacker would never have to try:
            // the tail of a repeated character run (aaaa) or a sequential run
            // (abcd, 9876). Only the first two characters of a pattern are "paid for".
            var free = 0
            for (i in 2 until password.length) {
                val a = password[i - 2].code
                val b = password[i - 1].code
                val c = password[i].code
                if ((a == b && b == c) || (b - a == 1 && c - b == 1) || (a - b == 1 && b - c == 1)) free++
            }
            val effective = password.length - free
            var bits = effective * (ln(pool) / ln(2.0))
            if (password.lowercase() in common) bits = minOf(bits, 12.0)
            val score = when {
                bits < 28 -> 0
                bits < 45 -> 1
                bits < 64 -> 2
                bits < 90 -> 3
                else -> 4
            }
            val label = when (score) {
                0 -> "Very weak"; 1 -> "Weak"; 2 -> "Fair"; 3 -> "Strong"; else -> "Very strong"
            }
            return PasswordStrength(score, label, bits)
        }

        private val common = setOf(
            "password", "123456", "12345678", "qwerty", "abc123", "letmein", "welcome",
            "admin", "iloveyou", "monkey", "dragon", "111111", "000000", "zaq12wsx"
        )
    }
}

/**
 * Cryptographically secure password generator using [SecureRandom] with rejection
 * sampling so every character is uniformly distributed (no modulo bias).
 */
object PasswordGenerator {
    private const val LOWER = "abcdefghijkmnopqrstuvwxyz" // no l: ambiguous
    private const val UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ" // no I/O
    private const val DIGITS = "23456789"                // no 0/1
    private const val SYMBOLS = "!@#\$%^&*-_=+?"

    fun generate(length: Int = 20, symbols: Boolean = true): String {
        val alphabet = LOWER + UPPER + DIGITS + if (symbols) SYMBOLS else ""
        val random = SecureRandom()
        val out = StringBuilder(length)
        // Guarantee one of each class so the result always matches typical policies.
        val required = buildList {
            add(LOWER.random(random)); add(UPPER.random(random)); add(DIGITS.random(random))
            if (symbols) add(SYMBOLS.random(random))
        }
        required.forEach { out.append(it) }
        while (out.length < length) out.append(alphabet.random(random))
        return out.toString().toList().shuffled(random).joinToString("")
    }

    private fun String.random(random: SecureRandom): Char {
        // Rejection sampling: discard values that would bias the distribution.
        val limit = 256 - (256 % length)
        while (true) {
            val value = random.nextInt(256)
            if (value < limit) return this[value % length]
        }
    }
}

/**
 * Encrypted password vault.
 *
 * A 256-bit AES-GCM key lives in the Android Keystore and never leaves it; the
 * entry table is one small JSON blob encrypted with a fresh IV on every save.
 * There is no plaintext password anywhere on disk, and no password is ever logged.
 *
 * If the Keystore key is invalidated (device reset, app data partially cleared), the
 * vault reports itself as unavailable and offers to reset rather than crashing.
 */
class PasswordVault(context: Context) {
    private val file = File(context.filesDir, "vault.bin")
    private val random = SecureRandom()
    private val store get() = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private fun key(create: Boolean): SecretKey? {
        val ks = store
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        if (!create) return null
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    private fun read(): MutableMap<String, String> {
        if (!file.isFile) return mutableMapOf()
        return try {
            val bytes = file.readBytes()
            if (bytes.size < 13) return mutableMapOf()
            val iv = bytes.copyOfRange(0, 12)
            val body = bytes.copyOfRange(12, bytes.size)
            val key = key(false) ?: return mutableMapOf()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            val plain = cipher.doFinal(body).toString(Charsets.UTF_8)
            decode(plain)
        } catch (_: Exception) {
            // Tampered, or the Keystore key was invalidated. Never half-trust the data.
            mutableMapOf()
        }
    }

    private fun write(entries: Map<String, String>) {
        if (entries.isEmpty()) { file.delete(); return }
        val key = key(true) ?: throw IOException("Secure storage is unavailable on this device.")
        val iv = ByteArray(12).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val body = cipher.doFinal(encode(entries).toByteArray(Charsets.UTF_8))
        val temp = File(file.parentFile, "vault.tmp")
        temp.writeBytes(iv + body)
        if (!temp.renameTo(file)) throw IOException("Could not save the vault.")
    }

    fun names(): List<String> = read().keys.sortedBy { it.lowercase() }
    fun get(name: String): String? = read()[name]
    fun contains(name: String) = read().containsKey(name)

    fun put(name: String, password: String) {
        if (name.isBlank() || password.isEmpty()) return
        write(read().apply { put(name, password) })
    }

    fun remove(name: String) { write(read().apply { remove(name) }) }
    fun clear() { file.delete() }

    /** True when an encrypted vault file exists but cannot be read (key lost or data damaged). */
    fun broken() = file.isFile && read().isEmpty()

    val available get() = runCatching { key(true) != null }.getOrDefault(false)

    // Tiny bounded serialiser: entry names and passwords are length-prefixed so any
    // character (including newlines and emoji) round-trips without escaping rules.
    private fun encode(entries: Map<String, String>): String = buildString {
        append(entries.size).append('\n')
        entries.forEach { (k, v) -> append(k.length).append(':').append(k).append(v.length).append(':').append(v) }
    }

    private fun decode(text: String): MutableMap<String, String> {
        val result = mutableMapOf<String, String>()
        var index = text.indexOf('\n')
        if (index < 0) return result
        val count = text.substring(0, index).toIntOrNull() ?: return result
        index++
        repeat(count) {
            val colon = text.indexOf(':', index)
            if (colon < 0) return result
            val nameLength = text.substring(index, colon).toIntOrNull() ?: return result
            index = colon + 1
            val name = text.substring(index, index + nameLength)
            index += nameLength
            val valueColon = text.indexOf(':', index)
            if (valueColon < 0) return result
            val valueLength = text.substring(index, valueColon).toIntOrNull() ?: return result
            index = valueColon + 1
            result[name] = text.substring(index, index + valueLength)
            index += valueLength
        }
        return result
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val ALIAS = "zipvale.password.vault"
    }
}
