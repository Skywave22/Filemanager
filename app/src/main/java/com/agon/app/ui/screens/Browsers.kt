package com.agon.app.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.agon.app.R
import androidx.compose.ui.unit.dp
import com.agon.app.data.*
import com.agon.app.ui.components.*
import com.agon.app.viewmodel.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
internal fun listing(vm: ValeModel, group: Group, dir: String, query: String?, folders: Boolean = false, filters:FileFilters=FileFilters()): Result<List<Node>>? {
    val result = remember(group,dir,folders) { mutableStateOf<Result<List<Node>>?>(null) }
    val prefs=vm.prefs
    LaunchedEffect(result,query,filters,vm.storageVersion,vm.allAccess,prefs.hidden,prefs.sort,prefs.descending,prefs.foldersFirst,
        if (group==Group.Starred) prefs.stars else null,if (group==Group.Recent || group==Group.Search) prefs.recent else null) {
        if (!query.isNullOrBlank()) delay(135)
        try {
            result.value=Result.success(withContext(Dispatchers.IO) { vm.items(group,dir,query,folders,filters) })
        } catch (cancel: CancellationException) { throw cancel }
        catch (e: Exception) { result.value=Result.failure(e) }
    }
    return result.value
}

@Composable
private fun SelectionTop(p: Page, items: List<Node>) {
    Top("${p.selected.size} selected", {p.selected=emptySet()}) {
        Tool(Icons.Outlined.SelectAll,"Select all",colors.primary) { p.selected = p.selected + items.map { it.path } }
    }
}

@Composable
fun FilesScreen(vm: ValeModel, p: Page.Local) {
    val browse = p.group == Group.Files
    val query = p.query
    // Tool results (finder hits, content matches) bypass the directory scan entirely.
    val toolResults = p.results
    val result = if (toolResults != null) {
        remember(toolResults, vm.prefs.sort, vm.prefs.descending) {
            Result.success(toolResults.order(vm.prefs))
        }
    } else listing(vm,p.group,p.dir,query,filters=p.filters)
    val entries = result?.getOrNull().orEmpty()
    val selection = p.selected.isNotEmpty()
    val chosen = remember(entries,p.selected) {
        if (!selection) emptyList() else entries.filter { it.path in p.selected && !included(it.parent,p.selected) }
    }
    val homeTab = p.tab>=0 && p.dir.isEmpty()
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            when {
                selection -> SelectionTop(p,entries)
                query!=null -> FindBar(query,if(p.group==Group.Search) "Search files and folders" else "Search ${p.group.title.lowercase()}", {p.query=it},vm::back,
                    focusOnOpen=!p.filters.active && vm.panel==null, filters=if(p.group==Group.Search) {{vm.panel=Panel.Filter(p)}} else null)
                p.scopeNote!=null -> Top(p.scopeNote.orEmpty(), vm::back)
                else -> Top(if(p.dir.isNotEmpty()) p.dir.substringAfterLast('/') else p.group.title, if(homeTab) null else vm::back) {
                    Tool(Icons.Outlined.Search,"Search") {p.query=""}
                    if(p.group==Group.Audio) Tool(Icons.Outlined.AudioFile,"Choose audio",action=vm::pickAudio)
                    if (onPhone(p.dir)) Tool(Icons.Outlined.Refresh,"Refresh folder",action=vm::refresh)
                    else if (browse) Tool(Icons.Outlined.FileDownload,"Import from device") {vm.pickDevice()}
                    if (browse) Tool(Icons.Outlined.Add,"New file or folder",colors.primary) {vm.panel=Panel.New(p.dir)}
                    else if (p.group != Group.Starred) Tool(Icons.Outlined.Refresh,"Refresh files",action=vm::refresh)
                }
            }
            if (browse && query==null && !selection) {
                if (p.dir.isEmpty() || p.dir==INTERNAL) StorageSwitch(vm,p.dir==INTERNAL)
                else PathBar(p.dir) { to -> if (to!=p.dir) vm.goToFolder(to) }
            }
            if (!browse && !vm.allAccess && !selection && p.group != Group.Starred) {
                TextButton(onClick={vm.manageAccess()},modifier=Modifier.padding(horizontal=9.dp)) {
                    Icon(Icons.Outlined.Smartphone,null,Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Include device storage")
                }
            }
            if(p.group==Group.Large && !selection && query==null) Text("Files of 100 MB or more",Modifier.padding(horizontal=20.dp),style=fonts.bodySmall,color=colors.onSurfaceVariant)
            if (p.filters.active && !selection) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=18.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    p.filters.type?.let {type -> AppliedFilter(type.label()) {p.filters=p.filters.copy(type=null)} }
                    if(p.filters.size!=0) AppliedFilter(sizeFilters[p.filters.size]) {p.filters=p.filters.copy(size=0)}
                    if(p.filters.days!=0) AppliedFilter(dayFilters.getValue(p.filters.days)) {p.filters=p.filters.copy(days=0)}
                }
            }
            if (p.group == Group.Search && query.isNullOrBlank() && !p.filters.active && !selection) {
                Text("Recent files", Modifier.padding(start=20.dp,top=12.dp,bottom=8.dp),style=fonts.titleMedium)
            } else if (!selection) SortRow(vm,p,entries,p.group==Group.Recent)
            Box(Modifier.weight(1f)) {
                when {
                    result == null -> Loading()
                    result.isFailure -> EmptyState(Art.Error,"Can’t open this location",result.exceptionOrNull()?.message ?: "Check file access.","Retry",vm::refresh)
                    entries.isNotEmpty() -> FileList(vm,entries,p,p.dir + query,more={vm.options(listOf(it))},toggle={p.toggle(it.path)}) {
                        if (selection) p.toggle(it.path)
                        else if (p.group==Group.Audio) vm.playAudio(entries,entries.indexOf(it))
                        else vm.open(it)
                    }
                    !query.isNullOrEmpty() || p.filters.active -> EmptyState(Art.Search,"No results","Try another name or adjust your filters.","Clear search") {p.query="";p.filters=FileFilters()}
                    p.group == Group.Starred -> EmptyState(Art.Star,"Nothing starred yet","Choose Star for files or Bookmark for folders to save them here.","Browse files") {vm.tab(1)}
                    p.group == Group.Audio -> EmptyState(Art.File,"No audio here","Choose tracks from your device to play them directly.","Open audio",vm::pickAudio)
                    browse -> EmptyState(Art.Folder,"This folder is empty","Create a file or folder, or import files here.","Add files") {vm.panel=Panel.New(p.dir)}
                    else -> EmptyState(Art.File,if (p.group==Group.Search) "No recent files" else "No ${p.group.title.lowercase()} here","Choose a file with Android’s file picker.","Open files") {vm.pickDevice()}
                }
            }
            if (browse && !selection && query==null) PasteBar(vm,p.dir)
            if (selection) Footer {
                if(chosen.size>1 && chosen.all {it.type==Kind.Archive}) {
                    SolidButton("Extract",Modifier.weight(1f),mark=Mark.Extract) {vm.batchExtract(chosen)}
                } else SolidButton("Compress",Modifier.weight(1f),mark=Mark.Compress,enabled=chosen.isNotEmpty()) { vm.pack(chosen) }
                if (chosen.isNotEmpty()) {
                    Tool(Icons.Outlined.ContentCopy,"Copy",colors.primary) {vm.copySelection(chosen,false)}
                    Tool(Icons.Outlined.ContentCut,"Cut",colors.primary) {vm.copySelection(chosen,true)}
                    Tool(Icons.Outlined.MoreVert,"Selection actions") {vm.options(chosen)}
                }
            }
        }
    }
}

@Composable
private fun AppliedFilter(label:String,remove:()->Unit) {
    Row(Modifier.clip(corners).background(colors.primaryContainer).clickable(onClick=remove).padding(horizontal=12.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically) {
        Text(label,style=fonts.titleSmall,color=colors.onPrimaryContainer)
        Spacer(Modifier.width(6.dp));Icon(Icons.Outlined.Close,"Remove $label",Modifier.size(16.dp),colors.onPrimaryContainer)
    }
}

@Composable
private fun SourceChip(icon: ImageVector, text: String, modifier: Modifier, onClick: ()->Unit) {
    Row(modifier.clip(corners).background(colors.primaryContainer).clickable(onClick=onClick).padding(horizontal=10.dp,vertical=16.dp),horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically) {
        Icon(icon,null,Modifier.size(20.dp),colors.onPrimaryContainer); Spacer(Modifier.width(8.dp))
        Text(text,style=fonts.titleSmall,color=colors.onPrimaryContainer,maxLines=1,overflow=TextOverflow.Ellipsis)
    }
}

@Composable
fun PickerScreen(vm: ValeModel, p: Page.Picker) {
    val extract = p.purpose.needsArchive
    val digest = p.purpose==Purpose.Digest
    val replace=p.purpose==Purpose.Replace
    val repair=p.purpose==Purpose.Repair
    val multiExtract=p.purpose==Purpose.Unpack && p.selected.isNotEmpty()
    val single = extract || digest || replace
    val query=p.query
    val result = listing(vm,if (extract) Group.Archives else Group.Files,p.dir,query)
    val list = remember(result,repair) {result?.getOrNull().orEmpty().let {rows-> if(repair) rows.filter {it.ext=="zip"} else rows}}
    val start = !vm.allAccess && p.dir.isEmpty() && query==null && p.selected.isEmpty() && result?.isSuccess==true && list.isEmpty()
    if (start) {
        Column(Modifier.fillMaxSize()) {
            Top(p.purpose.title,vm::back)
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=22.dp,vertical=22.dp),
                horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
                if (digest) Icon(Icons.Outlined.Fingerprint,null,Modifier.size(92.dp),colors.primary)
                else Image(painterResource(if(p.purpose==Purpose.Unpack) R.drawable.extract_art else R.drawable.drive_case),null,Modifier.size(118.dp))
                Spacer(Modifier.height(24.dp))
                Text(when(p.purpose) {Purpose.Unpack->"Extract an archive"; Purpose.Add->"Add to your archive"; Purpose.PackFiles->"Compress files";else->p.purpose.title},style=fonts.headlineSmall,textAlign=TextAlign.Center)
                Text(when {
                    repair -> "Choose a damaged, unencrypted ZIP. Recovery creates a separate copy."
                    replace -> "Pick a file to replace ${p.replacing?.substringAfterLast('/')} inside the archive."
                    extract -> "Choose an archive from your device. For a split archive, select all parts together."
                    digest -> "Choose a file to calculate its SHA-256 and CRC32 checksums."
                    else -> "Select files or a folder to import a copy. Your originals stay in place."
                },
                    Modifier.padding(top=8.dp,bottom=24.dp),style=fonts.bodyMedium,color=colors.onSurfaceVariant,textAlign=TextAlign.Center)
                SolidButton(if(extract) "Choose archive" else if(single) "Choose file" else "Choose files",Modifier.fillMaxWidth(),icon=Icons.Outlined.FolderOpen) {vm.pickDevice()}
                if (!single) {Spacer(Modifier.height(10.dp));SolidButton("Import folder",Modifier.fillMaxWidth(),icon=Icons.Outlined.DriveFolderUpload,soft=true,click=vm::pickFolder)}
                TextButton({vm.manageAccess()},Modifier.padding(top=8.dp)) {Text("Allow device access")}
            }
        }
        return
    }
    Column(Modifier.fillMaxSize()) {
        if (query==null) Top(p.purpose.title,vm::back) { Tool(Icons.Outlined.Search,"Find a file") {p.query=""} }
        else FindBar(query,"Find files",{p.query=it},vm::back)
        if (query==null) {
            Row(Modifier.fillMaxWidth().padding(start=18.dp,end=18.dp,top=4.dp,bottom=16.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                SourceChip(Icons.Outlined.Smartphone, if (extract) "Open from device" else "Device files",Modifier.weight(1f)) {vm.pickDevice()}
                if (!extract && vm.allAccess) SourceChip(Icons.Outlined.FolderOpen, if (onPhone(p.dir)) "Zipvale files" else "Internal storage", Modifier.weight(1f)) { p.dir=if(onPhone(p.dir)) "" else INTERNAL }
                else if (!single) SourceChip(Icons.Outlined.DriveFolderUpload,"Import folder",Modifier.weight(1f),vm::pickFolder)
            }
            if (extract) {
                Text(when(p.purpose) {
                    Purpose.Unpack -> "Tap to extract, or hold to select several archives."
                    Purpose.Repair -> "Recover complete files to a new ZIP. The source is never overwritten."
                    else -> "Select all parts together when importing a split archive."
                },Modifier.padding(horizontal=20.dp),style=fonts.bodySmall,color=colors.onSurfaceVariant)
                Spacer(Modifier.height(9.dp)); Section(if(multiExtract) "${p.selected.size} selected" else if (repair) "ZIP files" else "My archives",if(multiExtract) "Select all" else null) {p.selected=list.mapTo(mutableSetOf()) {it.path}}
            } else {
                PathBar(p.dir) {p.dir=it}
                Row(Modifier.fillMaxWidth().padding(start=20.dp,end=10.dp),verticalAlignment=Alignment.CenterVertically) {
                    if (single) Text("Select one file",Modifier.padding(vertical=12.dp),style=fonts.labelMedium,color=colors.onSurfaceVariant) else Text("${p.selected.size} selected",style=fonts.labelMedium,color=colors.onSurfaceVariant,modifier=Modifier.weight(1f))
                    if(!single) TextButton({ p.selected=if(list.all { it.path in p.selected }) p.selected - list.map {it.path}.toSet() else p.selected+list.map {it.path} },enabled=list.isNotEmpty()) { Text(if(list.isNotEmpty() && list.all { it.path in p.selected }) "Clear" else "Select all", style=fonts.titleSmall) }
                }
            }
        }
        Box(Modifier.weight(1f)) {
            if (result==null) Loading()
            else if (result.isFailure) EmptyState(Art.Error,"Folder unavailable",result.exceptionOrNull()?.message.orEmpty(),"Retry",vm::refresh)
            else if (list.isEmpty()) EmptyState(Art.Folder,if (extract) "No archives here" else "No files found",if (vm.allAccess) "Choose files using Android’s picker." else "Enable file access to browse internal storage here.",if(vm.allAccess) "Choose files" else "Allow file access") {if(vm.allAccess) vm.pickDevice() else vm.manageAccess()}
            else FileList(vm,list,p,p.dir+query,grid=false,checkMode=!single || multiExtract,toggle=if (single && p.purpose!=Purpose.Unpack) null else { n -> p.toggle(n.path) }) { n ->
                when {
                    multiExtract -> p.toggle(n.path)
                    repair -> vm.repair(vm.lib.file(n.path))
                    extract -> vm.archive(vm.lib.file(n.path),true)
                    n.folder -> {p.dir=n.path;p.query=null}
                    digest -> vm.fingerprint(vm.lib.file(n.path))
                    replace -> vm.replaceEntry(p,vm.lib.file(n.path))
                    else -> p.toggle(n.path)
                }
            }
        }
        if(multiExtract) Footer {
            Tool(Icons.Outlined.Close,"Clear selection") {p.selected=emptySet()}
            SolidButton("Extract (${p.selected.size})",Modifier.weight(1f),mark=Mark.Extract) {
                if (p.selected.size==1) vm.archive(vm.lib.file(p.selected.first()),true)
                else vm.batchExtract(p.selected.map {vm.lib.node(vm.lib.file(it))})
            }
        } else if (!single) Footer {
            if (p.selected.isNotEmpty()) Tool(Icons.Outlined.Close,"Clear selection") {p.selected=emptySet()}
            SolidButton(if(p.purpose==Purpose.Add) "Add (${p.selected.size})" else "Continue${if (p.selected.isEmpty()) "" else " (${p.selected.size})"}", Modifier.weight(1f),enabled=p.selected.isNotEmpty()) { vm.chosen(p) }
        }
    }
}

@Composable
fun ArchiveScreen(vm: ValeModel,p: Page.Contents) {
    val book=p.book; val query=p.query; val selection=p.selected.isNotEmpty()
    val options=vm.prefs
    val dir=p.dir
    val loaded by produceState<List<Node>?>(null,book,query,dir,options.sort,options.descending,options.foldersFirst) {
        if (query.isNullOrBlank()) value=null else delay(100)
        value=withContext(Dispatchers.Default) {
            book.nodes.filter { if (query.isNullOrBlank()) it.parent==dir else it.name.contains(query,true) }.order(options)
        }
    }
    val entries=loaded.orEmpty()
    val knownSize=remember(book) {book.files.none {it.bytes<0}}
    Column(Modifier.fillMaxSize()) {
        when {
            selection -> SelectionTop(p,entries)
            query!=null -> FindBar(query,"Search in archive",{p.query=it},vm::back)
            else -> Top(book.source.name,vm::back) {
                Tool(Icons.Outlined.Search,"Search archive") {p.query=""}
                Tool(Icons.Outlined.MoreVert,"Archive options") {vm.panel=Panel.ArchiveOptions(p)}
            }
        }
        if (query==null && !selection) {
            Row(Modifier.padding(horizontal=17.dp,vertical=5.dp).fillMaxWidth().clip(panelShape).background(colors.primaryContainer)
                .clickable {vm.panel=Panel.ArchiveOptions(p)}.padding(start=14.dp,end=9.dp,top=15.dp,bottom=15.dp),verticalAlignment=Alignment.CenterVertically) {
                Image(painterResource(R.drawable.drive_case),null,Modifier.size(58.dp))
                Spacer(Modifier.width(13.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        if (book.locked) { Icon(Icons.Outlined.Lock,"Encrypted",Modifier.size(16.dp),colors.onPrimaryContainer);Spacer(Modifier.width(4.dp)) }
                        Text("${fileCount(book.files.size)}  •  ${sizeText(book.packed)}",style=fonts.titleMedium,maxLines=1,overflow=TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(if (!knownSize) "Compressed stream" else "${sizeText(book.unpacked)} unpacked",style=fonts.bodySmall,color=colors.onSurfaceVariant)
                }
                Tool(Icons.Outlined.Verified,"Test archive",colors.onPrimaryContainer) {vm.verify(book)}
            }
            if (p.dir.isNotEmpty()) PathBar(p.dir,"Archive") {p.dir=it}
            SortRow(vm,p,entries)
        }
        Box(Modifier.weight(1f)) {
            if (loaded==null) Loading()
            else if (entries.isEmpty()) EmptyState(Art.Pack,if(query.isNullOrEmpty()) "Empty folder" else "No matching files", if(!query.isNullOrEmpty()) "Try searching by extension." else "There are no items at this level.")
            else FileList(vm,entries,p,p.dir+query,local=false, toggle={p.toggle(it.path)},more={vm.panel=Panel.EntryOptions(p,setOf(it.path))}) { n ->
                when {selection -> p.toggle(n.path); n.folder -> {p.dir=n.path;p.query=null}; else -> vm.preview(book,n) }
            }
        }
        Footer {
            if (selection) {
                if(book.editable) Tool(Icons.Outlined.FolderOpen,"Move inside archive",colors.primary) {vm.panel=Panel.MoveEntries(p,p.selected)}
                Tool(Icons.Outlined.MoreVert,"Entry actions") {vm.panel=Panel.EntryOptions(p,p.selected)}
            } else {
                Tool(Icons.Outlined.SaveAlt,"Save archive to device", colors.primary) {vm.export(book.parts)}
                if (book.editable) Tool(Icons.Outlined.AddCircleOutline,"Add files to archive",colors.primary) {vm.choose(Purpose.Add,archive=p)}
            }
            SolidButton(if(selection) "Extract (${p.selected.size})" else "Extract all",Modifier.weight(1f),mark=Mark.Extract,enabled=book.nodes.isNotEmpty()) {vm.extractPanel(book,p.selected)}
        }
    }
}
