package com.agon.app.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.agon.app.R
import com.agon.app.data.*
import com.agon.app.ui.components.*
import com.agon.app.ui.theme.Ink
import com.agon.app.ui.theme.Lime
import com.agon.app.viewmodel.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun HomeScreen(vm: ValeModel) {
    val recent by produceState(emptyList<Node>(),vm.snapshot,vm.prefs.recent,vm.prefs.hidden,vm.allAccess) {
        value=withContext(Dispatchers.Default) { vm.recents.take(5) }
    }
    val links by produceState(emptyList<DeviceFolder>(),vm.storageVersion) {
        value=withContext(Dispatchers.IO) {runCatching { vm.lib.device.linked() }.getOrDefault(emptyList())}
    }
    val rows=remember(vm.prefs.quick) { (vm.prefs.quick+categoryOrder).distinct().chunked(4) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact=maxHeight<703.dp || LocalConfiguration.current.screenHeightDp<790
        val small=maxWidth<365.dp
        val gap=if(compact) 11.dp else 21.dp
        LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=21.dp)) {
            item("brand") {
                Row(Modifier.fillMaxWidth().padding(start=20.dp,end=9.dp).heightIn(min=if(compact) 66.dp else 76.dp),verticalAlignment=Alignment.CenterVertically) {
                    Logo();Spacer(Modifier.weight(1f))
                    IconButton(vm::search,Modifier.semantics {contentDescription="Search files and folders"}) { Line(Mark.Search,25.dp) }
                    Tool(Icons.Outlined.Add,"New file or folder") {vm.panel=Panel.New(vm.startDirectory)}
                    IconButton({vm.show(Page.Settings())},Modifier.semantics {contentDescription="Settings"}) { Line(Mark.Gear,24.dp,stroke=1.8f) }
                }
            }
            item("drive") {
                DriveCard(vm.snapshot.volume,compact) {if(vm.allAccess) vm.openStorage() else vm.panel=Panel.Storage}
                Row(Modifier.fillMaxWidth().padding(horizontal=19.dp).padding(top=12.dp),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    ArchiveAction("Compress",Mark.Compress) {vm.choose(Purpose.PackFiles)}
                    ArchiveAction("Extract",Mark.Extract) {vm.choose(Purpose.Unpack)}
                }
            }
            item("categories") {
                Spacer(Modifier.height(gap))
                Row(Modifier.fillMaxWidth().padding(start=20.dp,end=8.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text("Categories",Modifier.weight(1f),style=fonts.titleLarge)
                    IconButton({vm.panel=Panel.Shortcuts},Modifier.semantics {contentDescription="Arrange categories"}) {Line(Mark.Bars,22.dp,colors.onSurfaceVariant)}
                }
                rows.forEachIndexed { i, row ->
                    if(i>0) Spacer(Modifier.height(if(compact) 7.dp else 13.dp))
                    Row(Modifier.fillMaxWidth().padding(horizontal=9.dp)) {
                        row.forEach { index ->
                            Column(Modifier.weight(1f).clip(corners).clickable(role=Role.Button) {vm.shortcut(index)}.padding(vertical=5.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                                QuickArt(index,compact=compact);Spacer(Modifier.height(if(compact) 6.dp else 8.dp))
                                Text(shortcuts[index],style=fonts.labelMedium,fontSize=if (small) 12.sp else 13.sp,letterSpacing=(-.17).sp,
                                    fontWeight=FontWeight.Medium,maxLines=2,overflow=TextOverflow.Ellipsis,textAlign=TextAlign.Center)
                            }
                        }
                    }
                }
            }
            item("places") {
                Spacer(Modifier.height(gap));GroupHeader("Locations","Link folder",Icons.Outlined.Add,vm::linkFolder)
                GroupCard(Modifier.padding(top=7.dp)) {
                    ActionRow(Icons.Outlined.FolderSpecial,"Zipvale files",if(vm.snapshot.fileCount==0) "Private storage" else "${fileCount(vm.snapshot.fileCount)} in private storage",true) {vm.goToFolder("")}
                    links.take(3).forEach { folder ->
                        HorizontalDivider(Modifier.padding(start=58.dp,end=16.dp),color=colors.outlineVariant)
                        ActionRow(Icons.Outlined.Link,folder.name,"Linked folder",true) {vm.show(Page.Device(folder))}
                    }
                    if(links.size>3) ActionRow(Icons.Outlined.FolderOpen,"All linked folders",next=true) {vm.show(Page.Device())}
                }
            }
            if(recent.isNotEmpty()) item("recent") {
                Spacer(Modifier.height(gap)); Section("Recent files","See all") {vm.show(Page.Local(Group.Recent))}
                GroupCard(Modifier.padding(top=5.dp)) {
                    recent.forEachIndexed { i,n -> key(n.path) {
                        NodeRow(n,vm.lib.file(n.path),star=n.path in vm.prefs.stars,divider=i<recent.lastIndex,more={vm.options(listOf(n))}) {vm.open(n)}
                    } }
                }
            }
        }
    }
}

@Composable
private fun DriveCard(disk:Volume, compact:Boolean, open:()->Unit) {
    val ratio by animateFloatAsState(disk.ratio,tween(360),label="Capacity")
    BoxWithConstraints(Modifier.padding(horizontal=19.dp).fillMaxWidth().clip(RoundedCornerShape(25.dp))
        .background(Brush.linearGradient(listOf(Color(0xFFE0FF96),Lime,Color(0xFFB6EA57)))).clickable(role=Role.Button,onClick=open)) {
        val narrow=maxWidth<320.dp || LocalDensity.current.fontScale>1.1f
        val h=(maxWidth*.45f).coerceIn(if(compact) 138.dp else 156.dp,if(compact) 147.dp else 183.dp)
        val w=maxWidth
        val imageWidth=if(narrow) w*.385f else w*.43f
        val inset=if(narrow) 16.dp else 21.dp
        Canvas(Modifier.matchParentSize()) {
            repeat(13) {i ->
                drawCircle(Color(0x2376A517),size.height*(.41f+i*.068f),Offset(size.width*.97f,size.height*.88f),style=Stroke(.8.dp.toPx()))
            }
        }
        Box(Modifier.fillMaxWidth().heightIn(min=h)) {
            Canvas(Modifier.align(Alignment.CenterEnd).width(imageWidth).height(h)) {
                val center=Offset(size.width*.44f,size.height*.84f)
                scale(1f,.24f,center) {
                    drawCircle(Brush.radialGradient(listOf(Color(0x660E1808),Color.Transparent),center=center,radius=size.width*.46f),radius=size.width*.46f,center=center)
                }
            }
            Image(painterResource(R.drawable.drive_case),null,Modifier.align(Alignment.CenterEnd).padding(end=10.dp).width(imageWidth).height(h*.9f))
            Column(Modifier.align(Alignment.CenterStart).padding(start=inset,top=16.dp,bottom=16.dp).width(w-imageWidth-inset-10.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text("Internal storage",style=fonts.titleMedium,color=Ink,fontSize=if(narrow) 14.sp else 16.sp,modifier=Modifier.weight(1f,fill=false))
                    Spacer(Modifier.width(5.dp)); Icon(Icons.Outlined.NorthEast,null,Modifier.size(17.dp),Ink)
                }
                Spacer(Modifier.height(8.dp))
                val used=if(disk.total==0L) "—" else sizeText(disk.used)
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text(used,style=fonts.headlineLarge,modifier=Modifier.alignByBaseline(),color=Ink,fontSize=if(used.length>7 || narrow) 25.sp else 32.sp,letterSpacing=(-1.1).sp,maxLines=1)
                    if (disk.total>0) Text(" used",Modifier.alignByBaseline(),style=fonts.labelMedium,color=Color(0xFF3F5022),maxLines=1)
                }
                Spacer(Modifier.height(11.dp))
                Canvas(Modifier.fillMaxWidth(.94f).height(12.dp)) {
                    val step=size.width/32
                    repeat(32) { i ->
                        val x=(i+.5f)*step
                        drawLine(if(i<ratio*32) Ink else Ink.copy(alpha=.18f),Offset(x,0f),Offset(x,size.height),strokeWidth=step*.56f)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(if(disk.total>0) "${sizeText(disk.free)} free of ${sizeText(disk.total)}" else "Storage details",color=Color(0xFF34441D),style=fonts.labelMedium,fontSize=if(narrow) 11.sp else 12.5.sp)
            }
        }
    }
}

@Composable
private fun RowScope.ArchiveAction(title:String, icon:Mark, click:()->Unit) {
    val source=remember {MutableInteractionSource()}
    val down by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if(down) .96f else 1f,tween(95),label="Press")
    Row(Modifier.weight(1f).heightIn(min=56.dp).graphicsLayer {scaleX=scale;scaleY=scale}.clip(corners)
        .background(colors.surface).border(.9.dp,colors.outlineVariant,corners)
        .clickable(interactionSource=source,indication=LocalIndication.current,role=Role.Button,onClick=click).padding(horizontal=7.dp,vertical=13.dp),
        horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically) {
        Line(icon,22.dp,colors.primary,stroke=2f);Spacer(Modifier.width(10.dp));Text(title,style=fonts.titleMedium,fontWeight=FontWeight.Bold,maxLines=1)
    }
}
