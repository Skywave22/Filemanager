package com.agon.app.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Build
import android.util.LruCache
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.lingala.zip4j.ZipFile

/** Bounded local decoding. No network, thumbnail files, or decrypted image disk cache. */
object Pictures {
    private val worker = Dispatchers.IO.limitedParallelism(2)
    private val thumbnails = object : LruCache<String, Bitmap>(6 * MIB.toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    fun clear() { thumbnails.evictAll() }
    private fun decode(file: File, bytes: ByteArray?, edge: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                val source = if (bytes == null) ImageDecoder.createSource(file) else ImageDecoder.createSource(ByteBuffer.wrap(bytes))
                return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    val w = info.size.width
                    val h = info.size.height
                    val large = maxOf(w, h)
                    if (large > edge) {
                        decoder.setTargetSize((w.toLong() * edge / large).toInt().coerceAtLeast(1), (h.toLong() * edge / large).toInt().coerceAtLeast(1))
                    }
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            } catch (_: IOException) {
                // Some providers can't supply an ImageDecoder-compatible file descriptor.
            }
        }
        val options = BitmapFactory.Options().also { it.inJustDecodeBounds = true; it.inSampleSize = 1 }
        fun decodeBitmap() = if (bytes != null) BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) else BitmapFactory.decodeFile(file.path, options)
        decodeBitmap()
        if (options.outWidth < 1 || options.outHeight < 1) return null
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > edge) options.inSampleSize *= 2
        options.inJustDecodeBounds = false
        return decodeBitmap()
    }
    private fun zipImage(source: File, node: Node): ByteArray? {
        ZipFile(source).use { zip ->
            val header = zip.getFileHeader(node.path) ?: return null
            if (header.isEncrypted || header.uncompressedSize != node.bytes) return null
            val bytes = ByteArray(node.bytes.toInt())
            DataInputStream(zip.getInputStream(header)).use {
                it.readFully(bytes)
                if (it.read() != -1) return null
            }
            return bytes
        }
    }
    suspend fun thumbnail(node: Node, file: File?, book: Book?): Bitmap? = withContext(worker) {
        val source = file ?: book?.source ?: return@withContext null
        if (file == null && (book == null || book.locked || book.files.size > 800 || book.parts.size != 1 ||
                source.extension.lowercase() !in zipTypes || node.bytes !in 1..4*MIB)) return@withContext null
        val key = "${source.path}:${source.lastModified()}:${node.path}:${node.bytes}" + if (file == null) ":entry" else ""
        thumbnails.get(key)?.let { return@withContext it }
        try {
            val bytes = if (file == null) zipImage(source, node) ?: return@withContext null else null
            decode(source, bytes, 220)?.also { thumbnails.put(key, it) }
        } catch (_: Exception) { null }
        catch (_: OutOfMemoryError) { clear(); null }
    }
    suspend fun open(file: File, memory: ByteArray?): Bitmap = withContext(worker) {
        decode(file, memory, 2304) ?: throw IOException("Unsupported image")
    }
}
