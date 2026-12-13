package com.agon.app.ui.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.agon.app.data.*
import com.agon.app.ui.components.*
import com.agon.app.viewmodel.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ActionRow(icon: ImageVector, title: String, note: String? = null, next: Boolean = false, danger: Boolean = false, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick=onClick).heightIn(min=54.dp).padding(horizontal=21.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically) {
        Icon(icon,null,Modifier.size(22.dp), if (danger) colors.error else colors.primary)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title,style=fonts.titleMedium,color=if (danger) colors.error else colors.onSurface)
            if (note!=null) Text(note,style=fonts.bodySmall,color=colors.onSurfaceVariant,maxLines=3,overflow=TextOverflow.Ellipsis)
        }
        if (next) Line(Mark.Arrow,18.dp,colors.onSurfaceVariant)
    }
}
@Composable
private fun SubHead(text: String) {
    Text(text,Modifier.padding(start=21.dp,end=21.dp,top=15.dp,bottom=10.dp),style=fonts.titleLarge)
}

@Composable
fun SettingsScreen(vm: ValeModel) {
    val prefs=vm.prefs
    val context = LocalContext.current
    Column(Modifier.fillMaxSize()) {
        Top("Settings",vm::back)
        LazyColumn(contentPadding=PaddingValues(bottom=30.dp)) {
            item { SubHead("Appearance") }
            item { GroupCard {
                ActionRow(Icons.Outlined.Palette,"Theme",themes[prefs.theme],true) {vm.panel=Panel.Choice("Theme",themes,prefs.theme) {vm.change(prefs.copy(theme=it))}}
                ActionRow(Icons.Outlined.GridView,"Default layout",if(prefs.grid) "Grid" else "List",true) {vm.panel=Panel.Choice("File layout",listOf("List","Grid"),if (prefs.grid) 1 else 0) {vm.change(prefs.copy(grid=it==1))}}
                ActionRow(Icons.Outlined.Tune,"Categories","Arrange your first row of shortcuts",true) {vm.panel=Panel.Shortcuts}
                Row(Modifier.fillMaxWidth().clickable {vm.change(prefs.copy(hidden=!prefs.hidden))}.padding(horizontal=21.dp,vertical=5.dp),verticalAlignment=Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Visibility,null,Modifier.size(22.dp),colors.primary); Spacer(Modifier.width(16.dp))
                    Text("Show hidden files",Modifier.weight(1f),style=fonts.titleMedium)
                    Switch(prefs.hidden,{vm.change(prefs.copy(hidden=it))})
                }
            } }
            item { SubHead("Archives") }
            item { GroupCard {
                ActionRow(Icons.Outlined.FolderZip,"Default format",Pack.entries[prefs.format].label,true) {
                    vm.panel=Panel.Choice("Default format",Pack.entries.filterNot {it.raw}.map {it.label},prefs.format) {vm.change(prefs.copy(format=it))}
                }
                ActionRow(Icons.Outlined.Compress,"Compression level",levels[prefs.level],true) {vm.panel=Panel.Choice("Compression level",levelOrder.map {levels[it]},levelOrder.indexOf(prefs.level)) {vm.change(prefs.copy(level=levelOrder[it]))}}
                ActionRow(Icons.Outlined.FilterAlt,"Excluded by default",if(prefs.exclude.isBlank()) "None" else prefs.exclude,true) {vm.panel=Panel.Patterns("Default exclude patterns","Files matching these wildcards are left out of new archives. Separate with commas: *.tmp, .DS_Store, Thumbs.db. Leave empty to include everything.",prefs.exclude){vm.change(prefs.copy(exclude=it))}}
                ActionRow(Icons.Outlined.Apps,"App backups","Save installed APK files as ZIP archives",true) {vm.show(Page.Packages())}
            } }
            item { SubHead("Extraction") }
            item { GroupCard {
                ActionRow(Icons.Outlined.FilePresent,"Existing files",Conflict.entries.getOrNull(prefs.conflict)?.short ?: Conflict.KeepBoth.short,true) {
                    vm.panel=Panel.Choice("If a file already exists",Conflict.entries.map {it.label},prefs.conflict) {vm.change(prefs.copy(conflict=it))}
                }
                Row(Modifier.fillMaxWidth().clickable {vm.change(prefs.copy(newFolder=!prefs.newFolder))}.padding(horizontal=21.dp,vertical=5.dp),verticalAlignment=Alignment.CenterVertically) {
                    Icon(Icons.Outlined.CreateNewFolder,null,Modifier.size(22.dp),colors.primary); Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Create a new folder",style=fonts.titleMedium)
                        Text("Extract each archive into its own folder by default",style=fonts.bodySmall,color=colors.onSurfaceVariant)
                    }
                    Switch(prefs.newFolder,{vm.change(prefs.copy(newFolder=it))})
                }
                Row(Modifier.fillMaxWidth().clickable {vm.change(prefs.copy(flatten=!prefs.flatten))}.padding(horizontal=21.dp,vertical=5.dp),verticalAlignment=Alignment.CenterVertically) {
                    Icon(Icons.Outlined.FolderOff,null,Modifier.size(22.dp),colors.primary); Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Flatten folders",style=fonts.titleMedium)
                        Text("Write files directly into the destination",style=fonts.bodySmall,color=colors.onSurfaceVariant)
                    }
                    Switch(prefs.flatten,{vm.change(prefs.copy(flatten=it))})
                }
                Row(Modifier.fillMaxWidth().clickable {vm.change(prefs.copy(deleteAfter=!prefs.deleteAfter))}.padding(horizontal=21.dp,vertical=5.dp),verticalAlignment=Alignment.CenterVertically) {
                    Icon(Icons.Outlined.DeleteOutline,null,Modifier.size(22.dp),if(prefs.deleteAfter) colors.error else colors.primary); Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Delete archive after extract",style=fonts.titleMedium,color=if(prefs.deleteAfter) colors.error else colors.onSurface)
                        Text("Only after a fully verified extraction. Off by default",style=fonts.bodySmall,color=colors.onSurfaceVariant)
                    }
                    Switch(prefs.deleteAfter,{vm.change(prefs.copy(deleteAfter=it))})
                }
            } }
            item { SubHead("Security") }
            item { GroupCard {
                val names=remember(vm.panel) {runCatching {vm.vault.names()}.getOrDefault(emptyList())}
                ActionRow(Icons.Outlined.Password,"Password vault",
                    if(names.isEmpty()) "No saved passwords" else "${itemCount(names.size)} saved • encrypted by Android Keystore",true) {
                    vm.panel=Panel.Choice("Saved passwords",names+listOf("Clear all saved"),-1) { i ->
                        if (i==names.size) {
                            vm.panel=Panel.Confirm("Clear the vault?","All saved passwords are permanently erased from this device. Archives stay encrypted; you can still type passwords manually.","Erase",true) {vm.vault.clear();vm.message("Vault cleared")}
                        } else vm.panel=Panel.Confirm("Remove ${names[i]}?","Forget this saved password for ${names[i]}. The archive itself is unchanged.","Remove") {vm.forgetPassword(names[i])}
                    }
                }
                ActionRow(Icons.Outlined.Shield,"Security model",
                    "AES-256 ZIP, Keystore vault, no plaintext on disk",true) {
                    vm.alert("How Zipvale protects data", "ZIP archives use AES-256 when a password is set. File names are not encrypted by the ZIP format — anyone can list contents even with a password.\n\nSaved passwords live in a single vault file encrypted with a 256-bit key that never leaves the Android Keystore. There is no plaintext password anywhere on disk and no logging of secrets.\n\nPassword recovery is impossible by design: without the password, data cannot be decrypted. Use the Suggest button to generate strong passwords.")
                }
            } }
            item { SubHead("Storage & access") }
            item { GroupCard {
                ActionRow(Icons.Outlined.Storage,"Internal storage",sizeText(vm.snapshot.volume.free)+" free",true) {vm.panel=Panel.Storage}
                ActionRow(Icons.Outlined.FolderOpen,"File manager access",if(vm.allAccess) "Device access enabled" else "Only files and folders you choose",true) {vm.manageAccess()}
                ActionRow(Icons.Outlined.VideoLibrary,"Video library",if(vm.allAccess || vm.videoAccess==2) "Device videos included" else if(vm.videoAccess==1) "Selected videos only" else "Choose videos or allow access",true) {vm.shortcut(5)}
                ActionRow(Icons.Outlined.CleaningServices,"Clear preview cache","Remove unused temporary copies") {vm.clearPreviews()}
            } }
            item { SubHead("About Zipvale") }
            item { GroupCard {
                ActionRow(Icons.Outlined.Info,"Formats and help",next=true) {
                    vm.alert("Using Zipvale", "Tap + for a new file, folder or archive. Hold a file or tap its icon to select it. Use search filters to narrow results by type, size and date.\n\nOpen Audio or Videos to play local media. Double-tap to skip 10 seconds or use the down arrow to keep playing while you browse. Supported codecs depend on your device.\n\nCreate ZIP, 7Z, TAR and compressed TAR archives, or compress one file with GZIP, BZIP2, XZ, LZ4 or Zstandard. ZIP and compatible 7Z archives support passwords.\n\nUse the menu beside an archive entry to rename, replace or move it. Choose Separate archives to batch compress, or hold an archive under Extract to select several. Tools → Repair ZIP creates a recovery copy from intact, unencrypted entries.\n\nOpen and extract common archives including RAR, RAR5, ISO, CAB and CPIO. Not all encryption or compression methods are supported. Import every part of a split archive together.")
                }
                ActionRow(Icons.Outlined.Shield,"Privacy and local files",next=true) {
                    vm.alert("Files stay on your device", "Zipvale works offline. Device storage and linked folders show your original files. Changes, moves and deletions there affect the originals. You can manage storage access in Android settings or unlink individual folders.\n\nZipvale files is private app storage. Save important copies to your device before uninstalling or clearing app data.\n\nPreviewing and sharing may create temporary copies in the app cache. Passwords are not stored.")
                }
                ActionRow(Icons.Outlined.Article,"Open-source notices",next=true) {
                    val choices = context.assets.list("notices").orEmpty().map {it.removeSuffix(".txt")}
                    vm.panel=Panel.Choice("Open-source notices",choices,-1) {vm.show(Page.Notice(choices[it]))}
                }
            } }
            item { Text("Zipvale  1.0",Modifier.padding(start=21.dp,top=20.dp),style=fonts.bodySmall,color=colors.onSurfaceVariant) }
        }
    }
}

@Composable
fun NoticeScreen(vm: ValeModel,p: Page.Notice) {
    val context=LocalContext.current
    val text by produceState<String?>(null, p.name) { value=withContext(Dispatchers.IO) { runCatching { context.assets.open("notices/${p.name}.txt").bufferedReader().use {it.readText()} }.getOrElse {"Notice could not be read."} } }
    Column(Modifier.fillMaxSize()) {
        Top(p.name,vm::back)
        if (text==null) Loading() else SelectionContainer(Modifier.verticalScroll(rememberScrollState()).padding(20.dp)) {Text(text.orEmpty(),style=fonts.bodySmall)}
    }
}

@Composable
fun ActivityScreen(vm: ValeModel) {
    val history=vm.prefs.log
    val days=remember(history) {
        val day=SimpleDateFormat("MMM d, yyyy",Locale.getDefault())
        history.groupBy { day.format(Date(it.time)) }
    }
    Column(Modifier.fillMaxSize()) {
        Top("Activity") {
            if (history.isNotEmpty()) Tool(Icons.Outlined.DeleteSweep,"Clear activity") {
                vm.panel=Panel.Confirm("Clear activity?","This clears the log, not your files.","Clear",true) {vm.change(vm.prefs.copy(log=emptyList()))}
            }
        }
        if (history.isEmpty()) EmptyState(Art.Clock,"No activity yet","Completed transfers, archive operations and file changes will appear here.","Browse files") {vm.tab(1)}
        else LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=20.dp)) {
            days.forEach { (day,events) ->
                item {Text(day,Modifier.padding(start=21.dp,top=8.dp,bottom=10.dp),style=fonts.titleSmall,color=colors.onSurfaceVariant)}
                items(events.size) { i ->
                    val e=events[i]
                    val top=if(i==0) 20.dp else 0.dp
                    val end=if(i==events.lastIndex) 20.dp else 0.dp
                    val accent=when(e.action) {
                        "Deleted" -> colors.error
                        "Extracted","Tested" -> Color(0xFF0AB487)
                        "Compressed","Backed up" -> Color(0xFFED8B1C)
                        else -> colors.primary
                    }
                    Column(Modifier.padding(horizontal=20.dp).clip(RoundedCornerShape(top,top,end,end)).background(colors.surface)) {
                        Row(Modifier.fillMaxWidth().clickable(enabled=e.path!=null) {vm.openEvent(e)}.padding(horizontal=15.dp,vertical=14.dp),verticalAlignment=Alignment.CenterVertically) {
                            Box(Modifier.size(42.dp).background(accent.copy(alpha=.12f),RoundedCornerShape(14.dp)),contentAlignment=Alignment.Center) {
                                when(e.action) {
                                    "Compressed","Backed up" -> Line(Mark.Compress,21.dp,accent)
                                    "Extracted" -> Line(Mark.Extract,22.dp,accent)
                                    else -> Icon(when(e.action) {"Deleted"->Icons.Outlined.DeleteOutline;"Imported"->Icons.Outlined.FileDownload;"Exported"->Icons.Outlined.FileUpload;"Tested"->Icons.Outlined.Verified;"Renamed"->Icons.Outlined.Edit;"Copied"->Icons.Outlined.ContentCopy;else->Icons.Outlined.InsertDriveFile},null,tint=accent,modifier=Modifier.size(21.dp))
                                }
                            }
                            Spacer(Modifier.width(13.dp))
                            Column(Modifier.weight(1f)) {
                                Text(e.name,style=fonts.titleMedium,maxLines=1,overflow=TextOverflow.Ellipsis)
                                Spacer(Modifier.height(3.dp))
                                Text("${e.action}  ·  ${dateText(e.time).substringAfterLast('·').trim()}",style=fonts.bodySmall,color=colors.onSurfaceVariant)
                            }
                            if (e.path!=null) Line(Mark.Arrow,16.dp,colors.onSurfaceVariant)
                        }
                        if (i!=events.lastIndex) HorizontalDivider(Modifier.padding(start=70.dp,end=16.dp),color=colors.outlineVariant)
                    }
                }
                item {Spacer(Modifier.height(12.dp))}
            }
        }
    }
}

@Composable
fun PackagesScreen(vm: ValeModel) {
    var retry by remember {mutableIntStateOf(0)}
    val packages by produceState<Result<List<AppBackup>>?>(null,retry) {value=withContext(Dispatchers.IO) { runCatching {vm.lib.apps()} }}
    Column(Modifier.fillMaxSize()) {
        Top("App backups",vm::back)
        Text("Choose a launchable app to back up its APK files. This won’t copy private app data or settings.",Modifier.padding(start=20.dp,end=20.dp,bottom=16.dp),style=fonts.bodyMedium,color=colors.onSurfaceVariant)
        when {
            packages==null -> Loading()
            packages?.isFailure==true -> EmptyState(Art.Error,"Apps unavailable","Could not read installed packages.","Retry") {retry++}
            packages?.getOrNull().isNullOrEmpty() -> EmptyState(Art.Folder,"No available packages","There are no readable apps on this device.")
            else -> LazyColumn {items(packages!!.getOrThrow(),key={it.id}) { app -> ActionRow(Icons.Outlined.Android,app.label,"${app.id}  •  ${sizeText(app.bytes)}",true) {vm.backup(app)} }}
        }
    }
}
