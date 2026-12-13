package com.agon.app.ui.screens

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.agon.app.data.*
import com.agon.app.ui.components.*
import com.agon.app.viewmodel.*
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
private fun Zoom(content: @Composable () -> Unit) {
    var factor by remember {mutableFloatStateOf(1f)}
    var offset by remember {mutableStateOf(Offset.Zero)}
    Box(Modifier.fillMaxSize().graphicsLayer { clip=true }.pointerInput(Unit) {
        detectTransformGestures { _,pan,zoom,_ ->
            factor=(factor*zoom).coerceIn(1f,6f)
            val dx=(factor-1)*size.width/2; val dy=(factor-1)*size.height/2
            offset=Offset((offset.x+pan.x).coerceIn(-dx,dx),(offset.y+pan.y).coerceIn(-dy,dy))
        }
    },contentAlignment=Alignment.Center) {
        Box(Modifier.fillMaxSize().graphicsLayer { scaleX=factor; scaleY=factor; translationX=offset.x; translationY=offset.y },contentAlignment=Alignment.Center) { content() }
    }
}

@Composable
fun PreviewScreen(vm: ValeModel, p: Page.Viewer) {
    val file=p.file
    val node=remember(p) {Node(file.name,false,p.memory?.size?.toLong() ?: file.length(),file.lastModified())}
    val local=vm.lib.local(file)
    var error by remember {mutableStateOf(false)}
    var text by remember {mutableStateOf<String?>(null)}
    var shortened by remember {mutableStateOf(false)}
    var page by rememberSaveable {mutableIntStateOf(0)}
    var total by remember {mutableIntStateOf(0)}
    var image by remember {mutableStateOf<Bitmap?>(null)}
    val isText=node.ext in textTypes
    val shown = image
    LaunchedEffect(file,page) {
        error=false
        try {
            when {
                isText -> {
                    val data=withContext(Dispatchers.IO) {
                        (p.memory?.inputStream()?.bufferedReader() ?: file.bufferedReader()).use { reader ->
                            val chars=CharArray(262144); var used=0
                            while (used<chars.size) { val n=reader.read(chars,used,chars.size-used); if(n<0) break; used+=n }
                            String(chars,0,used) to (reader.read()>=0)
                        }
                    }
                    text=data.first; shortened=data.second
                }
                node.type==Kind.Image -> image=Pictures.open(file,p.memory)
                node.ext=="pdf" -> {
                    image=null
                    val result=withContext(Dispatchers.IO) {
                        ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                            PdfRenderer(fd).use { pdf ->
                                pdf.openPage(page).use { sheet ->
                                    val scale=2048f / maxOf(sheet.width,sheet.height)
                                    val bmp=Bitmap.createBitmap((sheet.width*scale).toInt().coerceAtLeast(1),(sheet.height*scale).toInt().coerceAtLeast(1),Bitmap.Config.ARGB_8888)
                                    bmp.eraseColor(android.graphics.Color.WHITE)
                                    sheet.render(bmp,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                    bmp to pdf.pageCount
                                }
                            }
                        }
                    }
                    image=result.first; total=result.second
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { error=true }
        catch (_: LinkageError) { error=true }
        catch (_: OutOfMemoryError) { Pictures.clear(); error=true }
    }
    Column(Modifier.fillMaxSize()) {
        Top(file.name,vm::back) {
            if (isText && local && !shortened && text!=null) Tool(Icons.Outlined.Edit,"Edit text") { vm.panel=Panel.Editor(above(vm.lib.key(file)),file.name,text.orEmpty(),node.time) }
            Tool(Icons.Outlined.Share,"Share") {vm.useViewer(p)}
        }
        Box(Modifier.fillMaxWidth().weight(1f).background(colors.surfaceContainerLow)) {
            when {
                error -> EmptyState(Art.Error,"Preview unavailable","This file may be damaged or need a different viewer.")
                isText -> if (text==null) Loading() else DocumentView(node.ext,text.orEmpty(),shortened)
                node.ext=="apk" -> ApkViewer(file) { vm.archive(file) }
                node.type==Kind.Image -> if (shown==null) Loading() else Zoom { Image(shown.asImageBitmap(),node.name,Modifier.fillMaxSize()) }
                node.ext=="pdf" -> if (shown==null) Loading() else key(page) { Zoom { Image(shown.asImageBitmap(),"Page ${page+1}",Modifier.fillMaxSize().padding(12.dp)) } }
                else -> Column(Modifier.fillMaxSize(),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
                    FileArt(node,size=76.dp); Spacer(Modifier.height(20.dp)); Text(node.typeName,style=fonts.titleLarge)
                    Text(sizeText(node.bytes),style=fonts.bodyMedium,color=colors.onSurfaceVariant)
                }
            }
        }
        if (total>1) Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically) {
            IconButton({page--},enabled=page>0) { Icon(Icons.Outlined.ChevronLeft,"Previous page") }
            Text("${page+1} of $total",style=fonts.labelMedium)
            IconButton({page++},enabled=page+1<total) { Icon(Icons.Outlined.ChevronRight,"Next page") }
        }
        Footer {
            SolidButton("Open with",Modifier.weight(1f),icon=Icons.AutoMirrored.Outlined.OpenInNew,soft=true) {vm.useViewer(p,external=true)}
            SolidButton("Save as",Modifier.weight(1f),icon=Icons.Outlined.SaveAlt) {vm.useViewer(p,save=true)}
        }
    }
}
