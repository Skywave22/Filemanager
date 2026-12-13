package com.agon.app.ui.screens

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.automirrored.outlined.NoteAdd
import androidx.compose.material.icons.automirrored.outlined.Comment
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.agon.app.data.*
import com.agon.app.ui.components.*
import com.agon.app.viewmodel.*
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun Panels(vm: ValeModel) {
    val busy=vm.busy
    // Ask-on-conflict outranks the progress dialog: extraction is parked waiting for this answer.
    val conflict=vm.awaitingConflict
    if (conflict!=null) {
        AlertDialog(
            onDismissRequest={vm.answerConflict(false)},
            icon={Icon(Icons.Outlined.FilePresent,null,tint=colors.primary)},
            title={Text("File already exists")},
            text={Text("${conflict.substringAfterLast('/')} is already in this location.\n\nReplace it, or keep both copies?")},
            confirmButton={TextButton({vm.answerConflict(true)}) {Text("Replace")}},
            dismissButton={TextButton({vm.answerConflict(false)}) {Text("Keep both")}}
        )
    }
    if (busy!=null) {
        var visible by remember(busy) {mutableStateOf(false)}
        LaunchedEffect(busy) { delay(180);visible=true }
        if (visible) ProgressDialog(vm,busy)
        else Box(Modifier.fillMaxSize().pointerInput(Unit) {
            awaitPointerEventScope { while(true) awaitPointerEvent().changes.forEach { it.consume() } }
        })
        return
    }
    val p=vm.panel ?: return
    val dismiss: ()->Unit = {vm.panel=null}
    key(p) {
        when (p) {
            is Panel.Info -> AlertDialog(onDismissRequest=dismiss,icon={ Icon(if(p.success) Icons.Outlined.CheckCircle else Icons.Outlined.Info,null,tint=colors.primary) },title={Text(p.title)},text={Text(p.message,Modifier.verticalScroll(rememberScrollState()))},confirmButton={TextButton(dismiss) {Text("OK")}})
            is Panel.Confirm -> AlertDialog(onDismissRequest=dismiss,title={Text(p.title)},text={Text(p.description)},confirmButton={TextButton({dismiss();p.yes()}) {Text(p.action,color=if(p.danger) colors.error else colors.primary)}},dismissButton={TextButton(dismiss){Text("Cancel")}})
            is Panel.Rename -> {
                var pattern by rememberSaveable {mutableStateOf("{name}_{nn}")}
                val files=remember(p) {p.nodes.map {vm.lib.file(it.path)}.filter {it.exists()}}
                val plan=remember(pattern,p) {planRename(files,pattern)}
                AlertDialog(onDismissRequest=dismiss,title={Text("Rename ${itemCount(files.size)}")},text={
                    Column {
                        OutlinedTextField(pattern,{pattern=it},Modifier.fillMaxWidth(),shape=corners,singleLine=true,label={Text("Pattern")})
                        Text("{name}  {ext}  {n}  {nn}  {nnn}",Modifier.padding(top=6.dp),style=fonts.bodySmall,color=colors.onSurfaceVariant)
                        if(plan.error!=null) Text(plan.error,Modifier.padding(top=8.dp),style=fonts.bodySmall,color=colors.error)
                        else {
                            Spacer(Modifier.height(10.dp))
                            plan.items.take(3).forEach { item ->
                                Row(Modifier.fillMaxWidth().padding(vertical=2.dp)) {
                                    Text(item.from,Modifier.weight(1f),style=fonts.bodySmall,color=colors.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
                                    Text("  →  ",style=fonts.bodySmall,color=colors.onSurfaceVariant)
                                    Text(item.to,Modifier.weight(1f),style=fonts.bodySmall,maxLines=1,overflow=TextOverflow.Ellipsis)
                                }
                            }
                            if(plan.items.size>3) Text("+ ${plan.items.size-3} more",style=fonts.bodySmall,color=colors.onSurfaceVariant)
                            Text("${plan.changes} of ${plan.items.size} names will change",Modifier.padding(top=6.dp),style=fonts.bodySmall,color=colors.onSurfaceVariant)
                        }
                    }
                },confirmButton={TextButton({dismiss();vm.batchRename(p.nodes,pattern)}) {Text("Rename")}},dismissButton={TextButton(dismiss){Text("Cancel")}})
            }
            is Panel.Hex -> {
                val clipboard=LocalClipboardManager.current
                val parts=p.dump.split('\n')
                AlertDialog(onDismissRequest=dismiss,title={Text("Hex view")},text={
                    Column {
                        Text(p.name,style=fonts.bodyMedium,color=colors.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
                        Text("First ${sizeText(minOf(p.size,p.dump.length*2L))} of ${sizeText(p.size)}",style=fonts.bodySmall,color=colors.onSurfaceVariant)
                        Spacer(Modifier.height(10.dp))
                        SelectionContainer(Modifier.heightIn(max=360.dp).verticalScroll(rememberScrollState())) {
                            Text(p.dump,style=fonts.bodySmall,fontFamily=FontFamily.Monospace)
                        }
                    }
                },confirmButton={TextButton({clipboard.setText(AnnotatedString(p.dump));dismiss()}) {Text("Copy")}},dismissButton={TextButton(dismiss){Text("Close")}})
            }
            is Panel.Patterns -> {
                var value by rememberSaveable {mutableStateOf(p.initial)}
                AlertDialog(onDismissRequest=dismiss,title={Text(p.title)},text={
                    Column {
                        Text(p.description,style=fonts.bodySmall,color=colors.onSurfaceVariant)
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(value,{value=it},Modifier.fillMaxWidth(),shape=corners,minLines=3,maxLines=6,
                            label={Text("Patterns")},placeholder={Text("*.tmp, .DS_Store")})
                        val parsed=excludePatterns(value)
                        Text(if(parsed.isEmpty()) "No exclusions" else "${parsed.size} pattern${if(parsed.size==1) "" else "s"}: ${parsed.take(4).joinToString(", ")}${if(parsed.size>4) " …" else ""}",
                            Modifier.padding(top=8.dp),style=fonts.bodySmall,color=colors.onSurfaceVariant)
                    }
                },confirmButton={TextButton({dismiss();p.onSave(value.trim())}) {Text("Save")}},dismissButton={TextButton(dismiss){Text("Cancel")}})
            }
            is Panel.Ask -> {
                var value by rememberSaveable {mutableStateOf(p.initial)}
                AlertDialog(onDismissRequest=dismiss,title={Text(p.title)},text={ NameField(value,p.label) {value=it} },confirmButton={TextButton({dismiss();p.onSave(value.trim())}, enabled=isValidName(value.trim())) {Text("Save")}},dismissButton={TextButton(dismiss){Text("Cancel")}})
            }
            is Panel.Password -> {
                var key by remember {mutableStateOf("")}
                var remember by remember {mutableStateOf(false)}
                val suggestions=remember { vm.vault.names() }
                AlertDialog(onDismissRequest=dismiss,title={Text("Password required")},text={
                    Column {
                        Text(p.message)
                        Spacer(Modifier.height(14.dp))
                        PasswordField(key) {key=it}
                        if (suggestions.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                                suggestions.take(6).forEach { name ->
                                    AssistChip(onClick={ vm.vaultPassword(name)?.let {key=it} },label={Text(name,maxLines=1,overflow=TextOverflow.Ellipsis)})
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth().clickable {remember=!remember}.padding(vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
                            Checkbox(remember,{remember=it});Spacer(Modifier.width(6.dp))
                            Text("Remember in vault",style=fonts.bodyMedium)
                        }
                    }
                },confirmButton={TextButton({dismiss();if(remember && p.archive.isNotBlank()) vm.savePassword(p.archive,key);p.use(key)},enabled=key.isNotEmpty()) {Text("Unlock")}},dismissButton={TextButton(dismiss){Text("Cancel")}})
            }
            is Panel.Target -> DestinationDialog(vm,p.title,p.start,dismiss) {dismiss();p.choose(it)}
            is Panel.MoveEntries -> ArchiveDestination(vm,p,dismiss)
            is Panel.Editor -> Editor(vm,p)
            else -> Sheet(dismiss) {
                when(p) {
                    Panel.Sort -> SortPanel(vm)
                    is Panel.Filter -> FilterPanel(vm,p)
                    is Panel.Hashes -> HashPanel(vm,p)
                    Panel.Storage -> StoragePanel(vm)
                    Panel.Shortcuts -> QuickPanel(vm)
                    is Panel.New -> NewPanel(vm,p.dir)
                    is Panel.Options -> FilePanel(vm,p.files)
                    is Panel.DeviceOptions -> DeviceOptions(vm,p)
                    is Panel.Details -> DetailsPanel(vm,p.node)
                    is Panel.ArchiveOptions -> ArchivePanel(vm,p.page)
                    is Panel.EntryOptions -> EntryPanel(vm,p)
                    is Panel.Comment -> CommentPanel(vm,p.page)
                    is Panel.PackFiles -> PackPanel(vm,p)
                    is Panel.Unpack -> UnpackPanel(vm,p)
                    is Panel.Choice -> {
                        SheetTitle(p.title)
                        p.list.forEachIndexed { i,label -> ChoiceRow(label,i==p.index,p.index<0) {dismiss();p.pick(i)} }
                    }
                    else -> Unit
                }
            }
        }
    }
}

@Composable
private fun ProgressDialog(vm: ValeModel, title: String) {
    val tick=vm.tick
    val finishing=vm.finalizing
    val canceling=vm.cancelRequested
    AlertDialog(onDismissRequest={},properties=DialogProperties(dismissOnBackPress=false,dismissOnClickOutside=false),title={Text(when {finishing->"Finishing…";canceling->"Canceling…";else->title})},text={
        Column {
            if (tick.detail.isNotBlank()) Text(tick.detail,style=fonts.bodyMedium,maxLines=1,overflow=TextOverflow.Ellipsis)
            Spacer(Modifier.height(15.dp))
            if (tick.total>0 && !finishing) {
                val fraction=(tick.done.toFloat()/tick.total).coerceIn(0f,1f)
                LinearProgressIndicator(progress={fraction},modifier=Modifier.fillMaxWidth().height(8.dp).clip(corners))
                Row(Modifier.fillMaxWidth().padding(top=10.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text("${sizeText(tick.done)} / ${sizeText(tick.total)}",Modifier.weight(1f),style=fonts.bodySmall)
                    Text("${(fraction*100).toInt()}%",style=fonts.titleSmall,color=colors.primary)
                }
            } else LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    },confirmButton={TextButton(vm::cancel,enabled=!finishing && !canceling) {Text("Cancel")}})
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Sheet(close: () -> Unit, body: @Composable ColumnScope.()->Unit) {
    ModalBottomSheet(onDismissRequest=close, sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true),containerColor=colors.surface,contentColor=colors.onSurface, shape=RoundedCornerShape(topStart=26.dp,topEnd=26.dp)) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(bottom=24.dp),content=body)
    }
}
@Composable
private fun SheetTitle(title:String, detail:String?=null) {
    Column(Modifier.fillMaxWidth().padding(start=22.dp,end=22.dp,bottom=12.dp)) {
        Text(title,style=fonts.headlineSmall,maxLines=2,overflow=TextOverflow.Ellipsis)
        if (detail!=null) {Spacer(Modifier.height(4.dp)); Text(detail,style=fonts.bodyMedium,color=colors.onSurfaceVariant)}
    }
}
@Composable
private fun ChoiceRow(title:String, active:Boolean, arrow:Boolean=false, onClick:()->Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick=onClick).padding(horizontal=22.dp,vertical=15.dp),verticalAlignment=Alignment.CenterVertically) {
        Text(title,Modifier.weight(1f),style=fonts.titleMedium,color=if (active) colors.primary else colors.onSurface)
        if (active) Icon(Icons.Outlined.Check,null,Modifier.size(22.dp),colors.primary)
        else if(arrow) Line(Mark.Arrow,18.dp,colors.onSurfaceVariant)
    }
}
@Composable
private fun SwitchRow(label:String,value:Boolean,onChange:(Boolean)->Unit) {
    Row(Modifier.fillMaxWidth().clip(corners).clickable {onChange(!value)}.heightIn(min=52.dp),verticalAlignment=Alignment.CenterVertically) {
        Text(label,Modifier.weight(1f),style=fonts.titleMedium); Switch(value,onChange)
    }
}
@Composable
internal fun Segment(labels: List<String>, selected: Int, change: (Int)->Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(colors.surfaceContainer).padding(4.dp), horizontalArrangement=Arrangement.spacedBy(3.dp)) {
        labels.forEachIndexed { idx,s ->
            val active=idx==selected
            Box(Modifier.weight(1f).heightIn(min=40.dp).clip(RoundedCornerShape(11.dp)).background(if(active) colors.primary else androidx.compose.ui.graphics.Color.Transparent).clickable {change(idx)},contentAlignment=Alignment.Center) {
                Text(s,style=fonts.titleSmall,fontSize=if(labels.size>3) 13.sp else 14.sp,maxLines=1,overflow=TextOverflow.Ellipsis,color=if(active) colors.onPrimary else colors.onSurfaceVariant)
            }
        }
    }
}
@Composable
internal fun Detail(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical=7.dp)) {
        Text(label,Modifier.weight(.95f),style=fonts.bodyMedium,color=colors.onSurfaceVariant)
        Text(value,Modifier.weight(1.3f),style=fonts.titleSmall)
    }
}
@Composable
private fun FileHead(n: Node, file: File?=null) {
    Row(Modifier.fillMaxWidth().padding(start=20.dp,end=20.dp,bottom=18.dp),verticalAlignment=Alignment.CenterVertically) {
        FileArt(n,file); Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(n.name,style=fonts.titleMedium,maxLines=2,overflow=TextOverflow.Ellipsis)
            Text(n.summary,style=fonts.bodySmall,color=colors.onSurfaceVariant)
        }
    }
    HorizontalDivider(color=colors.outlineVariant)
}
internal fun Kind.label()=when(this) {
    Kind.Archive->"Archives"; Kind.Folder->"Folders"; Kind.Document->"Documents"; Kind.Audio->"Audio"
    Kind.Video->"Videos"; Kind.Image->"Images"; Kind.Other->"Other"
}
internal val sizeFilters=listOf("Any size","Under 1 MB","1–100 MB","100 MB+")
internal val dayFilters=linkedMapOf(0 to "Any time", 1 to "Last 24 hours",7 to "Last 7 days",30 to "Last 30 days")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterPanel(vm:ValeModel, p:Panel.Filter) {
    var type by rememberSaveable {mutableStateOf(p.page?.filters?.type)}
    var size by rememberSaveable {mutableIntStateOf(p.page?.filters?.size ?: 0)}
    var days by rememberSaveable {mutableIntStateOf(p.page?.filters?.days ?: 0)}
    val types=listOf(null,Kind.Archive,Kind.Document,Kind.Image,Kind.Video,Kind.Audio,Kind.Folder,Kind.Other)
    @Composable fun options(label:String, list:List<String>, selected:Int, pick:(Int)->Unit) {
        Text(label,Modifier.padding(top=12.dp,bottom=5.dp),style=fonts.titleMedium)
        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            list.forEachIndexed { index,value ->
                val chosen=index==selected
                FilterChip(selected=chosen,onClick={pick(index)},shape=RoundedCornerShape(14.dp),
                    colors=FilterChipDefaults.filterChipColors(selectedContainerColor=colors.primary,selectedLabelColor=colors.onPrimary,containerColor=colors.surfaceContainer,labelColor=colors.onSurface),
                    border=null,label={Text(value,style=fonts.labelMedium)})
            }
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal=21.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            Text("Search filters",Modifier.weight(1f),style=fonts.headlineSmall)
            TextButton({type=null;size=0;days=0}) { Text("Reset") }
        }
        options("File type",types.map { it?.label() ?: "All types" },types.indexOf(type)) {type=types[it];if(type==Kind.Folder) size=0}
        if (type!=Kind.Folder) options("Size",sizeFilters,size) {size=it}
        options("Modified",dayFilters.values.toList(),dayFilters.keys.indexOf(days)) {days=dayFilters.keys.elementAt(it)}
        Spacer(Modifier.height(19.dp))
        SolidButton("Apply filters",Modifier.fillMaxWidth(),icon=Icons.Outlined.Tune) {
            val target=p.page ?: Page.Local(Group.Search)
            target.filters=FileFilters(type,size,days)
            vm.panel=null
            if(p.page==null) vm.show(target)
        }
    }
}

@Composable
private fun SortPanel(vm:ValeModel) {
    val pref=vm.prefs
    var sort by remember {mutableIntStateOf(pref.sort)}
    var desc by remember {mutableStateOf(pref.descending)}
    var first by remember {mutableStateOf(pref.foldersFirst)}
    SheetTitle("Sort files")
    sorts.forEachIndexed { i,s -> ChoiceRow(s,i==sort) {sort=i} }
    Column(Modifier.padding(horizontal=21.dp)) {
        Spacer(Modifier.height(7.dp)); Segment(listOf("Ascending","Descending"),if(desc) 1 else 0) {desc=it==1}
        Spacer(Modifier.height(10.dp)); SwitchRow("Folders first",first){first=it}
        Spacer(Modifier.height(10.dp)); SolidButton("Apply",Modifier.fillMaxWidth()) {vm.change(pref.copy(sort=sort,descending=desc,foldersFirst=first));vm.panel=null}
    }
}
@Composable
private fun StoragePanel(vm:ValeModel) {
    val disk=vm.snapshot.volume
    val stored=vm.snapshot.entries.filterNot {it.folder}
    SheetTitle("Internal storage", "${sizeText(disk.free)} available on this device")
    Column(Modifier.padding(horizontal=22.dp,vertical=10.dp)) {
        LinearProgressIndicator(progress={disk.ratio},modifier=Modifier.fillMaxWidth().height(9.dp).clip(corners),trackColor=colors.primaryContainer)
        Spacer(Modifier.height(14.dp))
        Detail("Space used","${sizeText(disk.used)} of ${sizeText(disk.total)}")
        Detail("Zipvale files","${sizeText(stored.sumOf {it.bytes})}  •  ${fileCount(stored.size)}")
        Text(if (vm.allAccess) "Manage your original files directly in internal storage." else "Allow device access, link a single folder or import individual files.",Modifier.padding(vertical=10.dp),style=fonts.bodyMedium,color=colors.onSurfaceVariant)
    }
    HorizontalDivider(color=colors.outlineVariant)
    ActionRow(Icons.Outlined.Smartphone,if (vm.allAccess) "Browse device files" else "Allow device access",next=true,onClick=vm::openStorage)
    ActionRow(Icons.Outlined.Link,"Linked folders",next=true) {vm.show(Page.Device())}
    ActionRow(Icons.Outlined.FileDownload,"Import files",next=true) {vm.pickDevice()}
    ActionRow(Icons.Outlined.FolderOpen,"Zipvale files",next=true) {vm.goToFolder("")}
    ActionRow(Icons.Outlined.Apps,"App backups",next=true) {vm.show(Page.Packages())}
}
@Composable
private fun QuickPanel(vm:ValeModel) {
    var chosen by remember {mutableStateOf(vm.prefs.quick)}
    SheetTitle("Categories","Choose the first four categories in order. All others appear in the second row.")
    shortcuts.forEachIndexed { i,s ->
        val active=i in chosen
        Row(Modifier.fillMaxWidth().clickable(enabled=active||chosen.size<4) {chosen=if(active) chosen-i else chosen+i}.padding(horizontal=21.dp,vertical=7.dp),verticalAlignment=Alignment.CenterVertically) {
            QuickArt(i,true); Spacer(Modifier.width(14.dp));Text(s,Modifier.weight(1f),style=fonts.titleMedium)
            if(active) Text((chosen.indexOf(i)+1).toString(),color=colors.primary,style=fonts.titleSmall)
            Checkbox(active,null,modifier=Modifier.padding(start=12.dp),enabled=active||chosen.size<4)
        }
    }
    SolidButton("Save shortcuts",Modifier.fillMaxWidth().padding(start=21.dp,end=21.dp,top=15.dp),enabled=chosen.size==4) {vm.change(vm.prefs.copy(quick=chosen));vm.panel=null}
}
@Composable
private fun NewPanel(vm:ValeModel,dir:String) {
    SheetTitle("Add to ${dir.substringAfterLast('/').ifBlank { "Zipvale files" }}")
    Row(Modifier.fillMaxWidth().padding(start=11.dp,end=11.dp,bottom=14.dp)) {
        FastAction("Folder", {Icon(Icons.Outlined.CreateNewFolder,"New folder")}) {vm.newFolder(dir)}
        FastAction("Text file", {Icon(Icons.AutoMirrored.Outlined.NoteAdd,"New text file")}) {vm.panel=Panel.Editor(dir)}
        FastAction("Archive", {Icon(Icons.Outlined.FolderZip,"New archive")}) {vm.choose(Purpose.PackFiles,dir)}
    }
    HorizontalDivider(Modifier.padding(horizontal=20.dp),color=colors.outlineVariant)
    Spacer(Modifier.height(5.dp))
    ActionRow(Icons.Outlined.FileDownload,"Import files","Copy files from your device",true) {vm.pickDevice()}
    ActionRow(Icons.Outlined.DriveFolderUpload,"Import folder",next=true,onClick=vm::pickFolder)
    ActionRow(Icons.Outlined.Apps,"Back up an app",next=true) {vm.show(Page.Packages())}
    ActionRow(Icons.Outlined.Refresh,"Refresh files",onClick=vm::refresh)
}
@Composable
private fun RowScope.FastAction(title:String, icon:@Composable ()->Unit, click:()->Unit) {
    Column(Modifier.weight(1f).clip(corners).clickable(onClick=click).padding(vertical=6.dp),horizontalAlignment=Alignment.CenterHorizontally) {
        Box(Modifier.size(46.dp).background(colors.primaryContainer, RoundedCornerShape(15.dp)),contentAlignment=Alignment.Center) {
            CompositionLocalProvider(LocalContentColor provides colors.onPrimaryContainer) { icon() }
        }
        Spacer(Modifier.height(7.dp)); Text(title,style=fonts.labelMedium,maxLines=1,overflow=TextOverflow.Ellipsis)
    }
}
@Composable
private fun FilePanel(vm:ValeModel,nodes:List<Node>) {
    val single=nodes.singleOrNull()
    val files=nodes.map {vm.lib.file(it.path)}
    val starred=nodes.all {it.path in vm.prefs.stars}
    if(single!=null) FileHead(single,files.first()) else SheetTitle("${nodes.size} selected",if (nodes.any { it.bytes<0 }) null else sizeText(nodes.sumOf {it.bytes}))
    Row(Modifier.fillMaxWidth().padding(horizontal=10.dp,vertical=12.dp),horizontalArrangement=Arrangement.SpaceEvenly) {
        if (nodes.all {it.type==Kind.Archive}) FastAction("Extract",{Line(Mark.Extract,22.dp)}) {if (single!=null) vm.archive(files.first(),true) else vm.batchExtract(nodes)}
        FastAction("Compress",{Line(Mark.Compress,21.dp)}) {vm.pack(nodes)}
        FastAction(if(starred) "Unstar" else if(single?.folder==true) "Bookmark" else "Star",{ Icon(if (starred) Icons.Filled.Star else Icons.Outlined.StarOutline,if(starred) "Remove from Starred" else "Add to Starred") }) {vm.star(nodes)}
        if (nodes.none {it.folder}) FastAction("Share",{ Icon(Icons.Outlined.Share,null,Modifier.size(21.dp)) }) {vm.send(files)}
    }
    HorizontalDivider(color=colors.outlineVariant)
    if (single?.type==Kind.Archive) ActionRow(Icons.Outlined.FolderOpen,"View archive") {vm.archive(files.first())}
    if (single?.ext=="apk" && !single.folder) ActionRow(Icons.Outlined.Android,"APK information") {vm.open(single)}
    if (single?.ext=="zip" && !single.folder) ActionRow(Icons.Outlined.Build,"Repair ZIP") {vm.repair(files.first())}
    ActionRow(Icons.Outlined.ContentCopy,"Copy") {vm.copySelection(nodes,false)}
    ActionRow(Icons.Outlined.ContentCut,"Cut") {vm.copySelection(nodes,true)}
    ActionRow(Icons.Outlined.SaveAlt,"Save to device") {vm.export(files)}
    if(single!=null) ActionRow(Icons.Outlined.DriveFileRenameOutline,"Rename") {vm.rename(single)}
    else ActionRow(Icons.Outlined.DriveFileRenameOutline,"Batch rename","Rename all with a pattern") {vm.renameMany(nodes)}
    if(single!=null && !single.folder) ActionRow(Icons.Outlined.Code,"Hex view","Inspect the first 8 KB of bytes") {vm.hexView(single)}
    ActionRow(Icons.Outlined.FolderOpen,"Copy to") {vm.transfer(nodes,false)}
    ActionRow(Icons.AutoMirrored.Outlined.DriveFileMove,"Move to") {vm.transfer(nodes,true)}
    if(single!=null) {
        if ((vm.current as? Page.Local)?.dir!=single.parent || (vm.current as? Page.Local)?.group!=Group.Files) ActionRow(Icons.Outlined.FolderOpen,"Show in folder") { vm.goToFolder(single.parent) }
        if(!single.folder) ActionRow(Icons.AutoMirrored.Outlined.OpenInNew,"Open with") {vm.send(files,true)}
        if(!single.folder) ActionRow(Icons.Outlined.Fingerprint,"Checksums") {vm.fingerprint(files.first())}
        ActionRow(Icons.Outlined.Info,"Details") {vm.panel=Panel.Details(single)}
    }
    ActionRow(Icons.Outlined.DeleteOutline,"Delete",danger=true) {vm.delete(nodes)}
}
@Composable
private fun DetailsPanel(vm:ValeModel,n:Node) {
    FileHead(n,vm.lib.file(n.path))
    val stats by produceState<Pair<Long,Int>?>(null,n.path) {
        if (n.folder && n.count<0) value=withContext(Dispatchers.IO) {
            var size=0L; var count=0
            runCatching { vm.lib.browse(n.path,true,true) { child ->
                if(!child.folder) size+=child.bytes.coerceAtLeast(0)
                if(child.parent==n.path) count++
                false
            }; size to count }.getOrNull() ?: (-1L to -1)
        } else value=n.bytes to n.count
    }
    Column(Modifier.padding(horizontal=22.dp,vertical=15.dp)) {
        Detail("Size",stats?.let { sizeText(it.first) } ?: "Calculating…"); Detail("Type",n.typeName); Detail("Location",location(n.parent)); Detail("Modified",dateText(n.time))
        if (n.folder) Detail("Contents",stats?.let {if(it.second<0) "Unavailable" else itemCount(it.second)} ?: "Counting…")
    }
    if(!n.folder) ActionRow(Icons.Outlined.FolderZip,"Open as archive") {vm.archive(vm.lib.file(n.path))}
}
@Composable
private fun ArchivePanel(vm:ValeModel,page:Page.Contents) {
    val b=page.book
    FileHead(Node(b.source.name,false,b.packed))
    Column(Modifier.padding(horizontal=22.dp,vertical=10.dp)) {
        val known=b.files.none {it.bytes<0}
        Detail("Contents","${fileCount(b.files.size)}  ·  ${b.nodes.size-b.files.size} folders")
        Detail("Packed size",sizeText(b.packed)); Detail("Unpacked size",if(known) sizeText(b.unpacked) else "Unknown")
        Detail("Modified",dateText(b.modified))
        if(vm.lib.local(b.source)) Detail("Location",location(vm.directoryOf(b)))
        if (known && b.unpacked > 0L && b.unpacked > b.packed) {
            val saved=b.unpacked-b.packed
            Detail("Space saved","${sizeText(saved)}  ·  ${decimal(100.0 * saved/b.unpacked)}%")
        }
        if (b.parts.size>1) Detail("Volumes",b.parts.size.toString())
        Detail("Protection",if(b.locked) b.files.firstNotNullOfOrNull {it.zipInfo?.encryption} ?: "Password" else "None detected")
        if(b.comment.isNotEmpty()) Detail("ZIP comment",b.comment)
    }
    HorizontalDivider(color=colors.outlineVariant)
    if (b.editable) ActionRow(Icons.Outlined.AddCircleOutline,"Add files or folders") {vm.choose(Purpose.Add,archive=page)}
    if (b.editable && b.zip) ActionRow(Icons.AutoMirrored.Outlined.Comment, if(b.comment.isEmpty()) "Add ZIP comment" else "Edit ZIP comment") {vm.panel=Panel.Comment(page)}
    if (b.locked) ActionRow(Icons.Outlined.Password,"Verify password") {vm.verify(b,"",true)}
    if(b.nodes.isNotEmpty()) {
        ActionRow(Icons.Outlined.Unarchive,"Extract here","Unpack without an extra folder") {vm.extractHere(b,page.place)}
        ActionRow(Icons.Outlined.Transform,"Convert archive","Save in another format or change protection") {vm.convert(b,page.place)}
    }
    ActionRow(Icons.Outlined.Verified,"Test archive","Read and check all files") {vm.verify(b)}
    ActionRow(Icons.Outlined.Fingerprint,if (b.parts.size==1) "Checksums" else "First part checksums") {vm.fingerprint(b.source)}
    if(b.nodes.isNotEmpty()) ActionRow(Icons.Outlined.FormatListBulleted,"Export contents list","CSV or text file for spreadsheets and records") {
        vm.panel=Panel.Choice("Export contents list",listOf("CSV (spreadsheet)","Plain text (.txt)"),-1) {i ->
            vm.exportListing(b,if(i==0) Listing.CSV else Listing.TXT)
        }
    }
    if(b.zip && b.parts.size==1 && !b.locked) ActionRow(Icons.Outlined.Build,"Repair ZIP") {vm.repair(b.source)}
    ActionRow(Icons.Outlined.Share,"Share${if(b.parts.size>1) " all parts" else ""}") {vm.send(b.parts)}
    ActionRow(Icons.Outlined.SaveAlt,"Save to device") {vm.export(b.parts)}
    ActionRow(Icons.AutoMirrored.Outlined.OpenInNew,"Open with") {vm.send(listOf(b.source),true)}
    if (b.writable) vm.lib.node(b.source).let { n ->
        val star=n.path in vm.prefs.stars
        ActionRow(if(star) Icons.Outlined.Star else Icons.Outlined.StarOutline, if(star) "Remove from Starred" else "Add to Starred") {vm.star(listOf(n))}
    }
}

@Composable
private fun NameField(value:String,label:String,set:(String)->Unit) {
    OutlinedTextField(value,set,Modifier.fillMaxWidth(),shape=corners,label={Text(label)},singleLine=true, isError=value.isNotBlank() && !isValidName(value.trim()), keyboardOptions=KeyboardOptions(imeAction=ImeAction.Done))
}
/** Four-segment strength bar with the honest bits-of-entropy estimate beneath. */
@Composable
private fun StrengthMeter(password:String) {
    val strength=remember(password) {PasswordStrength.of(password)}
    val tone=when(strength.level) {
        0,1 -> colors.error
        2 -> androidx.compose.ui.graphics.Color(0xFFED8B1C)
        else -> androidx.compose.ui.graphics.Color(0xFF0AB487)
    }
    if (password.isEmpty()) { Text("Use at least 12 characters, mixing words and symbols.",Modifier.padding(top=6.dp),style=fonts.bodySmall,color=colors.onSurfaceVariant); return }
    Column(Modifier.padding(top=8.dp)) {
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
            repeat(4) { i ->
                Box(Modifier.weight(1f).height(5.dp).clip(RoundedCornerShape(3.dp))
                    .background(if (i < strength.level + (if (strength.level==4) 0 else 1)) tone else colors.outlineVariant))
            }
        }
        Spacer(Modifier.height(5.dp))
        Row {
            Text(strength.label,style=fonts.titleSmall,color=tone)
            Spacer(Modifier.width(8.dp))
            Text("≈ ${strength.bits.toInt()} bits",style=fonts.bodySmall,color=colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun PasswordField(value:String,set:(String)->Unit) {
    var peek by remember {mutableStateOf(false)}
    OutlinedTextField(value,set,Modifier.fillMaxWidth(),shape=corners,label={Text("Password")},singleLine=true,
        visualTransformation=if (peek) VisualTransformation.None else PasswordVisualTransformation(), keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password,imeAction=ImeAction.Done),
        leadingIcon={Icon(Icons.Outlined.Lock,null,Modifier.size(19.dp))},trailingIcon={Tool(if(peek) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,"Show or hide password",colors.onSurfaceVariant){peek=!peek}})
}
@Composable
private fun Editor(vm:ValeModel,p:Panel.Editor) {
    val editing=p.name.isNotEmpty()
    var discard by remember {mutableStateOf(false)}
    fun close() { if(p.changed) discard=true else vm.panel=null }
    val clean=p.draftName.trim()
    val target=if(!editing && !clean.endsWith(".txt",true)) "$clean.txt" else clean
    Dialog(::close,properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.fillMaxSize(),color=colors.background) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                Top(if (editing) "Edit text" else "New text file",::close)
                Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal=19.dp)) {
                    if(!editing) NameField(p.draftName,"File name") {p.draftName=it;p.error=null}
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(p.draftText,{p.draftText=it},Modifier.fillMaxWidth().weight(1f),shape=corners,
                        colors=OutlinedTextFieldDefaults.colors(unfocusedContainerColor=colors.surface,focusedContainerColor=colors.surface),
                        label={Text(if(editing) p.name else "Content")})
                    p.error?.let { Text(it,Modifier.padding(top=10.dp),style=fonts.bodySmall,color=colors.error) }
                    Row(Modifier.fillMaxWidth().padding(vertical=14.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                        if (editing && p.error!=null) SolidButton("Save a copy",Modifier.weight(1f),soft=true) {
                            vm.panel=Panel.Editor(p.dir).also {it.draftName=stem(p.name)+" copy";it.draftText=p.draftText}
                        }
                        SolidButton("Save",Modifier.weight(1f),enabled=isValidName(clean) && isValidName(target)) {vm.textFile(p.dir,target,p.draftText,editing)}
                    }
                }
            }
        }
        if(discard) AlertDialog(onDismissRequest={discard=false}, title={Text("Discard changes?")},text={Text("Your edits haven’t been saved.")},
            confirmButton={TextButton({vm.panel=null}) {Text("Discard",color=colors.error)}},dismissButton={TextButton({discard=false}) {Text("Keep editing")}})
    }
}

@Composable
private fun DestinationDialog(vm: ValeModel,title: String,start:String,dismiss:()->Unit,device:(()->Unit)?=null,choose:(String)->Unit) {
    var path by remember {mutableStateOf(start)}
    val result=listing(vm,Group.Files,path,null,folders=true)
    val folders=result?.getOrNull().orEmpty()
    Dialog(dismiss) {
        Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(24.dp)) {
            Column(Modifier.padding(vertical=18.dp)) {
                Text(title,Modifier.padding(horizontal=20.dp,vertical=4.dp),style=fonts.titleLarge)
                if (vm.allAccess) ActionRow(Icons.Outlined.SwapHoriz, if (onPhone(path)) "Switch to Zipvale files" else "Switch to internal storage",next=true) {path=if(onPhone(path)) "" else INTERNAL}
                if (device!=null) ActionRow(Icons.Outlined.Smartphone,"Choose device folder",next=true,onClick=device)
                PathBar(path) {path=it}
                LazyColumn(Modifier.fillMaxWidth().weight(1f,fill=false).heightIn(min=85.dp,max=300.dp)) {
                    if(path.isNotEmpty() && path!=INTERNAL) item {ActionRow(Icons.Outlined.ArrowUpward,"Parent folder") {path=above(path)}}
                    if(folders.isEmpty()) item {Text(when {result==null -> "Loading…"; result.isFailure -> "Folder unavailable"; else -> "No subfolders"},Modifier.padding(20.dp),style=fonts.bodyMedium,color=colors.onSurfaceVariant)}
                    items(folders) {folder -> ActionRow(Icons.Outlined.Folder,folder.name,next=true) {path=folder.path}}
                }
                SolidButton("Use this folder",Modifier.fillMaxWidth().padding(horizontal=18.dp),enabled=result?.isSuccess==true) {choose(path)}
            }
        }
    }
}
@Composable
private fun Destination(vm:ValeModel,value:String,place:DeviceFolder?,set:(String,DeviceFolder?)->Unit) {
    var show by remember {mutableStateOf(false)}
    val scope=rememberCoroutineScope()
    val chooseDevice=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri!=null) scope.launch {
            val destination=withContext(Dispatchers.IO) {runCatching {vm.lib.device.root(uri)}.getOrNull()}
            if (destination!=null) set(value,destination) else vm.alert("Folder unavailable","Choose a different folder on your device.")
        }
    }
    Row(Modifier.fillMaxWidth().clip(corners).background(colors.surfaceContainerLow).clickable {show=true}.padding(14.dp),verticalAlignment=Alignment.CenterVertically) {
        Icon(if(place==null && !onPhone(value)) Icons.Outlined.FolderOpen else Icons.Outlined.Smartphone,null,Modifier.size(22.dp),colors.primary); Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(if(place==null && !onPhone(value)) "Save in Zipvale" else "Save on device",style=fonts.labelSmall,color=colors.onSurfaceVariant)
            Text(place?.name ?: location(value),style=fonts.titleSmall,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
        Line(Mark.Arrow,16.dp,colors.onSurfaceVariant)
    }
    if (show) DestinationDialog(vm,"Destination",value,{show=false},device={
        show=false
        runCatching {chooseDevice.launch(place?.uri)}.onFailure { vm.alert("Folder picker unavailable","Choose a destination in Zipvale files.") }
    }) {set(it,null);show=false}
}
@Composable
private fun PackPanel(vm:ValeModel,p:Panel.PackFiles) {
    var name by rememberSaveable {mutableStateOf(if (p.sources.size==1) p.sources[0].let { if(it.isDirectory) it.name else stem(it.name) } else "Archive")}
    var dest by rememberSaveable {mutableStateOf(p.dir)}
    var place by rememberSaveable {mutableStateOf(p.place)}
    var format by rememberSaveable {mutableStateOf(Pack.entries[vm.prefs.format])}
    var level by rememberSaveable {mutableIntStateOf(vm.prefs.level)}
    var lock by rememberSaveable {mutableStateOf(p.from?.locked==true)}
    var pass by remember {mutableStateOf("")}
    var confirm by remember {mutableStateOf("")}
    var saveToVault by rememberSaveable {mutableStateOf(false)}
    var split by rememberSaveable {mutableStateOf(false)}
    var size by rememberSaveable {mutableStateOf("10")}
    var more by remember {mutableStateOf(false)}
    var separate by rememberSaveable {mutableStateOf(p.sources.size>1 && (vm.current as? Page.Picker)?.purpose==Purpose.Batch)}
    var comment by rememberSaveable {mutableStateOf(p.from?.comment.orEmpty())}
    var showComment by rememberSaveable {mutableStateOf(comment.isNotEmpty())}
    var exclude by rememberSaveable {mutableStateOf(vm.prefs.exclude)}
    var showExclude by rememberSaveable {mutableStateOf(exclude.isNotBlank())}
    val patterns=remember(exclude) {excludePatterns(exclude)}
    val allowRaw=p.from==null && p.sources.singleOrNull()?.isFile==true
    fun chooseFormat(next: Pack) {
        val original = p.sources.singleOrNull()?.name
        if (allowRaw && original != null && format.raw != next.raw) {
            if (next.raw && name == stem(original)) name = original
            if (!next.raw && name == original) name = stem(original)
        }
        format = next
    }
    val encryption=format==Pack.Zip || (format==Pack.Seven && Build.VERSION.SDK_INT>=26)
    val choices=if(format.multi) levelOrder else levelOrder.drop(1)
    val effectiveLevel=if(level in choices) level else 1
    val passReady = !lock || (encryption && pass.isNotEmpty() && pass == confirm)
    val valid=(separate || isValidName(name.trim())) && passReady && (!split || !format.multi || (size.toIntOrNull() ?: 0) in 1..100000) && (format!=Pack.Zip || comment.toByteArray().size<=65535)
    SheetTitle(when {p.from!=null -> "Convert archive";separate -> "Batch compression";else -> "Create archive"},p.from?.let {"${it.source.name}  ·  Original kept"} ?: (itemCount(p.sources.size)+" selected"))
    Column(Modifier.fillMaxWidth().padding(horizontal=21.dp)) {
        if(p.sources.size>1) SwitchRow("Separate archives",separate) { separate=it }
        if(separate) Text("Each item gets its own archive using its original name.",style=fonts.bodySmall,color=colors.onSurfaceVariant)
        else OutlinedTextField(name,{name=it},Modifier.fillMaxWidth(),singleLine=true,label={Text("Archive name")}, shape=corners,suffix={ Text(".${format.ext}", color=colors.primary) },isError=name.isNotBlank() && !isValidName(name.trim()),keyboardOptions=KeyboardOptions(imeAction=ImeAction.Done))
        Spacer(Modifier.height(16.dp));Text("Format",style=fonts.titleSmall); Spacer(Modifier.height(7.dp))
        Segment(listOf("ZIP","7Z","TAR",if(format.ordinal>2) format.label else "More"),minOf(3,format.ordinal)) { if(it==3) more=true else chooseFormat(Pack.entries[it]) }
        if (more) AlertDialog(onDismissRequest={more=false},title={Text("Archive format")},text={
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Pack.entries.filter {!it.raw || allowRaw}.forEach { option -> ChoiceRow(option.label, format==option) {chooseFormat(option);more=false} }
                if (!allowRaw) Text("Single-stream formats require one file.",style=fonts.bodySmall,color=colors.onSurfaceVariant)
            }
        },confirmButton={TextButton({more=false}) {Text("Close")}})
        if (format != Pack.Tar) {
            Spacer(Modifier.height(16.dp)); Text("Compression",style=fonts.titleSmall); Spacer(Modifier.height(7.dp))
            // Presets are shortcuts over the same level enum, not a second setting.
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                listOf("Fastest" to STORE, "Balanced" to 1, "Smallest" to 2).forEach { (label,value) ->
                    val has=value in choices
                    FilterChip(selected=effectiveLevel==value && has, onClick={if(has) level=value}, enabled=has, label={Text(label)})
                }
            }
            Spacer(Modifier.height(7.dp))
            Segment(choices.map {levels[it]},choices.indexOf(effectiveLevel)) {level=choices[it]}
            if(effectiveLevel==STORE) Text("Store files without compression.",Modifier.padding(top=6.dp),style=fonts.bodySmall,color=colors.onSurfaceVariant)
        }
        Spacer(Modifier.height(10.dp))
        if(encryption || lock) {
            SwitchRow("Password protection",lock) {lock=it}
            if (lock && !encryption) {
                Text("This format can’t be encrypted. Choose ZIP or turn protection off to continue.",style=fonts.bodySmall,color=colors.error)
            } else if(lock) {
                PasswordField(pass) {pass=it}
                StrengthMeter(pass)
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    TextButton({ pass=PasswordGenerator.generate(); confirm=pass }) {
                        Icon(Icons.Outlined.AutoAwesome,null,Modifier.size(17.dp));Spacer(Modifier.width(7.dp));Text("Suggest")
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton({ pass="";confirm="" }) { Text("Clear") }
                }
                OutlinedTextField(confirm,{confirm=it},Modifier.fillMaxWidth(),shape=corners,singleLine=true,
                    label={Text("Confirm password")},
                    isError=confirm.isNotEmpty() && confirm!=pass,
                    supportingText=if(confirm.isNotEmpty() && confirm!=pass) {{Text("Passwords don’t match")}} else null,
                    visualTransformation=PasswordVisualTransformation(),
                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password,imeAction=ImeAction.Done))
                SwitchRow("Save in password vault",saveToVault) {saveToVault=it}
                if (saveToVault) Text("Stored encrypted by Android Keystore on this device only.",style=fonts.bodySmall,color=colors.onSurfaceVariant)
                Text("AES-256 protects file contents, not names. Passwords can’t be recovered.",Modifier.padding(vertical=7.dp),style=fonts.bodySmall,color=colors.onSurfaceVariant)
            }
        }
        if(format.multi) {
            SwitchRow("Split into parts",split) {split=it}
            if(split) OutlinedTextField(size,{size=it.filter(Char::isDigit).take(6)},Modifier.fillMaxWidth(),shape=corners,label={Text("Maximum part size")},suffix={Text("MB")},singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number))
        }
        Spacer(Modifier.height(6.dp))
        SwitchRow("Exclude files",showExclude) {showExclude=it}
        if (showExclude) {
            OutlinedTextField(exclude,{exclude=it},Modifier.fillMaxWidth(),shape=corners,singleLine=true,
                label={Text("Patterns")},placeholder={Text("*.tmp, .DS_Store")},
                supportingText={Text(if(patterns.isEmpty()) "Wildcards like *.log are matched against file names." else "${patterns.size} pattern${if(patterns.size==1) "" else "s"} will be left out of this archive")})
        }
        if(format==Pack.Zip) {
            if(showComment) ZipCommentField(comment) {comment=it}
            else TextButton({showComment=true}) { Icon(Icons.AutoMirrored.Outlined.Comment,null,Modifier.size(18.dp));Spacer(Modifier.width(8.dp));Text("Add ZIP comment") }
        }
        Spacer(Modifier.height(12.dp));Destination(vm,dest,place) {dir,device -> dest=dir;place=device}
        Spacer(Modifier.height(20.dp));SolidButton(when {separate->"Create ${p.sources.size} archives";p.from!=null->"Convert and save";else->"Create archive"},Modifier.fillMaxWidth(),mark=Mark.Compress,enabled=valid) {
            val base=name.trim().removeSuffix(".${format.ext}").ifEmpty {"Archive"}
            val opts=PackJob(if(separate) "Batch" else if(format.raw) name.trim() else base,format,effectiveLevel,if(encryption && lock) pass else "",if(format.multi && split) size.toInt() else 0, if(format==Pack.Zip) comment else "", separate, if(showExclude) patterns else emptyList())
            val device=place
            if (lock && encryption && saveToVault && pass.isNotEmpty()) vm.savePassword(opts.name, pass)
            if (p.from!=null) vm.repack(p.from,dest,device,opts)
            else if (device==null) vm.create(p.sources,dest,opts) else vm.createOnDevice(p.sources,device,opts)
        }
    }
}
@Composable
private fun UnpackPanel(vm:ValeModel,p:Panel.Unpack) {
    val b=p.book
    val files=remember(p) {b.selected(p.keys)}
    var dest by rememberSaveable {mutableStateOf(p.dir)}
    var place by rememberSaveable {mutableStateOf(p.place)}
    var folder by rememberSaveable {mutableStateOf(vm.prefs.newFolder)}
    var name by rememberSaveable {mutableStateOf(cleanName(stem(b.source.name)))}
    var pass by remember {mutableStateOf(b.password)}
    var conflict by remember {mutableStateOf(p.options.conflict) }
    var flatten by remember {mutableStateOf(p.options.flatten)}
    var deleteAfter by remember {mutableStateOf(p.options.deleteSource)}
    var extensions by remember {mutableStateOf(p.options.extensions)}
    var pattern by remember {mutableStateOf(p.options.pattern)}
    var more by rememberSaveable {mutableStateOf(false)}
    val needKey=b.locked && b.password.isEmpty()
    val choosing = remember(more) {mutableStateOf(false)}
    if (choosing.value) {
        AlertDialog(
            onDismissRequest={choosing.value=false},
            title={Text("If a file already exists")},
            text={
                Column {
                    Conflict.entries.forEach { option ->
                        Row(Modifier.fillMaxWidth().clickable {conflict=option;choosing.value=false}
                            .heightIn(min=48.dp).padding(vertical=4.dp),
                            verticalAlignment=Alignment.CenterVertically) {
                            RadioButton(selected=option==conflict,onClick={conflict=option;choosing.value=false})
                            Spacer(Modifier.width(6.dp))
                            Text(option.label,style=fonts.bodyLarge)
                        }
                    }
                }
            },
            confirmButton={TextButton({choosing.value=false}) {Text("Done")}}
        )
    }
    SheetTitle(if (p.keys.isEmpty()) "Extract archive" else "Extract selection",b.source.name+"  •  "+fileCount(files.size))
    Column(Modifier.fillMaxWidth().padding(horizontal=21.dp)) {
        Spacer(Modifier.height(5.dp)); Destination(vm,dest,place) {dir,device -> dest=dir;place=device}
        Spacer(Modifier.height(10.dp)); SwitchRow("Create a new folder",folder) {folder=it}
        if (folder) NameField(name,"Folder name") {name=it}
        if (needKey) { Spacer(Modifier.height(10.dp));PasswordField(pass) {pass=it} }
        Spacer(Modifier.height(4.dp))
        ChoiceRow("If files exist: ${conflict.short}",false) {choosing.value=true}
        if (conflict == Conflict.NewerOnly) Text("Only newer files in the archive replace existing ones.",Modifier.padding(start=22.dp,end=22.dp,bottom=6.dp),style=fonts.bodySmall,color=colors.onSurfaceVariant)
        if (conflict == Conflict.Overwrite) Text("Existing files with the same names will be replaced.",Modifier.padding(start=22.dp,end=22.dp,bottom=6.dp),style=fonts.bodySmall,color=colors.onSurfaceVariant)
        SwitchRow("Flatten folders",flatten) {flatten=it}
        if (flatten) Text("All files go directly into the destination. Name clashes follow the policy above.",Modifier.padding(start=22.dp,end=22.dp,bottom=6.dp),style=fonts.bodySmall,color=colors.onSurfaceVariant)
        if (!more) TextButton({more=true},Modifier.padding(start=12.dp)) {
            Icon(Icons.Outlined.Tune,null,Modifier.size(18.dp));Spacer(Modifier.width(8.dp));Text("Filters and cleanup")
        } else {
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(extensions,{extensions=it},Modifier.fillMaxWidth(),shape=corners,
                label={Text("Only these extensions")},placeholder={Text("jpg png  (empty = all)")},singleLine=true)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(pattern,{pattern=it},Modifier.fillMaxWidth(),shape=corners,
                label={Text("Name pattern")},placeholder={Text("*.log or photo-2024*")},singleLine=true)
            Spacer(Modifier.height(4.dp))
            SwitchRow("Delete archive after success",deleteAfter) {deleteAfter=it}
            if (deleteAfter) Text("Only removed when every selected file extracts without skips.",Modifier.padding(start=22.dp,end=22.dp,bottom=6.dp),style=fonts.bodySmall,color=colors.onSurfaceVariant)
        }
        Spacer(Modifier.height(8.dp))
        val filtered = if (extensions.isBlank() && pattern.isBlank()) files else null
        val size=remember(files,extensions,pattern) {filtered?.sumOf {it.bytes.coerceAtLeast(0)} ?: -1L}
        val label=when {
            size>0 -> "Extract  •  ${sizeText(size)}"
            size==0L && filtered!=null -> "Extract"
            else -> "Extract with filters"
        }
        SolidButton(label,Modifier.fillMaxWidth(),mark=Mark.Extract,enabled=(!folder || isValidName(name.trim())) && (!needKey || pass.isNotEmpty()) && b.nodes.isNotEmpty()) {
            val device=place; val folderName=if(folder) name.trim() else null
            val options=ExtractOptions(conflict,flatten,extensions,pattern,deleteAfter)
            // Remember the policy so the next extraction starts from the same choices.
            vm.change(vm.prefs.copy(conflict=conflict.ordinal,flatten=flatten,newFolder=folder,deleteAfter=deleteAfter))
            if (device==null) vm.extract(p.copy(options=options),dest,folderName,pass)
            else vm.extractOnDevice(p.copy(options=options),device,folderName,pass)
        }
        Text("Zip Slip protection and free-space checks always run.",Modifier.padding(vertical=14.dp),style=fonts.bodySmall,color=colors.onSurfaceVariant)
    }
}
