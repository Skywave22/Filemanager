package com.agon.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.agon.app.data.*
import com.agon.app.ui.components.*
import com.agon.app.viewmodel.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun ToolsScreen(vm:ValeModel) {
    Column(Modifier.fillMaxSize()) {
        Top("Tools") {
            Tool(Icons.Outlined.Add,"New file or folder") {vm.panel=Panel.New(vm.startDirectory)}
            Tool(Icons.Outlined.Settings,"Settings") {vm.show(Page.Settings())}
        }
        LazyColumn(contentPadding=PaddingValues(bottom=24.dp)) {
            item {
                Section("Archive tools")
                GroupCard(Modifier.padding(top=6.dp)) {
                    ActionRow(Icons.Outlined.FolderZip,"Create archive","Compress, encrypt or split files",true) {vm.choose(Purpose.PackFiles)}
                    ActionRow(Icons.Outlined.Unarchive,"Extract archives","Extract all, selected items or a batch",true) {vm.choose(Purpose.Unpack)}
                    ActionRow(Icons.Outlined.LibraryAdd,"Batch compression","One archive per selected file or folder",true) {vm.choose(Purpose.Batch)}
                    ActionRow(Icons.Outlined.Transform,"Convert archive","Change the format or password",true) {vm.choose(Purpose.Convert)}
                    ActionRow(Icons.Outlined.Verified,"Test archive","Check integrity and passwords",true) {vm.choose(Purpose.Verify)}
                    ActionRow(Icons.Outlined.Build,"Repair ZIP","Recover intact files to a new copy",true) {vm.choose(Purpose.Repair)}
                }
            }
            item {
                Spacer(Modifier.height(18.dp)); Section("File utilities")
                GroupCard(Modifier.padding(top=6.dp)) {
                    ActionRow(Icons.Outlined.PieChartOutline,"Storage analysis","See file sizes by category",true) {vm.analyze(false)}
                    ActionRow(Icons.Outlined.FileCopy,"Find duplicates","Compare file contents using SHA-256",true) {vm.analyze(true)}
                    ActionRow(Icons.Outlined.Fingerprint,"File checksums","Calculate SHA-256 and CRC32",true) {vm.choose(Purpose.Digest)}
                    ActionRow(Icons.Outlined.Apps,"App backups",next=true) {vm.show(Page.Packages())}
                    ActionRow(Icons.Outlined.VideoLibrary,"Video player","Open a video without importing a copy",true,onClick=vm::pickVideos)
                }
            }
            item {
                Spacer(Modifier.height(18.dp)); Section("Find & inspect")
                GroupCard(Modifier.padding(top=6.dp)) {
                    ActionRow(Icons.Outlined.DriveFileRenameOutline,"Batch rename","Select files in a folder, then rename them with a pattern",true) {
                        vm.panel=Panel.Info("Batch rename",
                            "Open a folder, long-press to select files, then choose Batch rename in the selection menu.\n\nPatterns support {name}, {ext}, {n}, {nn} and {nnn}.")
                    }
                    ActionRow(Icons.Outlined.Search,"Search file contents","Find text inside documents and logs",true) {
                        vm.panel=Panel.Patterns("Search file contents",
                            "Case-insensitive plain-text search across readable text files. Large files over 2 MB are skipped so the scan stays fast.",
                            "") {vm.searchContents(it)}
                    }
                    Finder.entries.forEach { finder ->
                        ActionRow(Icons.Outlined.Search,"Find ${finder.title.lowercase()}",finder.description,true) {vm.find(finder)}
                    }
                }
            }
            if(!vm.allAccess) item {TextButton({vm.manageAccess()},Modifier.padding(start=12.dp,top=10.dp)) {Text("Include internal storage in scans")}}
        }
    }
}

@Composable
fun AnalysisScreen(vm:ValeModel,p:Page.Analysis) {
    val values=p.breakdown.entries.sortedByDescending {it.value.second}
    val total=values.sumOf {it.value.second}
    val count=values.sumOf {it.value.first}
    Column(Modifier.fillMaxSize()) {
        Top("Storage analysis",vm::back) {Tool(Icons.Outlined.Refresh,"Refresh analysis") {vm.back();vm.analyze(false)}}
        LazyColumn(contentPadding=PaddingValues(bottom=18.dp)) {
            item {
                GroupCard {
                    Column(Modifier.padding(19.dp)) {
                        Text(if(p.withDevice) "Visible files on this device" else "Private storage only",style=fonts.titleSmall,color=colors.onSurfaceVariant)
                        Text(sizeText(total),style=fonts.headlineLarge)
                        Text(fileCount(count),style=fonts.bodyMedium,color=colors.onSurfaceVariant)
                        if(total>0) Row(Modifier.padding(top=16.dp).height(12.dp).fillMaxWidth().clip(corners), horizontalArrangement=Arrangement.spacedBy(2.dp)) {
                            values.filter {it.value.second>0}.forEach { (type,pair) ->
                                Spacer(Modifier.weight(pair.second.toFloat()/total).fillMaxHeight().background(categoryColors[type.category()]))
                            }
                        }
                    }
                }
                Spacer(Modifier.height(18.dp));Section("By file type")
                GroupCard(Modifier.padding(top=6.dp)) {
                    for((type,pair) in values) Row(Modifier.fillMaxWidth().clickable {
                        if (type==Kind.Other) vm.show(Page.Local(Group.Search).also {it.filters=FileFilters(type)}) else vm.shortcut(type.category())
                    }.padding(horizontal=16.dp,vertical=14.dp),verticalAlignment=Alignment.CenterVertically) {
                        QuickArt(type.category(),true);Spacer(Modifier.width(13.dp))
                        Column(Modifier.weight(1f)) { Text(type.label(),style=fonts.titleMedium);Text(fileCount(pair.first),style=fonts.bodySmall,color=colors.onSurfaceVariant) }
                        Text(sizeText(pair.second),style=fonts.titleSmall); Spacer(Modifier.width(7.dp));Line(Mark.Arrow,16.dp,colors.outline)
                    }
                }
                if(count==0) Text("No visible files found.",Modifier.padding(20.dp),style=fonts.bodyMedium,color=colors.onSurfaceVariant)
                SolidButton("Browse large files",Modifier.fillMaxWidth().padding(20.dp),icon=Icons.Outlined.Layers) {vm.shortcut(7)}
            }
        }
    }
}

private fun Kind.category() = when(this) {Kind.Archive->1;Kind.Video->5;Kind.Audio->4;Kind.Document->3;Kind.Image->2;else->7}

@Composable
fun DuplicateScreen(vm:ValeModel,p:Page.Duplicates) {
    val groups by produceState(p.groups,vm.storageVersion) {
        value=withContext(Dispatchers.IO) {p.groups.map {group -> group.filter {node ->
            val f=vm.lib.file(node.path); f.isFile && f.length()==node.bytes && f.lastModified()==node.time
        }}.filter {it.size>1}}
    }
    Column(Modifier.fillMaxSize()) {
        Top("Duplicates",vm::back) {Tool(Icons.Outlined.Refresh,"Rescan") {vm.back();vm.analyze(true)}}
        if(groups.isEmpty()) EmptyState(Art.Search,"No duplicate files","No matching copies found among readable, non-empty files.","Browse files") {vm.tab(1)}
        else LazyColumn(contentPadding=PaddingValues(bottom=22.dp)) {
            item {
                Text("${groups.size} matching ${if(groups.size==1) "set" else "sets"}  ·  ${sizeText(groups.sumOf {it.first().bytes*(it.size-1)})} in extra copies",Modifier.padding(horizontal=21.dp,vertical=8.dp),style=fonts.bodyMedium,color=colors.onSurfaceVariant)
            }
            groups.forEach { group ->
                item { Text("${group.size} copies  ·  ${sizeText(group.first().bytes)} each",Modifier.padding(start=21.dp,top=18.dp,bottom=8.dp),style=fonts.titleSmall) }
                items(group.size) {index->
                    val n=group[index]
                    Box(Modifier.padding(horizontal=18.dp).clip(corners).background(colors.surface)) {
                        NodeRow(n,vm.lib.file(n.path),subtitle=location(n.parent),divider=false,more={vm.options(listOf(n))}) {vm.open(n)}
                    }
                }
            }
        }
    }
}

@Suppress("DEPRECATION")
@Composable
fun HashPanel(vm:ValeModel,p:Panel.Hashes) {
    val clipboard=LocalClipboardManager.current
    var expected by remember {mutableStateOf("")}
    var copied by remember {mutableStateOf("")}
    Column(Modifier.fillMaxWidth().padding(horizontal=21.dp)) {
        Text("File checksums",style=fonts.headlineSmall)
        Text(p.name,style=fonts.bodyMedium,color=colors.onSurfaceVariant,maxLines=2,overflow=TextOverflow.Ellipsis)
        listOf("SHA-256" to p.sha,"CRC32" to p.crc).forEach { (type,hash)->
            Row(Modifier.fillMaxWidth().padding(top=12.dp),verticalAlignment=Alignment.CenterVertically) {
                Text(type,Modifier.weight(1f),style=fonts.titleMedium)
                Tool(if(copied==type) Icons.Outlined.Check else Icons.Outlined.ContentCopy,"Copy $type",colors.primary) {clipboard.setText(AnnotatedString(hash));copied=type}
            }
            SelectionContainer {Text(hash,style=fonts.bodySmall,color=colors.onSurfaceVariant,fontFamily=FontFamily.Monospace)}
        }
        Spacer(Modifier.height(18.dp))
        OutlinedTextField(expected,{expected=it},Modifier.fillMaxWidth(),shape=corners,singleLine=true,label={Text("Compare with a checksum")})
        if(expected.isNotBlank()) {
            val equal=expected.trim().equals(p.sha,true) || expected.trim().equals(p.crc,true)
            Text(if(equal) "Checksums match" else "Checksums don’t match",Modifier.padding(top=9.dp),color=if(equal) colors.primary else colors.error)
        }
        SolidButton("Done",Modifier.fillMaxWidth().padding(top=18.dp)) {vm.panel=null}
    }
}
