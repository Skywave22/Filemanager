package com.agon.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.agon.app.data.*
import com.agon.app.ui.theme.Sun
import com.agon.app.viewmodel.*
import java.io.File

val colors @Composable get() = MaterialTheme.colorScheme
val fonts @Composable get() = MaterialTheme.typography
val corners = RoundedCornerShape(16.dp)
val panelShape = RoundedCornerShape(22.dp)

@Composable
fun GroupCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.padding(horizontal=20.dp).fillMaxWidth().clip(panelShape).background(colors.surface)
        .border(.75.dp,colors.outlineVariant,panelShape),content=content)
}

@Composable
fun GroupHeader(title: String, label: String, icon: ImageVector, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start=20.dp,end=11.dp),verticalAlignment=Alignment.CenterVertically) {
        Text(title,Modifier.weight(1f),style=fonts.titleLarge)
        Row(Modifier.heightIn(min=40.dp).clip(corners).clickable(role=Role.Button,onClick=click).padding(horizontal=9.dp),verticalAlignment=Alignment.CenterVertically) {
            Icon(icon,null,Modifier.size(16.dp),colors.primary)
            Spacer(Modifier.width(5.dp)); Text(label,style=fonts.titleSmall,color=colors.primary)
        }
    }
}

@Composable
fun ValeNavigation(current: Int, select: (Int) -> Unit) {
    Surface(color=colors.background) {
        Column(Modifier.navigationBarsPadding()) {
            HorizontalDivider(color=colors.outlineVariant,thickness=.7.dp)
            Row(Modifier.fillMaxWidth().heightIn(min=72.dp).padding(horizontal=6.dp),verticalAlignment=Alignment.CenterVertically) {
                val names = listOf("Home", "Files", "Starred", "Activity", "Tools")
                listOf(0,1,4,2,3).forEach { i ->
                    val active = i == current
                    val tint by animateColorAsState(if(active) colors.primary else colors.onSurfaceVariant,label="Tab color")
                    Column(Modifier.weight(1f).clip(corners).selectable(active,role=Role.Tab,onClick={ select(i) }).padding(vertical=10.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                        if(i==4) Icon(Icons.Rounded.GridView,null,Modifier.size(25.dp),tint)
                        else {
                            val icon=when(i) {0->Mark.Home;1->Mark.Files;2->Mark.Star;else->Mark.Clock}
                            Line(icon,24.dp,tint,filled=active && icon!=Mark.Clock,stroke=if(active) 2.1f else 1.8f)
                        }
                        Spacer(Modifier.height(5.dp))
                        Text(names[i],style=fonts.labelSmall,color=tint,fontWeight=if(active) FontWeight.Bold else FontWeight.Medium,maxLines=1)
                    }
                }
            }
        }
    }
}

@Composable
fun Tool(icon: ImageVector, label: String, tint: Color = colors.onSurface, action: () -> Unit) {
    IconButton(onClick = action) { Icon(icon, label, tint = tint, modifier = Modifier.size(23.dp)) }
}
@Composable
fun Top(title: String, back: (() -> Unit)? = null, tools: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().heightIn(min=70.dp).padding(start = if (back == null) 20.dp else 12.dp, end=10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (back != null) {
            IconButton(back) { Box(Modifier.size(39.dp).background(colors.surface,CircleShape).border(.75.dp,colors.outlineVariant,CircleShape), contentAlignment=Alignment.Center) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack,"Back",Modifier.size(21.dp))
            } }
            Spacer(Modifier.width(8.dp))
        }
        Text(title, Modifier.weight(1f), style = if (back == null) fonts.headlineMedium else fonts.titleLarge, maxLines=1, overflow=TextOverflow.Ellipsis)
        tools()
    }
}
@Composable
fun FindBar(text: String, hint: String, set: (String) -> Unit, back: () -> Unit, focusOnOpen:Boolean = true, filters: (() -> Unit)? = null) {
    val request = remember { FocusRequester() }
    val focus = LocalFocusManager.current
    Row(Modifier.fillMaxWidth().padding(horizontal=6.dp, vertical=10.dp), verticalAlignment=Alignment.CenterVertically) {
        Tool(Icons.AutoMirrored.Outlined.ArrowBack, "Close search", action=back)
        Row(Modifier.weight(1f).padding(end=if(filters==null) 10.dp else 0.dp).background(colors.surface, CircleShape).border(.8.dp,colors.outlineVariant,CircleShape).heightIn(min=48.dp).padding(start=16.dp), verticalAlignment=Alignment.CenterVertically) {
            BasicTextField(text, set, Modifier.weight(1f).focusRequester(request), singleLine=true, textStyle=fonts.bodyLarge.copy(color=colors.onSurface), cursorBrush= SolidColor(colors.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions=KeyboardActions(onSearch={ focus.clearFocus() }), decorationBox = { input ->
                    if (text.isEmpty()) Text(hint, color=colors.onSurfaceVariant, maxLines=1); input()
                })
            if (text.isNotEmpty()) Tool(Icons.Outlined.Close,"Clear search") { set("") } else Spacer(Modifier.width(16.dp))
        }
        if (filters!=null) Tool(Icons.Outlined.Tune,"Search filters",colors.primary,filters)
    }
    LaunchedEffect(Unit) { if (focusOnOpen) request.requestFocus() }
}

@Composable
fun SolidButton(title: String, modifier: Modifier = Modifier, icon: ImageVector? = null, mark: Mark? = null, soft: Boolean = false, enabled: Boolean = true, click: () -> Unit) {
    val fg = if (soft) colors.onPrimaryContainer else colors.onPrimary
    Button(click, modifier.heightIn(min=53.dp), shape=corners, enabled=enabled, colors=ButtonDefaults.buttonColors(containerColor=if (soft) colors.primaryContainer else colors.primary, contentColor=fg), contentPadding=PaddingValues(horizontal=12.dp, vertical=12.dp)) {
        if (icon != null) Icon(icon, null, Modifier.size(21.dp))
        if (mark != null) Line(mark, if (mark == Mark.Compress) 22.dp else 23.dp, stroke = if (mark == Mark.Compress) 2.05f else 1.9f)
        if (mark != null || icon != null) Spacer(Modifier.width(9.dp))
        Text(title, style=fonts.titleMedium, maxLines=1, overflow=TextOverflow.Ellipsis, textAlign=TextAlign.Center)
    }
}

@Composable
fun Section(text: String, action: String? = null, click: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(start=20.dp, end=12.dp).heightIn(min=40.dp), verticalAlignment=Alignment.CenterVertically) {
        Text(text, style=fonts.titleLarge, modifier=Modifier.weight(1f))
        if (action != null && click != null) Row(Modifier.clip(corners).clickable(onClick=click).padding(horizontal=7.dp,vertical=10.dp), verticalAlignment=Alignment.CenterVertically) {
            Text(action, style=fonts.titleSmall, color=colors.primary)
            Spacer(Modifier.width(4.dp)); Line(Mark.Arrow, 16.dp, colors.primary, stroke=2.2f)
        }
    }
}

@Composable
fun Loading() { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(33.dp),strokeWidth = 3.dp) } }

enum class Art(val icon: ImageVector) {
    Star(Icons.Outlined.StarOutline), Folder(Icons.Outlined.FolderOpen), Search(Icons.Outlined.Search), Clock(Icons.Outlined.History),
    Error(Icons.Outlined.ErrorOutline), Pack(Icons.Outlined.FolderZip), File(Icons.Outlined.InsertDriveFile)
}
@Composable
fun EmptyState(art: Art, title: String, description: String, action: String? = null, click: (() -> Unit)? = null) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=32.dp,vertical=30.dp), horizontalAlignment=Alignment.CenterHorizontally, verticalArrangement=Arrangement.Center) {
        Box(Modifier.size(102.dp).background(colors.primaryContainer.copy(alpha=.52f), CircleShape),contentAlignment=Alignment.Center) {
            Box(Modifier.size(76.dp).background(colors.surface,CircleShape),contentAlignment=Alignment.Center) {
                if (art==Art.Pack) Image(androidx.compose.ui.res.painterResource(com.agon.app.R.drawable.extract_art),null,Modifier.size(55.dp))
                else Icon(art.icon,null,Modifier.size(36.dp),if(art==Art.Star) Sun else colors.primary)
            }
        }
        Spacer(Modifier.height(20.dp)); Text(title, style=fonts.titleLarge, textAlign=TextAlign.Center)
        Spacer(Modifier.height(7.dp)); Text(description, color=colors.onSurfaceVariant, style=fonts.bodyMedium, textAlign=TextAlign.Center)
        if (click!=null && action!=null) { Spacer(Modifier.height(16.dp)); FilledTonalButton(click, colors=ButtonDefaults.filledTonalButtonColors(containerColor=colors.primaryContainer,contentColor=colors.onPrimaryContainer)) { Text(action) } }
    }
}

@Composable
fun MoreButton(label: String, action: () -> Unit) {
    IconButton(action, modifier=Modifier.size(43.dp)) { Icon(Icons.Outlined.MoreVert, label, tint=colors.onSurfaceVariant, modifier=Modifier.size(22.dp)) }
}

@Composable
fun NodeRow(n: Node, file: File? = null, subtitle: String = n.summary, star: Boolean = false, selected: Boolean = false,
            selecting: Boolean = false, grid: Boolean = false, divider: Boolean = true, more: (() -> Unit)? = null,
            toggle: (() -> Unit)? = null, archive: Book? = null, click: () -> Unit) {
    val bg by animateColorAsState(if (selected) colors.primaryContainer else Color.Transparent, label="selected")
    val rowModifier = Modifier.fillMaxWidth().background(bg).combinedClickable(onLongClick = toggle ?: more, onClick = click)
    val mark: @Composable () -> Unit = {
        Box(if (toggle != null) Modifier.clip(RoundedCornerShape(7.dp)).clickable(onClickLabel=if (selected) "Deselect" else "Select",onClick=toggle) else Modifier, contentAlignment=Alignment.Center) {
            if (selected) Box(Modifier.size(if (grid) 60.dp else 44.dp).background(colors.primary, CircleShape), contentAlignment=Alignment.Center) { Icon(Icons.Outlined.Check, "Selected", tint=colors.onPrimary) }
            else FileArt(n,file, if (grid) 60.dp else 44.dp, archive)
        }
    }
    val markers: @Composable () -> Unit = {
        if (n.locked) Icon(Icons.Outlined.Lock, "Encrypted", Modifier.size(16.dp), colors.onSurfaceVariant)
        if (star) Icon(Icons.Filled.Star,"Starred",Modifier.size(19.dp),Sun)
        if (selecting && toggle != null) Checkbox(selected, {toggle()})
        else if (more != null) MoreButton("Options for ${n.name}", more)
        else if (n.folder) Icon(Icons.Outlined.ChevronRight,null,Modifier.size(23.dp),colors.onSurfaceVariant)
    }
    if (grid) {
        Box(Modifier.padding(5.dp).clip(panelShape).background(colors.surface).border(.75.dp,colors.outlineVariant,panelShape).then(rowModifier)) {
            Column(Modifier.fillMaxWidth().padding(start=8.dp,end=8.dp,top=24.dp,bottom=15.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                mark(); Spacer(Modifier.height(10.dp))
                Text(n.name, style=fonts.titleSmall,maxLines=1,overflow=TextOverflow.Ellipsis)
                Text(if (n.folder) n.summary else sizeText(n.bytes),style=fonts.bodySmall,color=colors.onSurfaceVariant,maxLines=1)
            }
            Row(Modifier.align(Alignment.TopEnd), verticalAlignment=Alignment.CenterVertically) { markers() }
        }
    } else Column(rowModifier) {
        Row(Modifier.fillMaxWidth().heightIn(min=71.dp).padding(start=13.dp, end=if (more != null || selecting) 3.dp else 14.dp,top=9.dp,bottom=9.dp),verticalAlignment=Alignment.CenterVertically) {
            mark(); Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f).padding(end=6.dp)) {
                Text(n.name,style=fonts.titleMedium, maxLines=1,overflow=TextOverflow.Ellipsis)
                Spacer(Modifier.height(3.dp))
                Text(subtitle, style=fonts.bodySmall, color=colors.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
            }
            markers()
        }
        if (divider) HorizontalDivider(Modifier.padding(start=69.dp,end=15.dp), thickness=.75.dp,color=colors.outlineVariant)
    }
}

@Composable
fun FileList(vm: ValeModel, entries: List<Node>, page: Page, key: String = "", local: Boolean = true,
             grid: Boolean = vm.prefs.grid, checkMode: Boolean = page.selected.isNotEmpty(),
             more: ((Node) -> Unit)? = null, toggle: ((Node) -> Unit)? = null, open: (Node) -> Unit) {
    val state = androidx.compose.runtime.key(key, grid) { rememberLazyGridState() }
    LazyVerticalGrid(columns=if (grid) GridCells.Adaptive(140.dp) else GridCells.Fixed(1),state=state,modifier=Modifier.fillMaxSize(),contentPadding=PaddingValues(horizontal=if(grid) 12.dp else 17.dp,vertical=4.dp)) {
        itemsIndexed(entries, key={ _,n -> n.path }, contentType={ _,n -> n.type }) { i,n ->
            val top=if(i==0) 20.dp else 0.dp
            val bottom=if(i==entries.lastIndex) 20.dp else 0.dp
            val shape=RoundedCornerShape(top,top,bottom,bottom)
            Box(if(grid) Modifier else Modifier.clip(shape).background(colors.surface)) {
                NodeRow(n,if (local && !n.folder) vm.lib.file(n.path) else null,star=local && n.path in vm.prefs.stars,
                    selected=n.path in page.selected, selecting=checkMode, grid=grid, divider=i<entries.lastIndex,
                    more=more?.let { { it(n) } }, toggle=toggle?.let { { it(n) } }, archive=(page as? Page.Contents)?.book) { open(n) }
            }
        }
        item(span={ GridItemSpan(maxLineSpan) }) { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
fun PathBar(dir: String, root: String = "Zipvale files", change: (String) -> Unit) {
    val scroll = rememberScrollState()
    Row(Modifier.fillMaxWidth().padding(horizontal=18.dp,vertical=4.dp).clip(corners).background(colors.surface).border(.8.dp,colors.outlineVariant,corners).horizontalScroll(scroll).padding(horizontal=9.dp), verticalAlignment=Alignment.CenterVertically) {
        val base = if (onPhone(dir)) INTERNAL else ""
        val parts = dir.removePrefix(base).split('/').filter { it.isNotEmpty() }
        (listOf(if (base.isEmpty()) root else location(base)) + parts).forEachIndexed { index,s ->
            if (index>0) Line(Mark.Arrow, 14.dp, colors.outline)
            Row(Modifier.clip(corners).clickable { change(if (index==0) base else join(base, parts.take(index).joinToString("/"))) }.padding(horizontal=6.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically) {
                if (index==0) { Icon(Icons.Outlined.FolderOpen,null,Modifier.size(19.dp),colors.primary); Spacer(Modifier.width(6.dp)) }
                Text(s,style=fonts.titleSmall,color=if(index==parts.size) colors.primary else colors.onSurfaceVariant, maxLines=1)
            }
        }
    }
    LaunchedEffect(dir, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
}

@Composable
fun SortRow(vm: ValeModel, page: Page, nodes: List<Node>, recent: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(start=13.dp,end=8.dp),verticalAlignment=Alignment.CenterVertically) {
        if (recent) Text(itemCount(nodes.size),Modifier.padding(start=7.dp),style=fonts.labelMedium,color=colors.onSurfaceVariant)
        else Row(Modifier.clip(corners).clickable { vm.panel=Panel.Sort }.padding(horizontal=7.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically) {
            Icon(if (vm.prefs.descending) Icons.Outlined.ArrowDownward else Icons.Outlined.ArrowUpward,null,Modifier.size(17.dp),colors.onSurfaceVariant)
            Spacer(Modifier.width(6.dp)); Text(sorts[vm.prefs.sort],style=fonts.titleSmall,color=colors.onSurfaceVariant)
        }
        Spacer(Modifier.weight(1f))
        if (nodes.isNotEmpty()) Tool(Icons.Outlined.SelectAll,"Select all",colors.onSurfaceVariant) { page.selected=nodes.map { it.path }.toSet() }
        GridButton(vm)
    }
}
@Composable
fun GridButton(vm: ValeModel) {
    Tool(if (vm.prefs.grid) Icons.AutoMirrored.Outlined.ViewList else Icons.Outlined.GridView,"Change layout",colors.onSurfaceVariant) { vm.change(vm.prefs.copy(grid=!vm.prefs.grid)) }
}
@Composable
fun Footer(content: @Composable RowScope.() -> Unit) {
    Column(Modifier.background(colors.surface)) {
        HorizontalDivider(color=colors.outlineVariant)
        Row(Modifier.fillMaxWidth().padding(horizontal=18.dp,vertical=13.dp), horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically, content=content)
    }
}
