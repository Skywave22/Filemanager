package com.agon.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.agon.app.data.*
import com.agon.app.ui.components.*
import com.agon.app.viewmodel.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun StorageLocations(vm: ValeModel,compact:Boolean=false) {
    val disk=vm.snapshot.volume
    val count=vm.snapshot.fileCount
    GroupHeader("Storage", "Link folder", Icons.Outlined.Add, vm::linkFolder)
    GroupCard(Modifier.padding(top=7.dp)) {
        StorageRow(compact,"Internal storage", if (disk.total>0) "${sizeText(disk.used)} of ${sizeText(disk.total)} used" else "View storage details", vm::openStorage) {
            SpaceRing(disk)
        }
        HorizontalDivider(Modifier.padding(start=83.dp,end=18.dp),thickness=.8.dp,color=colors.outlineVariant)
        StorageRow(compact,"Zipvale files",if(count==0) "Private app storage" else "${fileCount(count)} in private storage",{vm.goToFolder("")}) {
            Box(Modifier.size(50.dp).background(colors.primaryContainer,CircleShape),contentAlignment=Alignment.Center) {
                Icon(Icons.Outlined.FolderSpecial,null,Modifier.size(26.dp),colors.primary)
            }
        }
    }
}

@Composable
private fun StorageRow(compact:Boolean,title:String, detail:String, open:()->Unit, art:@Composable ()->Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick=open).heightIn(min=if(compact) 71.dp else 79.dp).padding(horizontal=16.dp,vertical=if(compact) 9.dp else 12.dp),verticalAlignment=Alignment.CenterVertically) {
        Box(Modifier.size(52.dp),contentAlignment=Alignment.Center) {art()}
        Spacer(Modifier.width(15.dp))
        Column(Modifier.weight(1f).padding(end=5.dp)) {
            Text(title,style=fonts.titleMedium,fontSize=16.sp,fontWeight=FontWeight.Bold)
            Spacer(Modifier.height(4.dp));Text(detail,color=colors.onSurfaceVariant,style=fonts.bodySmall)
        }
        Line(Mark.Arrow,18.dp,colors.outline,stroke=2.1f)
    }
}

@Composable
fun SpaceRing(disk:Volume) {
    val track=colors.surfaceVariant
    val tint=colors.primary
    val fraction by animateFloatAsState(disk.ratio, tween(380),label="Space used")
    Box(Modifier.size(52.dp),contentAlignment=Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(3.dp)) {
            val stroke=Stroke(5.2.dp.toPx(),cap=StrokeCap.Round)
            drawCircle(track,style=stroke)
            if (fraction>0) drawArc(Brush.linearGradient(listOf(Color(0xFF9CCD4F),tint,Color(0xFF7CC677))),-90f,360*fraction,false,style=stroke)
        }
        Text(if(disk.total>0) "${(disk.ratio*100).roundToInt()}%" else "–",style=fonts.labelMedium,fontWeight=FontWeight.Bold,letterSpacing=(-.45).sp,maxLines=1)
    }
}

@Composable
fun StorageSwitch(vm: ValeModel, device: Boolean) {
    Row(Modifier.fillMaxWidth().padding(horizontal=18.dp,vertical=4.dp).background(colors.surface,corners).border(.75.dp,colors.outlineVariant,corners).padding(4.dp)) {
        listOf("Zipvale files", "On device").forEachIndexed { i, title ->
            val active = (i==1)==device
            Row(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(if(active) colors.primaryContainer else Color.Transparent)
                .clickable(enabled=!active) { if (i==1 && vm.allAccess) vm.goToFolder(INTERNAL) else if (i==1) vm.show(Page.Device()) else vm.goToFolder("") }.padding(vertical=11.dp),
                verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.Center) {
                val tint = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant
                Icon(if(i==0) Icons.Outlined.FolderOpen else Icons.Outlined.Smartphone, null,Modifier.size(19.dp),tint)
                Spacer(Modifier.width(7.dp)); Text(title,style=fonts.titleSmall,color=tint,maxLines=1,overflow=TextOverflow.Ellipsis)
            }
        }
        Tool(Icons.Outlined.Link,"Linked folders",colors.onSurfaceVariant) {vm.show(Page.Device())}
    }
}

@Composable
private fun DeviceHub(vm: ValeModel, page: Page.Device) {
    val links by produceState<Result<List<DeviceFolder>>?>(null, page.version, vm.storageVersion) {
        value = withContext(Dispatchers.IO) {runCatching {vm.lib.device.linked()}}
    }
    Column(Modifier.fillMaxSize()) {
        Top("Files") {
            Tool(Icons.Outlined.Search,"Search files",action=vm::search)
            Tool(Icons.Outlined.Add,"New file or folder",colors.primary) {vm.panel=Panel.New(vm.startDirectory)}
        }
        LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=30.dp)) {
            item { StorageLocations(vm) }
            if (!links?.getOrNull().isNullOrEmpty()) item { Spacer(Modifier.height(12.dp)); Section("Linked folders") }
            when {
                links == null -> item {Box(Modifier.fillMaxWidth().height(120.dp)) {Loading()} }
                links?.isFailure == true -> item {ActionRow(Icons.Outlined.Refresh,"Try loading folders again") {page.version++}}
                links?.getOrNull().isNullOrEmpty() -> Unit
                else -> items(links?.getOrNull().orEmpty(),key={it.address}) { folder ->
                    Row(Modifier.fillMaxWidth().clickable {vm.show(Page.Device(folder))}.padding(start=18.dp,end=10.dp,top=10.dp,bottom=10.dp),verticalAlignment=Alignment.CenterVertically) {
                        FileArt(Node(folder.name,true,0)); Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(folder.name,style=fonts.titleMedium,maxLines=1,overflow=TextOverflow.Ellipsis)
                            Text("Device folder",style=fonts.bodySmall,color=colors.onSurfaceVariant)
                        }
                        Tool(Icons.Outlined.LinkOff,"Unlink ${folder.name}",colors.onSurfaceVariant) { vm.unlink(folder,page) }
                    }
                }
            }
            item {
                Spacer(Modifier.height(18.dp)); Section("File tools")
                GroupCard(Modifier.padding(top=7.dp)) {
                    ActionRow(Icons.Outlined.InsertDriveFile,"Open files","Import a copy from your device",true) {vm.pickDevice()}
                    ActionRow(Icons.Outlined.FileDownload,"Downloads",next=true) {vm.shortcut(0)}
                    ActionRow(Icons.Outlined.FolderZip,"Archives",next=true) {vm.shortcut(1)}
                    ActionRow(Icons.Outlined.VideoLibrary,"Videos",next=true) {vm.shortcut(5)}
                    ActionRow(Icons.Outlined.SdStorage,"Link an SD card folder","Select a folder on removable storage",true,onClick=vm::linkFolder)
                    ActionRow(Icons.Outlined.DriveFolderUpload,"Import a folder",next=true,onClick=vm::pickFolder)
                    ActionRow(Icons.Outlined.Apps,"Back up apps",next=true) {vm.show(Page.Packages())}
                }
            }
        }
    }
}

@Composable
fun DeviceScreen(vm: ValeModel, page: Page.Device) {
    val location = page.folder
    if (location==null) { DeviceHub(vm,page); return }
    val result by produceState<Result<Map<String,DeviceItem>>?>(null,location,page.version,vm.storageVersion) {
        value=withContext(Dispatchers.IO) {runCatching {vm.lib.device.list(location).associateBy { it.node.path }}}
    }
    val byPath=result?.getOrNull().orEmpty()
    val query=page.query
    val options=vm.prefs
    val sorted by produceState<List<Node>?>(null,byPath,options,query) {
        value=withContext(Dispatchers.Default) {
            byPath.values.mapNotNull { entry -> entry.node.takeIf {
                (options.hidden || !it.name.startsWith('.')) && (query.isNullOrBlank() || it.name.contains(query,true))
            } }.order(options)
        }
    }
    val items=sorted.orEmpty()
    val selection=page.selected.isNotEmpty()
    val chosen=page.selected.mapNotNull {byPath[it]}
    Column(Modifier.fillMaxSize()) {
        when {
            selection -> Top("${chosen.size} selected", {page.selected=emptySet()}) {
                Tool(Icons.Outlined.SelectAll,"Select all") {page.selected=items.map {it.path}.toSet()}
                if (chosen.isNotEmpty()) Tool(Icons.Outlined.MoreVert,"Selection actions") {vm.panel=Panel.DeviceOptions(page,chosen,byPath.values.toList())}
            }
            query!=null -> FindBar(query,"Search this folder",{page.query=it},vm::back)
            else -> Top(location.name,vm::back) {
                Tool(Icons.Outlined.Search,"Search folder") {page.query=""}
                Tool(Icons.Outlined.Refresh,"Refresh files") {page.version++}
                Tool(Icons.Outlined.CreateNewFolder,"New folder",colors.primary) {vm.newDeviceFolder(page)}
            }
        }
        if (!selection && query==null) {
            Row(Modifier.fillMaxWidth().padding(horizontal=19.dp,vertical=3.dp).clip(corners).background(colors.surfaceContainerLow).padding(14.dp),verticalAlignment=Alignment.CenterVertically) {
                Icon(Icons.Outlined.Smartphone,null,Modifier.size(19.dp),colors.primary)
                Spacer(Modifier.width(8.dp));Text("On device",style=fonts.titleSmall,color=colors.primary)
                Spacer(Modifier.width(6.dp));Line(Mark.Arrow,15.dp,colors.outline);Spacer(Modifier.width(6.dp))
                Text(location.name,style=fonts.titleSmall,color=colors.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
            }
            SortRow(vm,page,items)
        }
        Box(Modifier.weight(1f)) {
            when {
                result==null || sorted==null -> Loading()
                result?.isFailure==true -> EmptyState(Art.Error,"Can’t read this folder","Check your device or link the folder again.","Retry") {page.version++}
                items.isEmpty() && !query.isNullOrEmpty() -> EmptyState(Art.Search,"No results","Try another name.","Clear search") {page.query=""}
                items.isEmpty() -> EmptyState(Art.Folder,"Empty folder","There aren’t any visible files here.","Refresh") {page.version++}
                else -> FileList(vm,items,page,location.address+query,local=false,
                    more={node -> byPath[node.path]?.let {vm.panel=Panel.DeviceOptions(page, listOf(it), byPath.values.toList())}},toggle={page.toggle(it.path)}) { n ->
                    val item = byPath[n.path] ?: return@FileList
                    when { selection -> page.toggle(n.path); n.folder -> vm.show(Page.Device(item.folder)); else -> vm.viewDevice(item, if(n.type==Kind.Archive) byPath.values.toList() else emptyList()) }
                }
            }
        }
        if(!selection && query==null) PasteBar(vm,"",location)
        if (selection) Footer {
            SolidButton("Compress",Modifier.weight(1f),mark=Mark.Compress,enabled=chosen.isNotEmpty()){vm.packDevice(chosen,location)}
            SolidButton("Import",Modifier.weight(1f),icon=Icons.Outlined.FileDownload,soft=true,enabled=chosen.isNotEmpty()) {vm.importDevice(chosen)}
        }
    }
}

@Composable
fun DeviceOptions(vm: ValeModel,p:Panel.DeviceOptions) {
    val n=p.item.node
    val single = p.items.size==1
    val place=p.page.folder ?: return
    var cut by rememberSaveable {mutableStateOf(false)}
    val target = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri!=null) vm.transferLinked(p,uri,cut)
    }
    fun choose(move:Boolean) {
        cut=move
        runCatching {target.launch(place.uri)}.onFailure {vm.alert("Folder picker unavailable","Could not choose a folder on this device.")}
    }
    if (!single) Text("${p.label} selected", Modifier.padding(horizontal=20.dp,vertical=14.dp),style=fonts.titleLarge)
    else Row(Modifier.padding(start=20.dp,end=20.dp,bottom=16.dp),verticalAlignment=Alignment.CenterVertically) {
        FileArt(n);Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(n.name,style=fonts.titleMedium,maxLines=2,overflow=TextOverflow.Ellipsis)
            Text(n.summary,style=fonts.bodySmall,color=colors.onSurfaceVariant)
        }
    }
    HorizontalDivider(color=colors.outlineVariant)
    if (single && n.type==Kind.Archive) {
        ActionRow(Icons.Outlined.FolderOpen,"View archive") {vm.viewDevice(p.item,p.siblings)}
        ActionRow(Icons.Outlined.Unarchive,"Extract") {vm.viewDevice(p.item,p.siblings,true)}
    }
    ActionRow(Icons.Outlined.FolderZip,"Compress") {vm.packDevice(p.items,place)}
    if (p.items.none {it.node.folder}) ActionRow(Icons.Outlined.Share,"Share") {vm.shareLinked(p.items)}
    ActionRow(Icons.Outlined.ContentCopy,"Copy") {vm.copySelection(p.items.map {it.node},false,p)}
    if (p.items.all {it.canMove}) ActionRow(Icons.Outlined.ContentCut,"Cut") {vm.copySelection(p.items.map {it.node},true,p)}
    ActionRow(Icons.Outlined.FolderOpen,"Copy to") {choose(false)}
    if (p.items.all {it.canMove}) ActionRow(Icons.AutoMirrored.Outlined.DriveFileMove,"Move to") {choose(true)}
    ActionRow(Icons.Outlined.FileDownload,"Import a copy","Save in Zipvale files to edit locally") {vm.importDevice(if (single) vm.lib.device.related(p.item,p.siblings) else p.items)}
    if (single) ActionRow(Icons.Outlined.Info,"Details") {vm.alert(n.name,"${n.typeName}\n${if(n.folder) place.name else "${sizeText(n.bytes)}  ·  ${place.name}"}\nModified: ${dateText(n.time)}")}
    if (single && p.item.canRename) ActionRow(Icons.Outlined.Edit,"Rename on device") {vm.renameDevice(p)}
    if (p.items.all {it.canDelete}) ActionRow(Icons.Outlined.DeleteOutline,"Delete from device",danger=true) {vm.deleteDevice(p)}
}
