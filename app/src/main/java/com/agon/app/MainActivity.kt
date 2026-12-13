package com.agon.app

import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.agon.app.data.*
import com.agon.app.ui.components.*
import com.agon.app.ui.screens.*
import com.agon.app.ui.theme.AgonAppTheme
import com.agon.app.viewmodel.*
import java.io.File
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val model by viewModels<ValeModel>()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) receive(intent)
        setContent {
            val dark = when (model.prefs.theme) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
            val darkBars=dark || model.playback?.mini==false
            LaunchedEffect(darkBars) {
                val style = if (darkBars) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0x55000000)
                enableEdgeToEdge(style, style)
                if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
            }
            AgonAppTheme(dark) { Zipvale(model) }
        }
    }
    override fun onResume() {
        super.onResume()
        model.refreshStorage()
    }
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // The OS is reclaiming the process: flag running work as interrupted, not silently "canceled".
        if (level >= TRIM_MEMORY_RUNNING_LOW) model.onTrimMemory()
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }
    @Suppress("DEPRECATION")
    private fun receive(i: Intent?) {
        if (i == null) return
        val items = runCatching {
            val uris = when (i.action) {
                Intent.ACTION_VIEW -> listOfNotNull(i.data)
                Intent.ACTION_SEND -> listOfNotNull(i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
                Intent.ACTION_SEND_MULTIPLE -> i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
                else -> emptyList()
            }
            uris.filter { it.scheme == "content" && it.authority != "$packageName.files" }.distinct()
        }.getOrDefault(emptyList())
        if (items.isNotEmpty()) {
            if (i.type?.startsWith("video/")==true || i.type?.startsWith("audio/")==true) model.openVideos(items) else model.incoming(items)
        }
    }
}

private fun Context.sendFiles(call: Call.Send) {
    val view = call.view
    val uris = ArrayList(call.files.map { FileProvider.getUriForFile(this, "$packageName.files", it) } + call.documents.map { it.uri })
    val name = call.files.firstOrNull()?.name ?: call.documents.first().node.name
    val type = if (uris.size == 1) mime(name) else "*/*"
    val i = when {
        view -> Intent(Intent.ACTION_VIEW).setDataAndType(uris.first(), type)
        uris.size == 1 -> Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uris.first())
        else -> Intent(Intent.ACTION_SEND_MULTIPLE).setType(type).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
    }
    i.clipData = ClipData.newUri(contentResolver, name, uris.first()).also { data ->
        uris.drop(1).forEach { data.addItem(ClipData.Item(it)) }
    }
    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    val chooser = Intent.createChooser(i, if (view) "Open with" else "Share files")
    chooser.putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(this, MainActivity::class.java)))
    startActivity(chooser)
}

@Composable
private fun SystemActions(vm: ValeModel, snacks: SnackbarHostState) {
    val context = LocalContext.current
    val select = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == android.app.Activity.RESULT_OK) {
            val i = r.data
            val uris = buildList {
                i?.data?.let { add(it) }
                i?.clipData?.let { clips -> repeat(clips.itemCount) { clips.getItemAt(it).uri?.let { u -> add(u) } } }
            }.distinct()
            if (uris.isNotEmpty()) vm.importFiles(uris)
        }
    }
    val videos = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.openVideos(uris)
    }
    val videoGrant = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {vm.videoAccessResult()}
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { vm.treeResult(it) }
    val link = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> if (uri != null) vm.link(uri) }
    val access = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { vm.accessResult() }
    val legacyAccess = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { vm.accessResult() }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        vm.saveResult(if (r.resultCode == android.app.Activity.RESULT_OK) r.data?.data else null)
    }
    LaunchedEffect(vm) {
        for (call in vm.calls) {
            try {
                when (call) {
                    is Call.Message -> launch { snacks.currentSnackbarData?.dismiss(); snacks.showSnackbar(call.text) }
                    is Call.Send -> context.sendFiles(call)
                    is Call.Tree -> folder.launch(null)
                    Call.LinkFolder -> link.launch(null)
                    Call.OpenVideos -> videos.launch(arrayOf("video/*"))
                    Call.OpenAudio -> videos.launch(arrayOf("audio/*"))
                    Call.ReadVideos -> videoGrant.launch(when {
                        Build.VERSION.SDK_INT>=34 -> arrayOf(android.Manifest.permission.READ_MEDIA_VIDEO,android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
                        Build.VERSION.SDK_INT>=33 -> arrayOf(android.Manifest.permission.READ_MEDIA_VIDEO)
                        else -> arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                    })
                    Call.StorageAccess -> {
                        val app = Uri.fromParts("package", context.packageName, null)
                        if (Build.VERSION.SDK_INT >= 30) {
                            try { access.launch(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, app)) }
                            catch (_: android.content.ActivityNotFoundException) { access.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                        } else if (vm.allAccess) access.launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app))
                        else legacyAccess.launch(arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE, android.Manifest.permission.WRITE_EXTERNAL_STORAGE))
                    }
                    is Call.Pick -> select.launch(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        type = "*/*"; addCategory(Intent.CATEGORY_OPENABLE)
                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, (vm.current as? Page.Picker)?.purpose !in setOf(Purpose.Digest,Purpose.Repair,Purpose.Replace))
                        if (Build.VERSION.SDK_INT >= 26 && call.downloads) putExtra(DocumentsContract.EXTRA_INITIAL_URI,
                            DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Download"))
                    })
                    is Call.Save -> save.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        type = mime(call.name); addCategory(Intent.CATEGORY_OPENABLE); putExtra(Intent.EXTRA_TITLE, call.name)
                    })
                }
            } catch (_: Exception) { vm.alert("No compatible app", "No app on this device could handle that request. You can still keep and manage files in Zipvale.") }
        }
    }
}

@Composable
private fun Zipvale(vm: ValeModel) {
    val snacks = remember { SnackbarHostState() }
    SystemActions(vm, snacks)
    val page = vm.current
    val playing = vm.playback
    val watching = playing?.mini == false
    val holder = rememberSaveableStateHolder()
    var savedKeys by remember { mutableStateOf(emptyList<Long>()) }
    val keys = vm.stack.map { it.id }
    LaunchedEffect(keys) { (savedKeys - keys.toSet()).forEach { holder.removeState(it) }; savedKeys = keys }
    BackHandler(vm.canBack) { vm.back() }
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = if(watching) androidx.compose.ui.graphics.Color.Black else MaterialTheme.colorScheme.background,
        snackbarHost = {
            val aboveActions = page is Page.Contents || page is Page.Viewer || page is Page.Picker || page.selected.isNotEmpty()
            SnackbarHost(snacks, Modifier.padding(bottom=if (aboveActions) 79.dp else 0.dp)) { data ->
                Snackbar(data, shape=RoundedCornerShape(16.dp))
            }
        },
        bottomBar = {
            if (!watching && vm.ready && page.tab>=0 && page.selected.isEmpty() && page.query==null) ValeNavigation(page.tab,vm::tab)
        },
        contentWindowInsets = if(watching) WindowInsets(0,0,0,0) else WindowInsets.safeDrawing
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding(), contentAlignment = Alignment.TopCenter) {
            if (!watching) Box(Modifier.widthIn(max = 680.dp).fillMaxSize().padding(bottom=if(playing!=null) 82.dp else 0.dp)) {
                when {
                    vm.loadError != null -> EmptyState(Art.Error, "Storage unavailable", vm.loadError.orEmpty(), "Try again", vm::initialize)
                    !vm.ready -> Loading()
                    else -> AnimatedContent(page, transitionSpec = {
                        val direction = if (targetState.id > initialState.id) 1 else -1
                        val enter = if (targetState.tab >= 0 && initialState.tab >= 0 && targetState.tab != initialState.tab)
                            fadeIn(tween(145))
                        else fadeIn(tween(145)) + slideInHorizontally(tween(195)) { direction * it / 14 }
                        enter togetherWith fadeOut(tween(95))
                    }, label = "page") { p ->
                        holder.SaveableStateProvider(p.id) {
                            when (p) {
                                is Page.Home -> HomeScreen(vm)
                                is Page.Local -> if (p.group==Group.Videos) VideosScreen(vm,p) else FilesScreen(vm,p)
                                is Page.Tools -> ToolsScreen(vm)
                                is Page.Analysis -> AnalysisScreen(vm,p)
                                is Page.Duplicates -> DuplicateScreen(vm,p)
                                is Page.Device -> DeviceScreen(vm, p)
                                is Page.Picker -> PickerScreen(vm, p)
                                is Page.Contents -> ArchiveScreen(vm, p)
                                is Page.Viewer -> PreviewScreen(vm, p)
                                is Page.Activity -> TasksScreen(vm)
                                is Page.Settings -> SettingsScreen(vm)
                                is Page.Packages -> PackagesScreen(vm)
                                is Page.Notice -> NoticeScreen(vm, p)
                            }
                        }
                    }
                }
            }
            if(playing!=null) key(playing) { VideoPlayer(vm,playing,Modifier.align(Alignment.BottomCenter)) }
        }
    }
    Panels(vm)
}
