package com.agon.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.agon.app.data.*
import com.agon.app.ui.components.*
import com.agon.app.viewmodel.*

@Composable
internal fun PasteBar(vm:ValeModel, path:String, folder:DeviceFolder?=null) {
    val pending=vm.clipboard ?: return
    Footer {
        Tool(Icons.Outlined.Close,"Cancel paste",action=vm::clearClipboard)
        Column(Modifier.weight(1f)) {
            Text(if(pending.cut) "Move" else "Copy",style=fonts.titleSmall)
            Text(pending.items.singleOrNull()?.name ?: itemCount(pending.items.size),style=fonts.bodySmall,color=colors.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
        SolidButton("Paste here",icon=Icons.Outlined.ContentPaste) {vm.paste(path,folder)}
    }
}

@Composable
internal fun ZipCommentField(comment:String, update:(String)->Unit) {
    val length=remember(comment) {comment.toByteArray().size}
    OutlinedTextField(comment,update,Modifier.fillMaxWidth(),shape=corners,label={Text("ZIP comment")},minLines=2,maxLines=5,
        isError=length>65535,supportingText={Text(if(length>65535) "Maximum 65,535 UTF-8 bytes" else "Comments are visible without a password.")})
}

@Composable
internal fun CommentPanel(vm:ValeModel, page:Page.Contents) {
    var text by rememberSaveable {mutableStateOf(page.book.comment)}
    Column(Modifier.padding(horizontal=22.dp)) {
        Text("Archive comment",style=fonts.headlineSmall)
        Text(page.book.source.name,Modifier.padding(top=4.dp,bottom=16.dp),color=colors.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
        ZipCommentField(text) {text=it}
        Spacer(Modifier.height(14.dp))
        SolidButton(if(text.isEmpty()) "Remove comment" else "Save comment",Modifier.fillMaxWidth(),enabled=text!=page.book.comment && text.toByteArray().size<=65535) {vm.updateComment(page,text)}
    }
}

@Composable
internal fun EntryPanel(vm:ValeModel,p:Panel.EntryOptions) {
    val page=p.page
    val book=page.book
    val node=remember(book,p.paths) {p.paths.singleOrNull()?.let {path -> book.nodes.find {it.path==path}}}
    Column(Modifier.fillMaxWidth().padding(start=21.dp,end=21.dp,bottom=13.dp)) {
        if(node==null) Text("${itemCount(p.paths.size)} selected",style=fonts.titleLarge)
        else {
            Row(verticalAlignment=Alignment.CenterVertically) {
                FileArt(node,archive=book);Spacer(Modifier.width(13.dp))
                Column(Modifier.weight(1f)) {
                    Text(node.name,style=fonts.titleMedium,maxLines=2,overflow=TextOverflow.Ellipsis)
                    Text(node.summary,style=fonts.bodySmall,color=colors.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(10.dp));Detail("Location",node.parent.ifBlank {"Archive root"})
            Detail("Modified",dateText(node.time))
            if(node.folder) Detail("Size",sizeText(node.bytes))
            else node.zipInfo?.let {info ->
                Detail("Compression",info.method+"  ·  "+sizeText(info.packed))
                info.encryption?.let { Detail("Encryption",it) }
                info.crc?.let { Detail("CRC32",it.toString(16).uppercase().padStart(8,'0')) }
                if(!info.comment.isNullOrEmpty()) Detail("Comment",info.comment)
            }
        }
    }
    HorizontalDivider(color=colors.outlineVariant)
    if(node!=null && !node.folder) ActionRow(Icons.Outlined.Visibility,"Preview") {page.selected=emptySet();vm.preview(book,node)}
    ActionRow(Icons.Outlined.Unarchive,"Extract selection") {vm.extractPanel(book,p.paths)}
    if (book.editable) {
        if (node!=null) ActionRow(Icons.Outlined.DriveFileRenameOutline,"Rename") {vm.renameEntry(page,node.path)}
        ActionRow(Icons.AutoMirrored.Outlined.DriveFileMove,"Move within archive") {vm.panel=Panel.MoveEntries(page,p.paths)}
        if(node!=null && !node.folder) ActionRow(Icons.Outlined.FindReplace,"Replace file","Keep the entry’s current name and location") {
            vm.show(Page.Picker(Purpose.Replace,page,vm.directoryOf(book),node.path))
        }
        ActionRow(Icons.Outlined.DeleteOutline,"Remove from archive",danger=true) {vm.removeEntries(page,p.paths)}
    }
}

@Composable
internal fun ArchiveDestination(vm:ValeModel,p:Panel.MoveEntries,dismiss:()->Unit) {
    var dir by rememberSaveable {mutableStateOf("")}
    var name by rememberSaveable {mutableStateOf("")}
    var adding by rememberSaveable {mutableStateOf(false)}
    val available=remember(p,dir) {p.page.book.nodes.filter {it.folder && it.parent==dir && !included(it.path,p.paths)}.sortedBy {it.name.lowercase()}}
    val target=if(adding) join(dir,name.trim()) else dir
    val valid=(!adding || isValidName(name.trim())) && !included(target,p.paths) && p.paths.any {above(it)!=target}
    Dialog(dismiss) {
        Surface(shape=RoundedCornerShape(24.dp)) {
            Column(Modifier.fillMaxWidth().imePadding().padding(vertical=16.dp)) {
                Row(Modifier.padding(start=20.dp,end=8.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text("Move in archive",Modifier.weight(1f),style=fonts.titleLarge)
                    Tool(if(adding) Icons.Outlined.Close else Icons.Outlined.CreateNewFolder,if(adding) "Cancel new folder" else "New folder",colors.primary) {adding=!adding;name=""}
                }
                PathBar(dir,"Archive") {dir=it}
                if(adding) OutlinedTextField(name,{name=it},Modifier.fillMaxWidth().padding(horizontal=18.dp),label={Text("Folder name")},shape=corners,singleLine=true)
                else LazyColumn(Modifier.weight(1f,fill=false).heightIn(max=290.dp)) {
                    if(dir.isNotEmpty()) item {ActionRow(Icons.Outlined.ArrowUpward,"Parent folder") {dir=above(dir)}}
                    if(available.isEmpty()) item { Text("No subfolders here",Modifier.padding(20.dp),style=fonts.bodySmall,color=colors.onSurfaceVariant) }
                    items(available,key={it.path}) {n ->ActionRow(Icons.Outlined.Folder,n.name,next=true) {dir=n.path}}
                }
                SolidButton("Move here",Modifier.fillMaxWidth().padding(horizontal=17.dp,vertical=9.dp),enabled=valid) {
                    vm.editArchive(p.page,emptyList(),emptySet(),change=EntryChange(move=p.paths,destination=target))
                }
            }
        }
    }
}
