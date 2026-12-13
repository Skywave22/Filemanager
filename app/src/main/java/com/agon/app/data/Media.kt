package com.agon.app.data

import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.LruCache
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Content URIs can be played without importing a second copy of a large video. */
data class VideoItem @JvmOverloads constructor(val node: Node, val uri: Uri, val folder: String, val file: File? = null, val duration: Long = 0L, val audio: Boolean = node.type==Kind.Audio) {
    companion object {
        fun local(file: File, node: Node) = VideoItem(node, Uri.fromFile(file),node.parent.substringAfterLast('/').ifBlank { "Zipvale files" },file)
        fun document(doc:DeviceItem, parent: String) = VideoItem(doc.node,doc.uri,parent)
    }
}

fun playTime(millis: Long): String {
    val seconds=millis.coerceAtLeast(0)/1000
    return if (seconds>=3600) String.format(Locale.US,"%d:%02d:%02d",seconds/3600,seconds/60%60,seconds%60)
    else String.format(Locale.US,"%d:%02d",seconds/60,seconds%60)
}

fun Context.videoPermission(): Int {
    fun granted(name:String) = checkSelfPermission(name)==PackageManager.PERMISSION_GRANTED
    return when {
        granted(if (Build.VERSION.SDK_INT>=33) android.Manifest.permission.READ_MEDIA_VIDEO else android.Manifest.permission.READ_EXTERNAL_STORAGE) -> 2
        Build.VERSION.SDK_INT>=34 && granted(android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> 1
        else -> 0
    }
}

fun Context.clipFrom(uri:Uri):VideoItem {
    if(uri.scheme!="content" || uri.authority=="$packageName.files") throw IOException("Choose a video using the file picker.")
    var title = uri.lastPathSegment?.substringAfterLast('/') ?: "Video"
    var bytes = -1L
    runCatching {
        contentResolver.queryDocument(uri,arrayOf(OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE))?.use { cursor ->
            if (cursor.moveToFirst()) {
                if(!cursor.isNull(0)) title=cursor.getString(0)
                if(cursor.columnCount>1 && !cursor.isNull(1)) bytes=cursor.getLong(1)
            }
        }
    }
    val node=Node(cleanName(title),false,bytes)
    val audio=node.type==Kind.Audio || runCatching { contentResolver.getType(uri)?.startsWith("audio/")==true }.getOrDefault(false)
    return VideoItem(node,uri,"On device",audio=audio)
}

/** Retain unindexed files found by the file browser, but also include removable volumes,
 * selected-media grants, extensionless indexed videos, and linked document trees. */
suspend fun Library.movies(context:Context, nodes:List<Node>, hidden:Boolean, full:Boolean):List<VideoItem> {
    val coroutine=currentCoroutineContext()
    val found=LinkedHashMap<String,VideoItem>()
    val physical=HashSet<String>()
    for (node in nodes) {
        val file=file(node.path)
        val clip=VideoItem.local(file,node)
        physical+=file.absolutePath
        found[clip.uri.toString()]=clip
    }
    val files=MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    val columns=arrayOf(MediaStore.Video.Media._ID,MediaStore.Video.Media.DISPLAY_NAME,MediaStore.Video.Media.SIZE,
        MediaStore.Video.Media.DATE_MODIFIED,MediaStore.Video.Media.DURATION,MediaStore.Video.Media.DATA)
    if (full || context.videoPermission()>0) {
        try {
            context.contentResolver.query(files,columns,null,null,"date_modified DESC")?.use { c ->
                while(c.moveToNext()) {
                    coroutine.ensureActive()
                    val name=c.getString(1) ?: continue
                    val path=c.getString(5)
                    if (!hidden && (isHidden(name) || path?.let(::isHidden)==true)) continue
                    val uri=ContentUris.withAppendedId(files,c.getLong(0))
                    val direct=path?.let(::File)
                    val fileKey=direct?.let { Uri.fromFile(it).toString() }
                    val length=c.getLong(4).coerceAtLeast(0)
                    val existing=found[fileKey]
                    if(existing!=null) {
                        found[existing.uri.toString()]=existing.copy(duration=length)
                    } else {
                        if (path!=null && !physical.add(path)) continue
                        val node=Node(cleanName(name),false,if(c.isNull(2)) -1L else c.getLong(2),c.getLong(3)*1000L)
                        found[uri.toString()]=VideoItem(node,uri,direct?.parentFile?.name ?: "Device videos",duration=length)
                    }
                }
            }
        } catch (_: SecurityException) { /* A partial media grant may have been revoked. */ }
        catch (_: IllegalArgumentException) { /* Some providers don't expose all media columns. */ }
    }
    val seen=HashSet<String>()
    val pending=ArrayDeque<DeviceFolder>()
    pending.addAll(runCatching { device.linked() }.getOrDefault(emptyList()))
    val root=runCatching {file(INTERNAL).absolutePath}.getOrDefault("")
    while (pending.isNotEmpty()) {
        coroutine.ensureActive()
        val folder=pending.removeFirst()
        val id=DocumentsContract.getDocumentId(folder.uri)
        if (!seen.add("${folder.uri.authority}:$id")) continue
        if (full && folder.uri.authority=="com.android.externalstorage.documents" && id.startsWith("primary:")) continue
        val children=try { device.list(folder) } catch (_: IOException) { continue } catch (_:SecurityException) { continue } catch (_:IllegalArgumentException) { continue }
        for (doc in children) {
            coroutine.ensureActive()
            if (!hidden && doc.node.name.startsWith('.')) continue
            if (doc.node.folder) {pending.add(doc.folder);continue}
            if (doc.node.type!=Kind.Video && !doc.videoMime) continue
            val documentId=DocumentsContract.getDocumentId(doc.uri)
            val unique="${doc.uri.authority}:$documentId"
            if (!seen.add(unique)) continue
            if (doc.uri.authority=="com.android.externalstorage.documents") {
                val volume=documentId.substringBefore(':')
                val base=if(volume=="primary") root else "/storage/$volume"
                if (!physical.add("$base/${documentId.substringAfter(':')}")) continue
            }
            found[doc.uri.toString()]=VideoItem.document(doc,folder.name)
        }
    }
    return found.values.sortedByDescending { it.node.time }
}

object Frames {
    private val worker=Dispatchers.IO.limitedParallelism(2)
    private val cache=object: LruCache<String,Bitmap>(8*1024*1024) {
        override fun sizeOf(key:String,value:Bitmap)=value.byteCount
    }
    private val lengths=LruCache<String,Long>(600)
    fun clear() {cache.evictAll();lengths.evictAll()}
    suspend fun load(context:Context, clip:VideoItem):Pair<Bitmap?,Long> = withContext(worker) {
        val key="${clip.uri}:${clip.node.time}:${clip.node.bytes}"
        val stored=cache.get(key)
        if(stored!=null) return@withContext stored to (lengths.get(key) ?: clip.duration)
        var frame:Bitmap?=null
        var duration=clip.duration
        if (Build.VERSION.SDK_INT>=29 && clip.uri.scheme=="content" && duration>0) {
            val poster=runCatching {context.contentResolver.loadThumbnail(clip.uri,android.util.Size(352,264),null)}.getOrNull()
            if (poster!=null) {
                cache.put(key,poster);lengths.put(key,duration)
                return@withContext poster to duration
            }
        }
        val reader=MediaMetadataRetriever()
        try {
            if (clip.file!=null) reader.setDataSource(clip.file.absolutePath) else reader.setDataSource(context,clip.uri)
            if(duration<=0L) duration=reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            lengths.put(key,duration)
            val whenUs=if (duration>0) minOf(1000L,duration/6)*1000 else -1
            frame=if (Build.VERSION.SDK_INT>=27) reader.getScaledFrameAtTime(whenUs,MediaMetadataRetriever.OPTION_CLOSEST_SYNC,352,264)
            else reader.getFrameAtTime(whenUs,MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { image ->
                val scale=minOf(1f,352f/maxOf(image.width,image.height))
                Bitmap.createScaledBitmap(image,(image.width*scale).toInt().coerceAtLeast(1),(image.height*scale).toInt().coerceAtLeast(1),true)
            }
            frame?.let { cache.put(key,it) }
        } catch (_:Exception) { /* The player may still decode a file with no preview frame. */ }
        catch (_:OutOfMemoryError) {clear()}
        finally { runCatching {reader.release()} }
        frame to duration
    }
}
