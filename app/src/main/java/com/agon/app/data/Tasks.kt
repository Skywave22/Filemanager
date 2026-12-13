package com.agon.app.data

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A single unit of background work. Tasks are observable history, not just progress:
 * the Tasks screen shows every operation that ran, including retries and cancellation.
 */
data class Task(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val kind: Kind,
    val started: Long = System.currentTimeMillis(),
    val finished: Long? = null,
    val status: Status = Status.Running,
    val done: Long = 0,
    val total: Long = 0,
    val detail: String = "",
    val error: String? = null,
    val retry: (() -> Unit)? = null
) {
    enum class Kind(val label: String) {
        Compress("Compress"), Extract("Extract"), Copy("Copy"), Move("Move"), Delete("Delete"),
        Hash("Checksum"), Scan("Scan"), Repair("Repair"), Convert("Convert"), Import("Import"), Export("Export"), Other("Task")
    }

    enum class Status { Running, Succeeded, Failed, Canceled, Interrupted }

    val finishedState get() = status != Status.Running
    val fraction get() = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
    val duration get() = (finished ?: System.currentTimeMillis()) - started
    val canRetry get() = status == Status.Failed && retry != null
}

/**
 * Process-wide task registry. The active Task runs on the ViewModel's scope; this store
 * only mirrors progress so the Tasks screen and notification can observe it without
 * owning the coroutine.
 */
object TaskStore {
    private const val HISTORY_LIMIT = 60
    private val _tasks = MutableStateFlow<List<Task>>(emptyList())
    val tasks: StateFlow<List<Task>> = _tasks.asStateFlow()

    private val running = ConcurrentHashMap<String, Task>()

    val active: Task? get() = _tasks.value.firstOrNull { it.status == Task.Status.Running }

    fun start(id: String, title: String, kind: Task.Kind, retry: (() -> Unit)? = null): Task {
        val task = Task(id = id, title = title, kind = kind, retry = retry)
        running[id] = task
        _tasks.value = (listOf(task) + _tasks.value.filterNot { it.id == id }).take(HISTORY_LIMIT)
        return task
    }

    fun progress(id: String, done: Long, total: Long, detail: String = "") {
        val current = running[id] ?: return
        val next = current.copy(done = done, total = total, detail = detail.ifBlank { current.detail })
        running[id] = next
        _tasks.value = _tasks.value.map { if (it.id == id) next else it }
    }

    fun finish(id: String, status: Task.Status, error: String? = null) {
        val current = running.remove(id) ?: return
        val next = current.copy(status = status, finished = System.currentTimeMillis(), error = error)
        _tasks.value = _tasks.value.map { if (it.id == id) next else it }
    }

    /** Mark anything still "Running" as Interrupted — called on process start. */
    fun recoverInterrupted() {
        _tasks.value = _tasks.value.map {
            if (it.status == Task.Status.Running) it.copy(status = Task.Status.Interrupted, finished = System.currentTimeMillis()) else it
        }
        running.clear()
    }

    fun clearFinished() {
        _tasks.value = _tasks.value.filter { it.status == Task.Status.Running }
    }

    fun remove(id: String) {
        if (running.containsKey(id)) return
        _tasks.value = _tasks.value.filterNot { it.id == id }
    }
}
