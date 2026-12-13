package com.agon.app.ui.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.agon.app.data.*
import com.agon.app.ui.components.*
import com.agon.app.viewmodel.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun VideosScreen(vm: ValeModel, page: Page.Local) {
    val query=page.query
    val access=vm.videoAccess
    var album by rememberSaveable {mutableStateOf<String?>(null)}
    var sort by rememberSaveable {mutableIntStateOf(0)}
    var grid by rememberSaveable {mutableStateOf(true)}
    val result by produceState<Result<List<VideoItem>>?>(null,vm.storageVersion,access,vm.allAccess,vm.prefs.hidden) {
        value=null
        try {value=Result.success(withContext(Dispatchers.IO) {vm.videos()})}
        catch (e:CancellationException) {throw e}
        catch (e:Exception) {value=Result.failure(e)}
    }
    val all=result?.getOrNull().orEmpty()
    val albums=remember(all) {all.map {it.folder}.distinct().sortedBy {it.lowercase()}}
    LaunchedEffect(result) { if(result!=null && album !in albums) album=null }
    val clips=remember(all,album,query,sort) {
        val filtered=all.filter { (album==null || it.folder==album) && (query.isNullOrBlank() || it.node.name.contains(query.trim(),true)) }
        when(sort) {1->filtered.sortedBy {it.node.name.lowercase()};2->filtered.sortedByDescending {it.node.bytes};else->filtered}
    }
    val selected=remember(all,page.selected) {if (page.selected.isEmpty()) emptyList() else all.filter {it.uri.toString() in page.selected}}
    LaunchedEffect(result) { if(result?.isSuccess==true && page.selected.isNotEmpty() && selected.isEmpty()) page.selected=emptySet() }
    val choosing=selected.isNotEmpty()
    val full=vm.allAccess || access==2
    fun options(item:VideoItem) {
        if (item.file!=null) vm.options(listOf(item.node))
        else vm.panel=Panel.Choice(item.node.name,listOf("Play video","Share","Import a copy","Details"),-1) { choice ->
            when(choice) {
                0 -> vm.play(listOf(item)); 1 -> vm.shareMovies(listOf(item)); 2 -> vm.incoming(listOf(item.uri))
                3 -> vm.alert(item.node.name,"${item.folder}\n${sizeText(item.node.bytes)}\n${dateText(item.node.time)}")
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        when {
            choosing -> Top("${selected.size} selected",{page.selected=emptySet()}) {
                Tool(Icons.Outlined.SelectAll,"Select all") { page.selected=clips.mapTo(mutableSetOf()) {it.uri.toString()} }
                Tool(Icons.Outlined.Share,"Share videos") {vm.shareMovies(selected)}
                if (selected.all {it.file!=null}) Tool(Icons.Outlined.MoreVert,"File actions") {vm.options(selected.map {it.node})}
            }
            query!=null -> FindBar(query,"Search videos",{page.query=it},vm::back)
            else -> Top("Videos",vm::back) {
                Tool(Icons.Outlined.Search,"Search videos") {page.query=""}
                Tool(Icons.Outlined.VideoFile,"Open video",action=vm::pickVideos)
                Tool(Icons.Outlined.Refresh,"Rescan videos",action=vm::refresh)
            }
        }
        if (all.isNotEmpty() && !full && !choosing) {
            TextButton({vm.requestVideos()},Modifier.padding(horizontal=10.dp)) {
                Icon(Icons.Outlined.VideoLibrary,null,Modifier.size(19.dp)); Spacer(Modifier.width(8.dp))
                Text(if(access==1) "Manage selected videos" else "Include device videos")
            }
        }
        if (all.isNotEmpty() && !choosing) {
            if (albums.size>1 && query==null) LazyRow(Modifier.fillMaxWidth(),contentPadding=PaddingValues(horizontal=18.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                items(listOf<String?>(null)+albums) { folder ->
                    FilterChip(album==folder,{album=folder},{Text(folder ?: "All videos",style=fonts.titleSmall,maxLines=1)},shape=CircleShape,
                        colors=FilterChipDefaults.filterChipColors(containerColor=colors.surface,selectedContainerColor=colors.primary,selectedLabelColor=colors.onPrimary),border=null)
                }
            }
            Row(Modifier.fillMaxWidth().padding(start=19.dp,end=8.dp),verticalAlignment=Alignment.CenterVertically) {
                Text("${clips.size} ${if(clips.size==1) "video" else "videos"}",Modifier.weight(1f),style=fonts.titleSmall,color=colors.onSurfaceVariant)
                if (clips.isNotEmpty()) TextButton({vm.play(clips)}) {Icon(Icons.Rounded.PlayArrow,null);Text("Play all")}
                Tool(Icons.AutoMirrored.Outlined.Sort,"Sort videos") {vm.panel=Panel.Choice("Sort videos",listOf("Newest first","Name","Largest first"),sort){sort=it}}
                Tool(if(grid) Icons.Outlined.ViewAgenda else Icons.Outlined.GridView,"Change video layout") {grid=!grid}
            }
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            when {
                result==null -> Loading()
                result?.isFailure==true -> EmptyState(Art.Error,"Couldn’t load videos","Check access to your device and linked folders.","Try again",vm::refresh)
                all.isEmpty() -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(26.dp),verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally) {
                    QuickArt(5); Spacer(Modifier.height(19.dp))
                    Text(if(full) "No videos found" else "Your video library",style=fonts.headlineSmall)
                    Text(if (full) "Open a video or link another folder to include it here." else "Allow video access to find clips on this device, or choose a video to play without scanning.",
                        Modifier.padding(vertical=12.dp),style=fonts.bodyMedium,color=colors.onSurfaceVariant,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
                    Spacer(Modifier.height(10.dp))
                    if(!full) SolidButton(if(access==1) "Choose more videos" else "Allow video access",Modifier.fillMaxWidth(),icon=Icons.Outlined.VideoLibrary,click=vm::requestVideos)
                    Spacer(Modifier.height(10.dp))
                    SolidButton("Open video",Modifier.fillMaxWidth(),icon=Icons.Rounded.PlayArrow,soft=!full,click=vm::pickVideos)
                    TextButton(vm::linkFolder) {Text("Link a folder")}
                }
                clips.isEmpty() -> EmptyState(Art.Search,"No matching videos","Try a different name or folder.","Clear filters") {page.query=null;album=null}
                else -> LazyVerticalGrid(if(grid) GridCells.Adaptive(145.dp) else GridCells.Fixed(1),Modifier.fillMaxSize(),contentPadding=PaddingValues(16.dp,6.dp,16.dp,24.dp),
                    horizontalArrangement=Arrangement.spacedBy(12.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    itemsIndexed(clips,key={_,item->item.uri.toString()}) { i,clip ->
                        val id=clip.uri.toString()
                        val active=id in page.selected
                        val row=Modifier.fillMaxWidth().clip(corners).background(if(active) colors.primaryContainer else colors.surface)
                            .combinedClickable(onLongClick={page.toggle(id)},onClick={if(choosing) page.toggle(id) else vm.play(clips,i)})
                        val label:@Composable RowScope.()->Unit={
                            Column(Modifier.weight(1f)) {
                                Text(clip.node.name,style=fonts.titleSmall,maxLines=1,overflow=TextOverflow.Ellipsis)
                                Spacer(Modifier.height(3.dp));Text("${sizeText(clip.node.bytes)}  ·  ${clip.folder}",style=fonts.labelSmall,color=colors.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
                            }
                            if(choosing) Checkbox(active,{page.toggle(id)}) else MoreButton("Options for ${clip.node.name}") {options(clip)}
                        }
                        if(grid) Column(row) {
                            VideoPoster(clip,Modifier.fillMaxWidth().aspectRatio(1.58f))
                            Row(Modifier.fillMaxWidth().padding(start=11.dp,top=7.dp,bottom=8.dp),verticalAlignment=Alignment.CenterVertically,content=label)
                        } else Row(row.padding(start=9.dp,top=9.dp,bottom=9.dp),verticalAlignment=Alignment.CenterVertically) {
                            VideoPoster(clip,Modifier.width(102.dp).height(68.dp).clip(RoundedCornerShape(12.dp)))
                            Spacer(Modifier.width(11.dp));label()
                        }
                    }
                }
            }
        }
        if (choosing) Footer {
            SolidButton("Play selected",Modifier.weight(1f),icon=Icons.Rounded.PlayArrow) {vm.play(selected);page.selected=emptySet()}
            if (selected.all {it.file!=null}) Tool(Icons.Outlined.FolderZip,"Compress selected") {vm.pack(selected.map {it.node})}
        }
    }
}
