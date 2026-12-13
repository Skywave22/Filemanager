package com.agon.app.data

import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.charset.Charset
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import net.lingala.zip4j.util.Zip4jUtil

/** Reconstruct a lost directory from local headers. Only complete, CRC-verified entries
 * from a single unencrypted ZIP are accepted. The source is never opened for writing. */
internal object ZipRecovery {
    private const val LOCAL = 0x04034b50L
    private const val DESCRIPTOR = 0x08074b50L
    private const val ZIP64 = 0xffffffffL
    private class Broken : Exception()
    private fun RandomAccessFile.u16() = java.lang.Short.reverseBytes(readShort()).toInt() and 65535
    private fun RandomAccessFile.u32() = Integer.reverseBytes(readInt()).toLong() and ZIP64
    private fun RandomAccessFile.u64() = java.lang.Long.reverseBytes(readLong()).also { if (it<0) throw Broken() }

    private fun RandomAccessFile.find(start:Long, signature:Long, buffer:ByteArray, work:Work):Long {
        var pos=start
        val end=length()
        val third=(signature shr 16).toByte()
        val fourth=(signature shr 24).toByte()
        while (pos<=end-4) {
            work.tick(); seek(pos)
            val n=read(buffer)
            if(n<4) break
            for (i in 0..n-4) if (buffer[i]==80.toByte() && buffer[i+1]==75.toByte() && buffer[i+2]==third && buffer[i+3]==fourth) return pos+i
            pos+=n-3
        }
        return -1L
    }

    fun recover(source:File, directory:File, work:Work):Int {
        directory.ensureDir()
        work.start(limit=(directory.usableSpace-16*MIB).coerceAtLeast(0))
        val input=ByteArray(65536)
        val output=ByteArray(65536)
        val temp=File.createTempFile("recover", ".part",directory.parentFile)
        var recovered=0
        var scanned=0
        val dates=mutableListOf<Pair<File,Long>>()
        try {
            RandomAccessFile(source,"r").use { file ->
                var cursor=0L
                val length=file.length()
                while(cursor<length) {
                    val begin=file.find(cursor,LOCAL,input,work)
                    if(begin<0 || begin>length-30) break
                    if(++scanned>MAX_ITEMS) throw IOException("Too many records to repair safely.")
                    cursor=begin+4
                    try {
                        file.seek(cursor)
                        val version=file.u16()
                        val flags=file.u16()
                        val method=file.u16()
                        val stamp=file.u32()
                        val crcHeader=file.u32()
                        var packed=file.u32()
                        var raw=file.u32()
                        val nameLength=file.u16()
                        val extraLength=file.u16()
                        val data=begin+30+nameLength+extraLength
                        if(version !in 10..63 || nameLength !in 1..4096 || data>length) continue
                        if(flags and 0x41!=0 || method==99) throw IOException("Repair supports unencrypted ZIP files only. The original is unchanged.")
                        val nameBytes=ByteArray(nameLength).also(file::readFully)
                        val utf8=nameBytes.toString(Charsets.UTF_8)
                        val name=if(flags and 0x800==0 && '\uFFFD' in utf8) {
                            runCatching {nameBytes.toString(Charset.forName("IBM437"))}.getOrNull() ?: continue
                        } else utf8
                        val path=try {safeEntry(name)} catch (_:IOException) {continue}
                        if(path.isEmpty() || '\uFFFD' in path) continue
                        val extended=raw==ZIP64 || packed==ZIP64
                        if(extended) {
                            while(file.filePointer+4<=data) {
                                val tag=file.u16();val count=file.u16();val next=file.filePointer+count
                                if(next>data) throw Broken()
                                if(tag==1) {
                                    if(raw==ZIP64) raw=file.u64()
                                    if(packed==ZIP64) packed=file.u64()
                                    break
                                }
                                file.seek(next)
                            }
                        }
                        val descriptor=flags and 8!=0
                        if(packed>0 && packed<=length-data) cursor=data+packed
                        val dest=directory.checkedChild(path)
                        val time=runCatching {Zip4jUtil.dosToExtendedEpochTme(stamp)}.getOrDefault(0L)
                        if(name.endsWith('/') || name.endsWith('\\')) {
                            if (!dest.isFile) dates+=dest.ensureDir() to time
                            continue
                        }
                        if(method!=0 && method!=8 || dest.exists()) continue
                        work.file(dest.name)
                        val checksum=CRC32()
                        var written=0L
                        if(method==0 && descriptor && packed==0L) {
                            val marker=file.find(data,DESCRIPTOR,input,work)
                            if(marker<0) throw Broken()
                            packed=marker-data
                        }
                        file.seek(data)
                        temp.outputStream().buffered().use { sink ->
                            fun append(block:ByteArray,n:Int) {
                                if(!descriptor && written+n>raw) throw Broken()
                                work.tick(n);checksum.update(block,0,n);sink.write(block,0,n);written+=n
                            }
                            if(method==0) {
                                if(packed>length-data) throw Broken()
                                var remaining=packed
                                while(remaining>0) {
                                    val n=file.read(input,0,minOf(remaining,input.size.toLong()).toInt())
                                    if(n<=0) throw Broken()
                                    append(input,n);remaining-=n
                                }
                            } else {
                                val inflater=Inflater(true)
                                try {
                                    while(!inflater.finished()) {
                                        if(inflater.needsInput()) {
                                            val n=file.read(input)
                                            if(n<=0) throw Broken()
                                            inflater.setInput(input,0,n)
                                        }
                                        val n=inflater.inflate(output)
                                        if(n>0) append(output,n)
                                        else if(!inflater.needsInput() && !inflater.finished()) throw Broken()
                                    }
                                    val consumed=inflater.bytesRead
                                    if(!descriptor && consumed!=packed) throw Broken()
                                    packed=consumed
                                } catch (_:DataFormatException) {throw Broken()} finally {inflater.end()}
                            }
                        }
                        cursor=data+packed
                        val expected=if(descriptor) {
                            file.seek(cursor)
                            val value=file.u32().let {if(it==DESCRIPTOR) file.u32() else it}
                            val compressed=if(extended) file.u64() else file.u32()
                            raw=if(extended) file.u64() else file.u32()
                            if(compressed!=packed) throw Broken()
                            cursor=file.filePointer
                            value
                        } else crcHeader
                        if(checksum.value!=expected || written!=raw) continue
                        dest.parentFile?.ensureDir()
                        if(!temp.renameTo(dest)) throw IOException("Unable to save a recovered file.")
                        if(time>0) dest.setLastModified(time)
                        recovered++
                    } catch (_:Broken) {
                        // Continue searching independently; damage to one record need not lose later ones.
                    } catch (_:EOFException) { cursor=begin+4 }
                }
            }
        } finally {temp.delete()}
        dates.asReversed().forEach { (dir,time) -> if(time>0) dir.setLastModified(time) }
        if (recovered==0) throw IOException("No complete ZIP entries passed CRC32 verification. The original is unchanged.")
        return recovered
    }
}
