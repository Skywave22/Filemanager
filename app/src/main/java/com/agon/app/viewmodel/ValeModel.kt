package com.agon.app.viewmodel

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.*
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.agon.app.data.*
import java.io.File
import java.io.IOException
import kotlinx.coroutines.*
import com.agon.app.TaskService
import java.util.UUID
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json

private val android.content.Context.store by preferencesDataStore(name = "zipvale")
private val configKey = stringPreferencesKey("library_settings")
private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

class ValeModel(private val app: Application) : AndroidViewModel(app) {
    val lib = Library(app)
    val vault = PasswordVault(app)
    val calls = Channel<Call>(Channel.UNLIMITED)
    val stack = mutableStateListOf<Page>(Page.Home())
    val current get() = stack.last()
    val canBack get() = playback!=null || stack.size > 1 || current.selected.isNotEmpty() || busy != null
    var prefs by mutableStateOf(Preferences()); private set
    var ready by mutableStateOf(false); private set
    var loadError by mutableStateOf<String?>(null); private set
    var panel by mutableStateOf<Panel?>(null)
    // Ask-on-conflict bridge: worker thread waits on the channel while the UI dialog is open.
    private var pendingConflict: Channel<Boolean>? = null
    private var retryName: String? = null
    var awaitingConflict by mutableStateOf<String?>(null); private set
    // Task plumbing: the store mirrors progress; this id links the running job to its record.
    private var activeTaskId: String? = null
    @Volatile private var interrupted = false
    val lastTaskError: String? get() = TaskStore.tasks.value.firstOrNull { it.id == activeTaskId }?.error
    var clipboard by mutableStateOf<FileClipboard?>(null); private set
    var snapshot by mutableStateOf(Snapshot(emptyList(), Volume())); private set
    var allAccess by mutableStateOf(lib.hasAccess()); private set
    var videoAccess by mutableIntStateOf(app.videoPermission()); private set
    var playback by mutableStateOf<VideoQueue?>(null); private set
    var storageVersion by mutableIntStateOf(0); private set
    private data class SearchIndex(val version: Int, val hidden: Boolean, val entries: List<Node>)
    @Volatile private var searchIndex: SearchIndex? = null
    private val scanning = Mutex()
    private data class VideoIndex(val version:Int,val hidden:Boolean,val clips:List<VideoItem>)
    @Volatile private var videoIndex:VideoIndex?=null
    private var reload: Job? = null
    private var openAfterGrant = false
    private var scanAfterGrant: Boolean? = null
    val startDirectory get() = if (allAccess) INTERNAL else ""
    private val visible by derivedStateOf { if (prefs.hidden) snapshot.entries else snapshot.entries.filterNot { isHidden(it.path) } }
    val recents by derivedStateOf {
        val phone = if (allAccess) snapshot.phoneFiles.filter { prefs.hidden || !isHidden(it.path) } else emptyList()
        val files = (visible + phone).filterNot { it.folder }.sortedByDescending { it.time }
        val byPath = files.associateBy { it.path }
        (prefs.recent.mapNotNull { byPath[it] } + files).distinctBy { it.path }
    }
    var busy by mutableStateOf<String?>(null); private set
    var tick by mutableStateOf(Tick("", 0, 0)); private set
    var cancelRequested by mutableStateOf(false); private set
    var finalizing by mutableStateOf(false); private set
    private var pendingExport: List<File>? = null
    private var awaitingFolderImport = false
    private var importTarget: String? = null
    private var previewCleanup: Job? = null

    init {
        TaskStore.recoverInterrupted()
        initialize()
        // The foreground notification's Cancel action routes to the same cancel() path.
        TaskService.onCancel = { cancel() }
    }
    fun initialize() {
        loadError = null
        viewModelScope.launch {
            try {
                val value = app.store.data.first()[configKey]
                prefs = value?.let { runCatching { json.decodeFromString<Preferences>(it).validated() }.getOrNull() } ?: Preferences()
                snapshot = withContext(Dispatchers.IO) { lib.setup(); lib.snapshot(prefs.recent) }
                ready = true
            } catch (e: Exception) { loadError = e.message ?: "Could not open your library." }
        }
    }
    fun refreshStorage() {
        if (!ready) return
        val granted = lib.hasAccess()
        val videosGranted=app.videoPermission()
        if (videosGranted < videoAccess || (allAccess && !granted)) {
            Frames.clear();closeVideo()
            if ((current as? Page.Local)?.group==Group.Videos) current.selected=emptySet()
        }
        videoAccess=videosGranted
        if (allAccess && !granted) {
            allAccess = false
            clipboard = null
            panel = null
            current.selected = emptySet()
            Pictures.clear()
            cancel()
            while (stack.size > 1) pop()
            show(Page.Device())
        }
        allAccess = granted
        searchIndex = null
        videoIndex = null
        storageVersion++
        if (busy != null) return
        reload?.cancel()
        reload = viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { lib.snapshot(prefs.recent) } }.onSuccess { snapshot = it }
        }
    }
    fun manageAccess(showFiles: Boolean = false) {
        scanAfterGrant = null
        openAfterGrant = showFiles
        if (allAccess) calls.trySend(Call.StorageAccess)
        else panel = Panel.Confirm("Manage device files?", "Allow file access in Android settings to browse, edit, move and compress files in shared storage. To limit access, cancel and use Link a folder instead.", "Open settings") {
            calls.trySend(Call.StorageAccess)
        }
    }
    fun accessResult() {
        refreshStorage()
        val scan=scanAfterGrant
        scanAfterGrant=null
        if (allAccess && scan!=null) analyze(scan)
        else if (openAfterGrant && allAccess) show(Page.Local(dir = INTERNAL))
        else if (allAccess) (current as? Page.Picker)?.dir = INTERNAL
        if (!allAccess) message("You can still open files or link a folder")
        openAfterGrant = false
    }
    fun openStorage() {
        if (allAccess) show(Page.Local(dir = INTERNAL)) else manageAccess(true)
    }
    fun linkFolder() { panel = null; calls.trySend(Call.LinkFolder) }
    fun goToFolder(path: String) {
        val index = stack.indexOfLast { it is Page.Local && it.group == Group.Files && it.dir == path }
        if (index < 0) show(Page.Local(dir = path)) else {
            panel = null
            while (stack.lastIndex > index) pop()
            current.query = null
            current.selected = emptySet()
        }
    }
    fun change(value: Preferences) {
        prefs = value
        viewModelScope.launch { try { app.store.edit { it[configKey] = json.encodeToString(value) } } catch (_: IOException) { message("Could not save preferences") } }
    }
    fun show(screen: Page) { panel = null; stack.add(screen) }
    private fun pop() {
        if (stack.size <= 1) return
        val removed = stack.removeAt(stack.lastIndex)
        if (removed is Page.Contents || removed is Page.Viewer) scheduleCleanup()
    }
    private fun activeFiles() = stack.mapNotNull { page ->
        when (page) { is Page.Viewer -> page.file; is Page.Contents -> page.book.source; else -> null }
    } + pendingExport.orEmpty() + playback?.clips.orEmpty().mapNotNull {it.file}
    private fun scheduleCleanup() {
        previewCleanup?.cancel()
        val before = System.currentTimeMillis()
        previewCleanup = viewModelScope.launch {
            // Shared content URIs need a grace period for their recipient to open them.
            delay(180000)
            while (busy != null || panel != null) delay(30000)
            val active = activeFiles()
            withContext(Dispatchers.IO) { lib.clearPreviews(active, before) }
        }
    }
    fun clearPreviews() {
        val active = activeFiles()
        previewCleanup?.cancel()
        runTask("Clearing temporary files", true, action = {
            Pictures.clear();Frames.clear()
            lib.clearPreviews(active)
        }) { size -> message(if (size == 0L) "Preview cache cleared" else "Freed ${sizeText(size)}") }
    }
    fun back() {
        val p = current
        val watching=playback
        when {
            busy != null -> Unit
            panel != null -> panel = null
            watching!=null && watching.fullscreen -> watching.fullscreen=false
            watching!=null && (!watching.mini || stack.size==1) -> closeVideo()
            p.selected.isNotEmpty() && p !is Page.Picker -> p.selected = emptySet()
            p.query != null && !(p is Page.Local && p.group == Group.Search) -> p.query = null
            p is Page.Picker && p.dir.isNotEmpty() && p.dir != INTERNAL -> p.dir = above(p.dir)
            p is Page.Contents && p.dir.isNotEmpty() -> p.dir = above(p.dir)
            else -> pop()
        }
    }
    fun tab(index: Int) {
        if (busy != null) return
        panel = null
        while (stack.size > 1) pop()
        when (index) {
            1 -> { show(Page.Device()); if (allAccess && lib.hasAccess()) show(Page.Local(dir = INTERNAL)) }
            2 -> show(Page.Local(Group.Starred))
            3 -> show(Page.Activity())
            4 -> show(Page.Tools())
        }
    }
    fun search() { show(Page.Local(Group.Search)) }
    fun shortcut(n: Int) {
        when (n) {
            0 -> if (allAccess && lib.file(join(INTERNAL,"Download")).isDirectory) goToFolder(join(INTERNAL, "Download")) else pickDevice(true)
            6 -> show(Page.Packages())
            7 -> show(Page.Local(Group.Large))
            else -> show(Page.Local(when (n) { 1 -> Group.Archives; 2 -> Group.Images; 3 -> Group.Documents; 4 -> Group.Audio; else -> Group.Videos }))
        }
    }
    // Reuse metadata between keystrokes and categories. A huge tree falls back to streaming matches.
    private suspend fun deviceMatches(hidden: Boolean, matches: (Node) -> Boolean): List<Node> = scanning.withLock {
        val version = storageVersion
        val cached = searchIndex
        if (cached != null && cached.version == version && cached.hidden == hidden) {
            return@withLock cached.entries.filter(matches)
        }
        var index: ArrayList<Node>? = ArrayList()
        val result = lib.browse(INTERNAL, hidden, true) { node ->
            if ((index?.size ?: 0) >= 35000) index = null
            index?.add(node)
            matches(node)
        }
        if (allAccess && version == storageVersion) searchIndex = index?.let { SearchIndex(version, hidden, it) }
        result
    }
    @JvmOverloads
    suspend fun items(group: Group, dir: String, search: String?, folders: Boolean = false, filters: FileFilters = FileFilters()): List<Node> {
        val query = search.orEmpty().trim()
        val options = prefs
        val now = System.currentTimeMillis()
        fun matches(node: Node): Boolean {
            if ((folders && !node.folder) || !filters.accepts(node, now) || (query.isNotEmpty() && !node.name.contains(query, true))) return false
            return when (group) {
                Group.Archives -> node.type == Kind.Archive
                Group.Documents -> node.type == Kind.Document
                Group.Images -> node.type == Kind.Image
                Group.Audio -> node.type == Kind.Audio
                Group.Videos -> node.type == Kind.Video
                Group.Large -> !node.folder && node.bytes >= 100*MIB
                else -> true
            }
        }
        if (group == Group.Recent || (group == Group.Search && query.isBlank() && !filters.active)) return recents.filter(::matches)
        if (group == Group.Starred) {
            val local = visible.filter { it.path in options.stars }
            val phone = if (allAccess) lib.byKeys(options.stars).filter { options.hidden || !isHidden(it.path) } else emptyList()
            return (local + phone).filter(::matches).order(options)
        }
        if (group == Group.Files) {
            if (onPhone(dir)) return lib.browse(dir, options.hidden, query.isNotEmpty(), ::matches).order(options)
            return visible.filter { (if (query.isBlank()) it.parent == dir else dir.isEmpty() || it.path.startsWith("$dir/")) && matches(it) }.order(options)
        }
        val local = visible.filter(::matches)
        val phone = if (allAccess) deviceMatches(options.hidden, ::matches) else emptyList()
        return (local + phone).order(options)
    }
    suspend fun videos():List<VideoItem> {
        val version=storageVersion
        val hidden=prefs.hidden
        val cached=videoIndex
        if (cached!=null && cached.version==version && cached.hidden==hidden) return cached.clips
        val clips=lib.movies(app,items(Group.Videos,"",null),hidden,allAccess)
        if (storageVersion==version && clips.size<=12000) videoIndex=VideoIndex(version,hidden,clips)
        return clips
    }
    fun requestVideos() { calls.trySend(Call.ReadVideos) }
    fun videoAccessResult() {
        refreshStorage()
        if(videoAccess==0 && !allAccess) message("No video permission. You can still choose individual videos.")
    }
    fun pickVideos() { panel=null; calls.trySend(Call.OpenVideos) }
    fun pickAudio() { panel=null; calls.trySend(Call.OpenAudio) }
    fun playAudio(rows:List<Node>, start:Int=0) {
        play(rows.map {VideoItem.local(lib.file(it.path),it)},start)
    }
    fun openVideos(uris:List<Uri>) {
        viewModelScope.launch {
            snapshotFlow { ready && busy==null && panel==null }.first {it}
            runTask("Opening media",action={work -> uris.distinct().map { uri -> work.tick();app.clipFrom(uri) }}) {play(it)}
        }
    }
    fun play(clips: List<VideoItem>,start:Int=0) {
        if (start !in clips.indices) return
        val item=clips[start]
        if(item.file!=null && lib.local(item.file)) {
            rememberPhone(item.node)
            change(prefs.copy(recent=touched(listOf(item.node.path))))
        }
        panel=null
        playback=VideoQueue(clips,start)
    }
    fun closeVideo() {
        if(playback!=null) {playback=null;scheduleCleanup()}
    }
    fun shareMovies(items:List<VideoItem>,view:Boolean=false) {
        val files=items.mapNotNull {it.file}
        val documents=items.filter {it.file==null}.map {DeviceItem(it.uri,it.node,0)}
        if(items.isNotEmpty()) calls.trySend(Call.Send(files,view,documents))
    }
    fun message(text: String) { calls.trySend(Call.Message(text)) }

    // ---- Password vault ----------------------------------------------------
    fun savePassword(name: String, password: String) {
        if (password.isEmpty()) return
        runCatching { vault.put(name, password) }
            .onSuccess { message("Password saved to vault") }
            .onFailure { message("Could not save to vault") }
    }

    fun forgetPassword(name: String) {
        runCatching { vault.remove(name) }.onSuccess { message("Removed from vault") }
    }

    /** Suggest the vaulted password for an archive the moment a prompt is needed. */
    fun vaultPassword(name: String): String? = runCatching { vault.get(name) }.getOrNull()

    fun unlockWith(name: String, use: (String) -> Unit) {
        val known = vaultPassword(name)
        if (known != null) use(known) else panel = Panel.Password("Enter the password for $name", use, name)
    }
    fun alert(title: String, desc: String) { panel = Panel.Info(title, desc) }
    fun cancel() {
        if (busy != null && !finalizing) cancelRequested = true
        pendingConflict?.trySend(false)
    }
    private fun <T> runTask(title: String, update: Boolean = false, retry: ((String) -> Unit)? = null, action: suspend (Work) -> T, success: (T) -> Unit) {
        if (busy != null) return
        if (update) reload?.cancel()
        val editor = panel as? Panel.Editor
        cancelRequested = false; finalizing = false
        panel = null; busy = title; tick = Tick("", 0, 0)
        val taskId = UUID.randomUUID().toString()
        activeTaskId = taskId
        interrupted = false
        // Every failed task is retryable: the closure re-invokes this same runTask.
        TaskStore.start(taskId, title, taskKind(title)) { runTask(title, update, retry, action, success) }
        TaskService.start(app)
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val context = currentCoroutineContext()
                    // Check at safe boundaries, not after a successful rename/commit.
                    val work = Work({
                        context.ensureActive()
                        if (cancelRequested) throw CancellationException("Canceled")
                        if (interrupted) throw CancellationException("Interrupted")
                    }, { value -> tick = value; TaskStore.progress(taskId, value.done, value.total, value.detail) })
                    work.tick()
                    val data = action(work)
                    finalizing = true
                    data to if (update) lib.snapshot(prefs.recent) else null
                }
                result.second?.let { snapshot = it; searchIndex = null; videoIndex=null; storageVersion++ }
                busy = null; activeTaskId = null
                TaskStore.finish(taskId, Task.Status.Succeeded)
                TaskService.stop(app)
                success(result.first)
            } catch (e: CancellationException) {
                busy = null; activeTaskId = null
                TaskStore.finish(taskId, if (interrupted) Task.Status.Interrupted else Task.Status.Canceled)
                TaskService.stop(app)
                if (update && viewModelScope.isActive) {
                    withContext(NonCancellable) {
                        val fresh = withContext(Dispatchers.IO) { runCatching { lib.snapshot(prefs.recent) }.getOrNull() }
                        if (fresh != null) { snapshot = fresh; searchIndex = null; videoIndex=null; storageVersion++ }
                    }
                }
                if (editor!=null) panel=editor else message(if (interrupted) "Interrupted" else "Canceled")
            }
            catch (e: NeedsPassword) {
                busy = null; activeTaskId = null
                TaskStore.finish(taskId, Task.Status.Failed, "Password required")
                TaskService.stop(app)
                if (retry == null) alert("Password required", e.message.orEmpty()) else panel = Panel.Password(e.message.orEmpty(), retry, retryName ?: "")
            } catch (e: Exception) {
                busy = null; activeTaskId = null
                if (update) refreshStorage()
                val friendly = e.message.orEmpty().replace(app.filesDir.path, "Zipvale").replace(app.cacheDir.path, "Preview").take(300)
                TaskStore.finish(taskId, Task.Status.Failed, friendly.ifBlank { e.javaClass.simpleName })
                TaskService.stop(app)
                val msg = friendly
                if (editor!=null) {
                    editor.error=msg.ifBlank { "Could not save this file. Your changes are still here." }; panel=editor
                } else alert("Couldn’t finish", msg.ifBlank { "This file may be incomplete, damaged, or use an unsupported format." })
            } catch (_: LinkageError) { busy = null; alert("Format unavailable", "This device does not support the required codec. Try another format.") }
            catch (_: OutOfMemoryError) {
                searchIndex=null; videoIndex=null; Frames.clear(); Pictures.clear(); busy=null
                alert("Not enough memory", "Try a smaller selection or a lower compression level.")
            }
        }
    }
    /** Re-run a failed task from the Tasks screen. The retry lambda re-invokes the original action. */
    fun retryTask(taskId: String) {
        val task = TaskStore.tasks.value.firstOrNull { it.id == taskId } ?: return
        if (busy != null) { message("Wait for the current task to finish"); return }
        val again = task.retry ?: run { message("This task can't be retried automatically"); return }
        TaskStore.remove(taskId)
        again()
    }


    private fun taskKind(title: String) = when {
        title.startsWith("Compress", true) || title.startsWith("Backing up", true) -> Task.Kind.Compress
        title.startsWith("Extract", true) -> Task.Kind.Extract
        title.startsWith("Convert", true) -> Task.Kind.Convert
        title.startsWith("Copy", true) || title.startsWith("Pasting", true) -> Task.Kind.Copy
        title.startsWith("Mov", true) -> Task.Kind.Move
        title.startsWith("Delet", true) -> Task.Kind.Delete
        title.startsWith("Checksum", true) || title.startsWith("Calculat", true) -> Task.Kind.Hash
        title.startsWith("Analy", true) || title.startsWith("Find", true) || title.startsWith("Refres", true) -> Task.Kind.Scan
        title.startsWith("Repair", true) || title.startsWith("Recover", true) -> Task.Kind.Repair
        title.startsWith("Import", true) || title.startsWith("Opening", true) || title.startsWith("Preparing", true) || title.startsWith("Linking", true) -> Task.Kind.Import
        title.startsWith("Export", true) || title.startsWith("Saving", true) -> Task.Kind.Export
        else -> Task.Kind.Other
    }

    /** Called by MainActivity when the system asks us to stop (e.g. removing the app from recents). */
    fun onTrimMemory() { if (busy != null) { interrupted = true; cancelRequested = true } }

    fun clearFinishedTasks() = TaskStore.clearFinished()

    fun removeTask(id: String) = TaskStore.remove(id)

    fun refresh() = runTask("Refreshing files", true, action = { Unit }) { message("Files refreshed") }
    private fun touched(paths: List<String>) = (paths + prefs.recent).distinct().take(160)
    private fun rememberPhone(node: Node) {
        if (allAccess && onPhone(node.path) && !node.folder) snapshot = snapshot.copy(phoneFiles = (listOf(node) + snapshot.phoneFiles).distinctBy {it.path}.take(280))
    }
    private fun event(action: String, dest: File?, title: String? = null) {
        val path = dest?.takeIf { lib.local(it) || it == lib.root }?.let(lib::key)
        val history = listOf(Event(action, title ?: dest?.name ?: "Files", path)) + prefs.log
        if (dest != null && path != null && onPhone(path)) rememberPhone(lib.node(dest))
        val recent = if (path != null && dest?.isFile == true) touched(listOf(path)) else prefs.recent
        change(prefs.copy(log = history.take(120), recent = recent))
    }
    fun openEvent(event: Event) {
        if (event.path == "") { show(Page.Local()); return }
        val path = event.path ?: return
        val node = if (onPhone(path)) {
            if (!allAccess) { manageAccess(); return }
            lib.byKeys(listOf(path)).firstOrNull()
        } else snapshot.entries.find { it.path == path }
        if (node == null) message("This item is no longer available") else open(node)
    }
    fun open(n: Node) {
        panel = null
        if (n.folder) { show(Page.Local(dir = n.path)); return }
        val file = lib.file(n.path)
        if (!file.exists()) { refreshStorage(); message("File no longer available"); return }
        if(n.type!=Kind.Video && n.type!=Kind.Audio) {
            rememberPhone(n)
            change(prefs.copy(recent = touched(listOf(n.path))))
        }
        view(file)
    }
    fun view(f: File) {
        if (f.extension.equals("apk",true)) {show(Page.Viewer(f));return}
        when (kind(f.name)) {
            Kind.Archive -> archive(f)
            Kind.Video, Kind.Audio -> play(listOf(VideoItem.local(f, if(lib.local(f)) lib.node(f) else Node(f.name,false,f.length(),f.lastModified()))))
            else -> show(Page.Viewer(f))
        }
    }
    fun archive(f: File, extract: Boolean = false, key: String = "") {
        val place = if (lib.local(f)) null else (current as? Page.Device)?.folder ?: (current as? Page.Contents)?.place
        retryName = f.name
        // Try the vault first: if a saved password exists, the prompt is skipped entirely.
        val vaultKey = if (key.isEmpty() && f.extension.lowercase() in zipTypes) vaultPassword(f.name) else null
        val effectiveKey = key.ifEmpty { vaultKey.orEmpty() }
        runTask("Reading archive", retry = { archive(f, extract, it) }, action = { work ->
            try { lib.engine.inspect(f, effectiveKey, lib.local(f), work) }
            catch (e:NeedsPassword) {throw e}
            catch (e:IOException) {
                if(!f.extension.equals("zip",true)) throw e
                throw IOException("Cannot open this ZIP. ${e.message.orEmpty().take(110)}\n\nFor a damaged ZIP, try Tools → Repair ZIP.",e)
            }
        }) { book ->
            when {
                !extract -> show(Page.Contents(book, place))
                (current as? Page.Picker)?.purpose==Purpose.Verify -> { pop();verify(book) }
                (current as? Page.Picker)?.purpose==Purpose.Convert -> convert(book,place)
                else -> extractPanel(book)
            }
        }
    }
    fun directoryOf(book: Book) = if (lib.local(book.source)) above(lib.key(book.source)) else ""
    fun convert(book:Book,place:DeviceFolder?=null) {
        if (book.nodes.isEmpty()) {alert("Empty archive","There are no files or folders to convert.");return}
        panel=Panel.PackFiles(listOf(book.source),directoryOf(book),place,book)
    }
    fun repack(book:Book,target:String,place:DeviceFolder?,options:PackJob,pass:String=book.password):Unit=withKey(book,pass) { password ->
        runTask("Converting archive",true,{repack(book,target,place,options,it)}, {lib.repack(book,password,target,place,options,it)}) { output ->
            if (current is Page.Picker) pop()
            event("Converted",output,output?.name ?: "${options.name}.${options.format.ext}")
            if (place!=null) deviceResult(place) else if(output!=null) archive(output,key=options.password)
            message("New ${options.format.label} archive created")
        }
    }
    fun extractHere(book:Book,place:DeviceFolder?) {
        panel=Panel.Confirm("Extract here?","Unpack ${book.source.name} into ${place?.name ?: location(directoryOf(book))}. Existing items keep their names.","Extract") {
            withKey(book,book.password) {pass ->
                val options=Panel.Unpack(book,emptySet(),directoryOf(book),place,prefs.extractOptions)
                if(place!=null) extractOnDevice(options,place,null,pass) else extract(options,options.dir,null,pass)
            }
        }
    }
    /**
     * Export the archive's contents listing as CSV or plain text through the system
     * file picker. The listing is built from the already-loaded node table, so it works
     * for locked archives too — it never reads or decrypts file data.
     */
    fun exportListing(book:Book,format:Listing) {
        val rows=book.nodes.map { Triple(it.path,it.bytes,it.folder) }
        runTask("Preparing listing",action={work ->
            work.start(rows.size.toLong())
            val text=archiveListing(book.source.name,rows,format)
            work.tick(rows.size)
            val file=File(app.cacheDir,"${stem(book.source.name)}-contents.${format.ext}")
            file.writeText(text)
            file
        }) { file ->
            pendingExport=listOf(file)
            awaitingFolderImport=false
            calls.trySend(Call.Save(file.name))
        }
    }
    // ---- Phase 6: batch rename, finders, content search, hex view ----------

    fun renameMany(nodes: List<Node>) {
        if (nodes.isEmpty()) { message("Select files first"); return }
        panel = Panel.Rename(nodes)
    }

    /** Rename many files with one pattern. Plans off the UI thread, applies as one task. */
    fun batchRename(nodes: List<Node>, pattern: String, onDone: () -> Unit = {}) {
        val files = nodes.map { lib.file(it.path) }.filter { it.exists() }
        if (files.isEmpty()) { message("Nothing to rename"); return }
        panel = null
        runTask("Renaming ${files.size} items", true, action = { work ->
            val plan = planRename(files, pattern)
            if (!plan.safe) throw IOException(plan.error ?: "The pattern can't be applied.")
            work.start(plan.items.size.toLong())
            val results = applyRename(plan)
            work.tick(plan.items.size)
            results
        }) { results ->
            remap(nodes.map { it.path }.zip(results.map { lib.key(it) }).toMap())
            current.selected = emptySet()
            event("Renamed", results.firstOrNull(), itemCount(results.size))
            message("Renamed ${results.size} items")
            onDone()
        }
    }

    /** Rescan and find files matching [finder], then show them in the browser. */
    fun find(finder: Finder) {
        if (!allAccess && snapshot.fileCount == 0) { manageAccess(); return }
        runTask("Scanning for ${finder.title.lowercase()}", action = { work ->
            work.start()
            val scan = runBlocking { withContext(Dispatchers.IO) { lib.snapshot(prefs.recent) } }
            snapshot = scan
            searchIndex = null
            videoIndex = null
            storageVersion++
            work.tick(scan.entries.size)
            val pool = scan.entries + (if (allAccess) scan.phoneFiles else emptyList())
            findFiles(pool, finder)
        }) { found ->
            if (found.isEmpty()) alert(finder.title, "No files matched. ${finder.description}.")
            else show(Page.Local(Group.Search).also { page ->
                page.query = ""
                page.results = found.sortedByDescending { if (it.folder) -1L else it.bytes }
                page.scopeNote = "${found.size} ${finder.title.lowercase()}"
            })
        }
    }

    /** Case-insensitive text search across the scanned files. */
    fun searchContents(query: String) {
        if (query.isBlank()) { message("Enter something to search for"); return }
        runTask("Searching file contents", action = { work ->
            val pool = visible.filter { !it.folder && it.ext in textTypes }
            work.start(pool.size.toLong())
            val results = mutableListOf<TextMatch>()
            for (node in pool) {
                work.tick()
                val file = runCatching { lib.file(node.path) }.getOrNull() ?: continue
                if (!file.isFile) continue
                results += runCatching { searchText(file, query) }.getOrDefault(emptyList())
                if (results.size >= 300) break
            }
            results
        }) { matches ->
            if (matches.isEmpty()) alert("No matches", "\"$query\" wasn't found in any readable text file in Zipvale storage.")
            else show(Page.Local(Group.Search).also { page ->
                page.query = query
                // One row per matching file so every existing file action still works.
                page.results = matches.groupBy { it.file.absolutePath }.keys.mapNotNull { path ->
                    val file = File(path)
                    runCatching { Node(lib.key(file), false, file.length(), file.lastModified()) }.getOrNull()
                }
                page.scopeNote = "${matches.size} matching lines in ${page.results?.size ?: 0} files"
            })
        }
    }

    /** Show the first 8 KB of a file as a hex dump. */
    fun hexView(node: Node) {
        runTask("Reading bytes", action = { work ->
            val file = lib.file(node.path)
            require(file.isFile) { "That item is not a file." }
            val length = minOf(file.length(), 8L * 1024).toInt()
            work.start(file.length(), length.toLong())
            val bytes = ByteArray(length)
            var filled = 0
            file.inputStream().use { input ->
                while (filled < length) {
                    val n = input.read(bytes, filled, length - filled)
                    if (n < 0) break
                    filled += n
                }
            }
            work.tick(filled)
            hexDump(bytes.copyOf(filled)) to file.length()
        }) { (dump, size) ->
            panel = Panel.Hex(node.name, size, dump)
        }
    }

    fun fingerprint(file:File) {
        runTask("Calculating checksums",action={work ->
            work.start(file.length()); val result=hashFile(file,work);Panel.Hashes(file.name,result.first,result.second)
        }) {sheet -> if(current is Page.Picker) pop();panel=sheet}
    }
    fun analyze(duplicates:Boolean) {
        if (!allAccess && snapshot.fileCount==0) { manageAccess(); scanAfterGrant=duplicates; return }
        searchIndex=null
        runTask(if(duplicates) "Finding duplicates" else "Analyzing storage",action={work ->
            val local=visible.filterNot {it.folder}
            val files=if(!allAccess) local else local + deviceMatches(prefs.hidden) {node -> work.tick(); !node.folder}
            work.tick()
            if (duplicates) Page.Duplicates(duplicateSets(files,lib::file,work))
            else Page.Analysis(files.groupBy {it.type}.mapValues {(_,rows)->rows.size to rows.sumOf {it.bytes.coerceAtLeast(0)}},allAccess)
        },success=::show)
    }
    fun repair(file:File) {
        panel=Panel.Confirm("Repair ZIP?", "Look for complete stored or deflated entries in ${file.name} and save verified files in a new ZIP. Damaged entries may be skipped. Encrypted or split ZIPs aren’t supported. The original stays unchanged.", "Recover") {
            runTask("Recovering ZIP",true,action={lib.repairZip(file,it)}) { (output,count) ->
                if(current is Page.Picker) pop()
                event("Repaired",output)
                goToFolder(above(lib.key(output)))
                panel=Panel.Info("Recovery complete", "Recovered ${fileCount(count)} to ${output.name}. Each file passed CRC32 verification. Keep the original until you’ve reviewed the contents.",true)
            }
        }
    }
    fun updateComment(page:Page.Contents, text:String) {
        runTask("Updating ZIP comment",true,action={lib.updateComment(page.book,text,it)}) { updated ->
            page.book=updated
            event("Updated",updated.source);message(if(text.isEmpty()) "Comment removed" else "Comment saved")
        }
    }
    fun batchExtract(nodes:List<Node>) {
        val files=nodes.map {lib.file(it.path)}
        panel=Panel.Target("Extract to folders",nodes.first().parent) { dest ->
            fun start(password:String) {
                val options=prefs.extractOptions
                runTask("Extracting archives",true,::start,{lib.unpackMany(files,dest,password,it,options)}) { folders ->
                    current.selected=emptySet()
                    if(current is Page.Picker) pop()
                    val skipped=folders.sumOf {it.second.skipped}
                    event("Extracted",lib.file(dest),"${folders.size} archives")
                    goToFolder(dest)
                    message("Extracted to ${folders.size} folders${if(skipped>0) "  •  $skipped skipped" else ""}")
                }
            }
            start("")
        }
    }
    fun extractPanel(book: Book, selection: Set<String> = emptySet()) {
        val place = if (book.writable) null else (current as? Page.Device)?.folder ?: (current as? Page.Contents)?.place
        panel = Panel.Unpack(book, selection, directoryOf(book), place, prefs.extractOptions)
    }
    fun extract(p: Panel.Unpack, to: String, name: String?, password: String) {
        val options = p.options
        val ask = conflictResolver(options.conflict)
        runTask("Extracting", true, { extract(p, to, name, it) },
            { lib.extract(p.book, p.keys, password, to, name, it, options, ask) }) { (dest, report) ->
            if (current is Page.Picker) pop()
            current.selected = emptySet(); event("Extracted", dest, p.book.source.name)
            show(Page.Local(dir = lib.key(dest)))
            if (report.empty) message("Nothing was extracted") else message(report.summary())
        }
    }

    /**
     * Ask-on-conflict resolver. Runs on the IO dispatcher inside runTask, so it parks the
     * worker thread on a suspending channel instead of blocking the UI.
     */
    private fun conflictResolver(policy: Conflict): (String) -> Boolean {
        if (policy != Conflict.Ask) return { false }
        // UNLIMITED: trySend from the UI thread must never fail if receive() hasn't parked yet.
        val answers = Channel<Boolean>(Channel.UNLIMITED)
        return { path ->
            awaitingConflict = path
            pendingConflict = answers
            val answer = runBlocking { answers.receive() }
            pendingConflict = null
            awaitingConflict = null
            answer
        }
    }

    /** UI hook for the Ask policy dialog. */
    fun answerConflict(overwrite: Boolean) {
        pendingConflict?.trySend(overwrite)
        panel = null
    }

    fun currentConflict(): String? = awaitingConflict
    private fun withKey(book: Book, pass: String, task: (String) -> Unit) {
        if (book.locked && pass.isEmpty()) panel = Panel.Password("Enter the password for ${book.source.name}", task, book.source.name) else task(pass)
    }
    fun verify(book: Book, key: String = book.password, passwordTest:Boolean=false): Unit = withKey(book, key) { password ->
        runTask(if(passwordTest) "Verifying password" else "Checking archive", retry = { verify(book, it,passwordTest) }, action = { work ->
            book.checkUnchanged()
            try {lib.engine.unpack(book, emptySet(), null, password, work)}
            catch (e:NeedsPassword) { throw e }
            catch (e:IOException) {
                if (!book.zip) throw e
                throw IOException("ZIP integrity check failed: ${e.message.orEmpty().take(140)}\n\nUse Tools → Repair ZIP to try recovering intact files.", e)
            }
        }) {
            event("Tested", book.source)
            val detail=if(book.zip) " All available CRC32 checks and authentication codes passed." else ""
            panel = Panel.Info(if(passwordTest) "Password verified" else "Archive checked", "Read ${fileCount(book.files.size)} in ${book.source.name} without errors.$detail", true)
        }
    }
    fun preview(book: Book, node: Node, key: String = book.password): Unit = withKey(book, key) { pass ->
        runTask("Opening file", retry = { preview(book, node, it) }, action = { lib.preview(book, node, pass, it) }) { (file, memory) ->
            if (memory == null) view(file) else show(Page.Viewer(file, memory))
        }
    }
    fun useViewer(page: Page.Viewer, save: Boolean = false, external: Boolean = false) {
        fun sendNow() { if (save) export(listOf(page.file)) else send(listOf(page.file), external) }
        if (page.memory == null || page.file.exists()) sendNow()
        else runTask("Preparing file", action = { lib.materialize(page.file, page.memory) }) { sendNow() }
    }
    fun renameEntry(page:Page.Contents, path:String=page.selected.single()) {
        panel=Panel.Ask("Rename in archive",path.substringAfterLast('/'),"Name") { newName ->
            editArchive(page, emptyList(), emptySet(),rename=path to newName)
        }
    }
    fun replaceEntry(picker:Page.Picker,file:File) {
        val page=picker.archive ?: return
        val path=picker.replacing ?: return
        if (file==page.book.source || !file.isFile) {alert("Choose another file","Select a file other than the archive itself.");return}
        panel=Panel.Confirm("Replace ${path.substringAfterLast('/')}?","Use the contents of ${file.name} at $path in ${page.book.source.name}. The entry keeps its name.","Replace") {
            editArchive(page,emptyList(),emptySet(),change=EntryChange(replace=path to file))
        }
    }
    fun removeEntries(page:Page.Contents,paths:Set<String>) {
        panel=Panel.Confirm("Remove ${itemCount(paths.size)}?","This will rebuild ${page.book.source.name} without the selected items.","Remove",true) {editArchive(page,emptyList(),paths)}
    }
    fun editArchive(page: Page.Contents, added: List<File>, removed: Set<String>, key: String = page.book.password, rename:Pair<String,String>?=null,change:EntryChange=EntryChange()): Unit = withKey(page.book, key) { pass ->
        runTask("Updating archive", true, { editArchive(page, added, removed, it,rename,change) }, { lib.edit(page.book, added, removed, page.dir, pass, it,rename,change) }) { updated ->
            if (current is Page.Picker) pop()
            page.selected = emptySet(); page.book = updated; page.query = null
            if (change.move.isNotEmpty()) page.dir=change.destination
            if (updated.nodes.none { it.path == page.dir }) page.dir = ""
            event("Updated", updated.source); message("Archive updated")
        }
    }
    fun choose(purpose: Purpose, dir: String = startDirectory, archive: Page.Contents? = null) { show(Page.Picker(purpose, archive, dir)) }
    fun chosen(p: Page.Picker) {
        val files = p.selected.filterNot { path -> included(above(path), p.selected) }.map(lib::file)
        if (files.isEmpty()) return
        if (p.archive != null) {
            if (files.any { p.archive.book.source == it || p.archive.book.source.path.startsWith(it.path + "/") }) { alert("Choose other files", "An archive cannot contain itself."); return }
            val names=p.archive.book.files.filter {it.parent==p.archive.dir}.mapTo(hashSetOf()) {it.name}
            val collision=files.any {it.name in names && it.isFile}
            if (collision) panel=Panel.Choice("Matching files found",listOf("Keep both copies","Replace matching files"),-1) { choice ->
                editArchive(p.archive,files,emptySet(),change=EntryChange(overwrite=choice==1))
            } else panel = Panel.Confirm("Add ${itemCount(files.size)}?", "This will update ${p.archive.book.source.name}. Existing files will be kept.", "Add") { editArchive(p.archive, files, emptySet()) }
        } else {
            val destination = files.map { above(lib.key(it)) }.distinct().singleOrNull() ?: if (onPhone(p.dir)) INTERNAL else ""
            panel = Panel.PackFiles(files, destination)
        }
    }
    fun pack(nodes: List<Node>) {
        panel = Panel.PackFiles(nodes.map { lib.file(it.path) }, nodes.map { it.parent }.distinct().singleOrNull() ?: "")
    }
    fun create(sources: List<File>, target: String, options: PackJob, backup: Boolean = false) {
        runTask(if (backup) "Backing up package" else "Compressing", true, action = { lib.compress(sources, target, options, it) }) { result ->
            if (current is Page.Picker) pop()
            current.selected = emptySet()
            if (options.separate) {
                change(prefs.copy(recent=touched(result.map(lib::key))))
                event("Compressed",lib.file(target),"${sources.size} archives")
                goToFolder(target);message("Created ${sources.size} separate archives")
            } else {
                event(if (backup) "Backed up" else "Compressed", result.first())
                message(if (result.size > 1) "Created ${result.size} archive parts" else "Created ${result.first().name}")
                archive(result.first(), key = options.password)
            }
        }
    }
    fun backup(app: AppBackup) {
        panel = Panel.Confirm("Back up ${app.label}?", "Save an archive of the installed APK files to Zipvale. Personal data and app settings are not included.", "Back up") {
            create(app.files, "", PackJob(cleanName(app.label + " backup"), Pack.Zip, 0), true)
        }
    }
    fun star(nodes: List<Node>) {
        val paths = nodes.map { it.path }.toSet(); val remove = prefs.stars.containsAll(paths)
        val new = if (remove) prefs.stars - paths else prefs.stars + paths
        change(prefs.copy(stars = new)); current.selected = emptySet(); panel = null; message(if (remove) "Removed from Starred" else "Added to Starred")
    }
    fun options(nodes: List<Node>) { if (nodes.isNotEmpty()) panel = Panel.Options(nodes) }
    fun copySelection(items:List<Node>,cut:Boolean,linked:Panel.DeviceOptions?=null) {
        if(items.isEmpty()) return
        clipboard=FileClipboard(items,cut,linked?.items.orEmpty(),linked?.page?.folder)
        panel=null;current.selected=emptySet()
        if ((current as? Page.Local)?.group!=Group.Search) current.query=null
        if (linked==null && (current as? Page.Local)?.group!=Group.Files) goToFolder(items.first().parent)
    }
    fun clearClipboard() {clipboard=null}
    fun paste(path:String, destination:DeviceFolder?=null) {
        val pending=clipboard ?: return
        val cut=pending.cut
        val source=pending.source
        if(cut && ((destination==null)!=(source==null) || destination?.uri?.authority!=source?.uri?.authority)) {
            panel=Panel.Confirm("Copy instead?","These locations don’t support a direct move. Copy the items here and keep the originals?","Copy") {
                clipboard=pending.copy(cut=false);paste(path,destination)
            }
            return
        }
        runTask(if(cut) "Moving" else "Copying",true,action={work ->
            when {
                destination==null && source==null -> lib.transfer(pending.items,path,cut,work)
                destination==null -> lib.importDevice(pending.documents,work,path)
                source==null -> {
                    val files=pending.items.map {lib.file(it.path)}
                    lib.device.export(files,destination,work,files.any {it.extension.matches(splitExt)})
                    emptyList()
                }
                else -> {lib.transferLinked(pending.documents,source,destination,cut,work);emptyList()}
            }
        }) { results ->
            clipboard=null
            if (cut && source==null) remap(pending.items.map { it.path }.zip(results.map(lib::key)).toMap())
            val name=pending.items.singleOrNull()?.name ?: itemCount(pending.items.size)
            event(if (cut) "Moved" else "Copied",results.firstOrNull(),name)
            message(if (cut) "Moved $name" else "Pasted $name")
        }
    }
    private fun remap(moves: Map<String, String?>) {
        if(clipboard?.items?.any {n->moves.keys.any {inside(n.path,it)}}==true) clipboard=null
        fun map(path: String): String? {
            val old = moves.keys.firstOrNull { inside(path, it) } ?: return path
            return moves[old]?.let { it + path.removePrefix(old) }
        }
        change(prefs.copy(stars = prefs.stars.mapNotNull(::map).toSet(), recent = prefs.recent.mapNotNull(::map), log = prefs.log.map { it.copy(path = it.path?.let(::map)) }))
    }
    fun rename(node: Node) {
        panel = Panel.Ask("Rename", node.name, "Name") { name ->
            runTask("Renaming", true, action = { lib.rename(node.path, name) }) { file ->
                remap(mapOf(node.path to lib.key(file))); current.selected = emptySet(); event("Renamed", file); message("Renamed to ${file.name}")
            }
        }
    }
    fun delete(nodes: List<Node>) {
        val what = nodes.singleOrNull()?.name ?: itemCount(nodes.size)
        val warning = if (nodes.any { onPhone(it.path) }) "This permanently deletes the originals from device storage, including folder contents. This cannot be undone." else "This permanently removes the selected items from Zipvale. Files outside the app aren’t affected."
        panel = Panel.Confirm("Delete $what?", warning, "Delete", true) {
            runTask("Deleting", true, action = { work -> lib.delete(nodes,work) }) {
                remap(nodes.associate { it.path to null }); current.selected = emptySet(); event("Deleted", null, what); message("Deleted $what")
            }
        }
    }
    fun transfer(nodes: List<Node>, cut: Boolean) {
        panel = Panel.Target(if (cut) "Move to" else "Copy to", nodes.first().parent) { dest ->
            runTask(if (cut) "Moving" else "Copying", true, action = { lib.transfer(nodes, dest, cut, it) }) { results ->
                if (cut) remap(nodes.map { it.path }.zip(results.map(lib::key)).toMap())
                current.selected = emptySet(); event(if (cut) "Moved" else "Copied", results.first(), if (results.size == 1) results.first().name else itemCount(results.size))
                show(Page.Local(dir = dest)); message(if (cut) "Moved to folder" else "Copied to folder")
            }
        }
    }
    fun newFolder(dir: String) {
        panel = Panel.Ask("New folder", "", "Folder name") { name ->
            runTask("Creating folder", true, action = { lib.makeFolder(dir, name) }) { folder ->
                event("Created", folder)
                if ((current as? Page.Local)?.dir != dir) goToFolder(lib.key(folder))
                message("Created ${folder.name}")
            }
        }
    }
    fun textFile(dir: String, name: String, text: String, replace: Boolean) {
        val modified = (panel as? Panel.Editor)?.modified ?: 0L
        runTask("Saving", true, action = { lib.saveText(dir, name, text, replace, modified) }) { file ->
            if (replace && current is Page.Viewer) pop()
            event(if (replace) "Updated" else "Created", file); show(Page.Viewer(file)); message("File saved")
        }
    }
    fun pickDevice(downloads: Boolean = false) {
        importTarget = (panel as? Panel.New)?.dir ?: (current as? Page.Local)?.dir
        panel = null; calls.trySend(Call.Pick(downloads))
    }
    fun pickFolder() {
        importTarget = (panel as? Panel.New)?.dir
        panel = null; pendingExport = null; awaitingFolderImport = true; calls.trySend(Call.Tree)
    }
    fun incoming(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            snapshotFlow { ready && busy==null && panel==null }.first { it }
            importTarget=null
            importFiles(uris)
        }
    }
    fun importFiles(uris: List<Uri>, tree: Boolean = false) {
        val p = current
        val where = importTarget.orEmpty()
        importTarget = null
        runTask("Importing", true, action = { lib.importFrom(uris, tree, where, it) }) { files ->
            val first = files.first(); val keys = files.map(lib::key)
            change(prefs.copy(recent = touched(keys))); event("Imported", first, if (files.size == 1) first.name else itemCount(files.size))
            when {
                p is Page.Picker && p.purpose==Purpose.Repair -> repair(first)
                p is Page.Picker && p.purpose==Purpose.Replace -> replaceEntry(p,first)
                p is Page.Picker && p.purpose==Purpose.Unpack && files.size>1 && files.all {archiveName(it.name)} -> batchExtract(files.map(lib::node))
                p is Page.Picker && p.purpose.needsArchive -> archive(files.firstOrNull { archiveName(it.name) } ?: first, true)
                p is Page.Picker && p.purpose==Purpose.Digest -> fingerprint(first)
                p is Page.Picker -> { p.selected = p.selected + keys; chosen(p) }
                files.size == 1 && first.isFile && p !is Page.Local -> view(first)
                else -> { if (p !is Page.Local || p.group != Group.Files) show(Page.Local(dir = where)); message("Imported ${itemCount(files.size)}") }
            }
        }
    }
    fun link(uri: Uri, hub: Page.Device? = current as? Page.Device) {
        runTask("Linking folder", true, action = { lib.device.connect(uri) }) {
            if (hub != null) hub.version++; show(Page.Device(it))
        }
    }
    fun unlink(folder: DeviceFolder, hub: Page.Device) {
        panel = Panel.Confirm("Unlink ${folder.name}?", "Zipvale will no longer have access. No files will be deleted.", "Unlink") {
            runTask("Unlinking", true, action = { lib.device.forget(folder) }) { hub.version++; clipboard=null; Frames.clear(); message("Folder unlinked") }
        }
    }
    fun newDeviceFolder(page: Page.Device) {
        val folder = page.folder ?: return
        panel = Panel.Ask("New device folder", "", "Folder name") { name ->
            runTask("Creating folder", action = {lib.device.createFolder(folder, name)}) { page.version++; message("Created $name") }
        }
    }
    fun renameDevice(p: Panel.DeviceOptions) {
        panel = Panel.Ask("Rename on device", p.item.node.name, "Name") { name ->
            runTask("Renaming", true, action = {lib.device.rename(p.item, name)}) { p.page.selected = emptySet(); p.page.version++; event("Renamed", null, name); message("Renamed to $name") }
        }
    }
    fun deleteDevice(p: Panel.DeviceOptions) {
        panel = Panel.Confirm("Delete ${p.label}?", "This removes the selected originals from the device, including any contents. This cannot be undone.", "Delete", true) {
            runTask("Deleting", true, action = {work -> p.items.forEach { work.file(it.node.name); lib.device.delete(it) } }) {
                p.page.selected = emptySet(); p.page.version++; event("Deleted", null, p.label); message("Deleted ${p.label}")
            }
        }
    }
    fun transferLinked(p: Panel.DeviceOptions, folder: Uri, cut: Boolean) {
        val source = p.page.folder ?: return
        runTask(if (cut) "Moving" else "Copying", true, action = {lib.transferLinked(p.items,source,folder,cut,it)}) { target ->
            event(if (cut) "Moved" else "Copied",null,p.label)
            deviceResult(target); message("${if(cut) "Moved" else "Copied"} to ${target.name}")
        }
    }
    fun shareLinked(items: List<DeviceItem>) {
        panel = null
        calls.trySend(Call.Send(emptyList(), false, items))
    }
    fun viewDevice(item: DeviceItem, siblings: List<DeviceItem>, extract: Boolean = false) {
        if(!extract && (item.node.type==Kind.Video || item.node.type==Kind.Audio || item.videoMime)) {
            play(listOf(VideoItem.document(item,(current as? Page.Device)?.folder?.name ?: "Device videos")))
            return
        }
        val docs = lib.device.related(item, siblings)
        runTask("Opening from device", action = {lib.device.temporary(docs, it)}) { copied ->
            scheduleCleanup()
            if (extract) archive(copied.first(), true) else view(copied.first())
        }
    }
    fun packDevice(items: List<DeviceItem>, folder: DeviceFolder) {
        runTask("Preparing files", action = {lib.device.temporary(items, it)}) { files ->
            scheduleCleanup()
            panel = Panel.PackFiles(files, "", folder)
        }
    }
    fun importDevice(items: List<DeviceItem>) {
        runTask("Importing", true, action = {lib.importDevice(items,it)}) { files ->
            current.selected = emptySet()
            change(prefs.copy(recent = touched(files.map(lib::key))))
            event("Imported",files.first(),if (files.size==1) files.first().name else itemCount(files.size))
            show(Page.Local()); message("Imported ${itemCount(files.size)}")
        }
    }
    private fun deviceResult(destination: DeviceFolder) {
        if (current is Page.Picker) pop()
        current.selected = emptySet()
        stack.filterIsInstance<Page.Device>().forEach {it.version++}
        if ((current as? Page.Device)?.folder?.address != destination.address) show(Page.Device(destination))
    }
    fun createOnDevice(files: List<File>, folder: DeviceFolder, options: PackJob) {
        runTask("Compressing to device", true, action = {lib.compressOnDevice(files, folder, options, it)}) { name ->
            event("Compressed",null,name); deviceResult(folder); message("Saved $name")
        }
    }
    fun extractOnDevice(p: Panel.Unpack, folder: DeviceFolder, name: String?, password: String) {
        val options = p.options
        runTask("Extracting to device", true, { extractOnDevice(p,folder,name,it) },
            {lib.extractOnDevice(p.book,p.keys,password,folder,name,it,options)}) { (dest, report) ->
            event("Extracted",null,p.book.source.name); deviceResult(dest)
            if (report.empty) message("Nothing was extracted") else message(report.summary())
        }
    }
    fun send(files: List<File>, view: Boolean = false) { panel = null; calls.trySend(Call.Send(files, view)) }
    fun export(files: List<File>) {
        panel = null; pendingExport = files; awaitingFolderImport = false
        calls.trySend(if (files.size == 1 && files.first().isFile) Call.Save(files.first().name) else Call.Tree)
    }
    fun treeResult(uri: Uri?) {
        val importing = awaitingFolderImport
        awaitingFolderImport = false
        if (pendingExport != null) saveResult(uri, true)
        else if (uri != null && importing) importFiles(listOf(uri), true)
        else if (uri != null) message("Please choose your files again")
    }
    fun saveResult(uri: Uri?, tree: Boolean = false) {
        val files = pendingExport ?: return
        pendingExport = null
        if (uri == null) return
        runTask("Saving to device", true, action = { lib.export(files, uri, tree, it) }) {
            event("Exported", files.first()); current.selected = emptySet(); message("Saved to device")
        }
    }
}
