package com.agon.app.data

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.CRC32

fun hashFile(file:File, work:Work):Pair<String,String> {
    val sha=MessageDigest.getInstance("SHA-256")
    val crc=CRC32()
    val size=file.length()
    val time=file.lastModified()
    work.file(file.name)
    val total=file.inputStream().use { input ->
        work.transfer(input::read) {buffer,n-> sha.update(buffer,0,n);crc.update(buffer,0,n)}
    }
    if (size!=total || time!=file.lastModified()) throw IOException("File changed while reading ${file.name}.")
    val hex=sha.digest().joinToString("") { (it.toInt() and 255).toString(16).padStart(2,'0') }
    return hex to crc.value.toString(16).padStart(8,'0')
}

fun duplicateSets(files:List<Node>, resolve:(String)->File, work:Work):List<List<Node>> {
    val candidates=files.filter { !it.folder && it.bytes>0 }.distinctBy { it.path }.groupBy {it.bytes}.values.filter {it.size>1}
    work.start(candidates.sumOf {group -> group.sumOf {it.bytes}})
    val results=mutableListOf<List<Node>>()
    for (group in candidates) {
        val matches=linkedMapOf<String,MutableList<Node>>()
        for (node in group) {
            work.tick()
            val file=resolve(node.path)
            if (!file.isFile || file.length()!=node.bytes || !file.canRead()) continue
            val sha=try {hashFile(file,work).first} catch (_:IOException) {continue}
            matches.getOrPut(sha) {mutableListOf()}.add(node)
        }
        matches.values.filterTo(results) {it.size>1}
    }
    return results.sortedByDescending { (it.size-1)*it.first().bytes }
}
