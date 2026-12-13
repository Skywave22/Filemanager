package com.agon.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.agon.app.data.*
import com.agon.app.ui.components.*
import com.agon.app.viewmodel.ValeModel

/**
 * Tasks: a live queue of everything Zipvale has run, with honest statuses.
 *
 * Running work shows a determinate bar when the engine reports sizes and an
 * indeterminate one when it cannot (streams with unknown totals). Failed tasks
 * offer a real Retry that re-runs the original action; interrupted tasks mean the
 * process died mid-operation and are never silently resumed.
 */
@Composable
fun TasksScreen(vm: ValeModel) {
    val tasks by TaskStore.tasks.collectAsState()
    val running = tasks.firstOrNull { it.status == Task.Status.Running }
    val history = tasks.filterNot { it.status == Task.Status.Running }
    Column(Modifier.fillMaxSize()) {
        Top("Tasks") {
            if (history.isNotEmpty()) Tool(Icons.Outlined.DeleteSweep, "Clear finished") { vm.clearFinishedTasks() }
        }
        if (tasks.isEmpty()) {
            EmptyState(
                Art.Clock, "No tasks yet",
                "Compression, extraction, moves and checksums appear here with live progress and results.",
                "Browse files"
            ) { vm.tab(1) }
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            running?.let { task ->
                item("running") {
                    Text("Running", Modifier.padding(start = 21.dp, top = 10.dp, bottom = 8.dp), style = fonts.titleSmall, color = colors.onSurfaceVariant)
                    RunningCard(vm, task)
                }
            }
            if (history.isNotEmpty()) {
                item("history-title") {
                    Text("Recent", Modifier.padding(start = 21.dp, top = 18.dp, bottom = 8.dp), style = fonts.titleSmall, color = colors.onSurfaceVariant)
                }
                items(history, key = { it.id }) { task ->
                    TaskRow(vm, task)
                }
            }
        }
    }
}

@Composable
private fun RunningCard(vm: ValeModel, task: Task) {
    val tone = colors.primary
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(20.dp)).background(colors.surface)
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(42.dp).background(tone.copy(alpha = .14f), RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center
            ) { Icon(iconOf(task.kind), null, Modifier.size(21.dp), tone) }
            Spacer(Modifier.width(13.dp))
            Column(Modifier.weight(1f)) {
                Text(task.title, style = fonts.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (task.detail.isNotBlank())
                    Text(task.detail, style = fonts.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            TextButton(vm::cancel) { Text("Cancel") }
        }
        Spacer(Modifier.height(12.dp))
        if (task.total > 0) {
            LinearProgressIndicator(
                progress = { task.fraction },
                modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${sizeText(task.done)} / ${sizeText(task.total)}", Modifier.weight(1f), style = fonts.bodySmall)
                Text("${(task.fraction * 100).toInt()}%", style = fonts.titleSmall, color = tone)
            }
        } else {
            LinearProgressIndicator(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)))
            Spacer(Modifier.height(6.dp))
            Text("Working…", style = fonts.bodySmall, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun TaskRow(vm: ValeModel, task: Task) {
    val (label, tone) = when (task.status) {
        Task.Status.Succeeded -> "Completed" to Color(0xFF0AB487)
        Task.Status.Failed -> "Failed" to colors.error
        Task.Status.Canceled -> "Canceled" to colors.onSurfaceVariant
        Task.Status.Interrupted -> "Interrupted" to Color(0xFFED8B1C)
        Task.Status.Running -> "Running" to colors.primary
    }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(18.dp)).background(colors.surface)
            .padding(horizontal = 14.dp, vertical = 13.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(38.dp).background(tone.copy(alpha = .12f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) { Icon(iconOf(task.kind), null, Modifier.size(19.dp), tone) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(task.title, style = fonts.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                Text(
                    "$label  ·  ${timeAgo(task.finished ?: task.started)}${if (task.total > 0 && task.status == Task.Status.Succeeded) "  ·  ${sizeText(task.total)}" else ""}",
                    style = fonts.bodySmall, color = tone, fontWeight = FontWeight.Medium
                )
            }
            if (task.canRetry) {
                TextButton({ vm.retryTask(task.id) }) { Text("Retry") }
            } else {
                IconButton({ vm.removeTask(task.id) }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Outlined.Close, "Remove from list", Modifier.size(18.dp), colors.onSurfaceVariant)
                }
            }
        }
        if (task.status == Task.Status.Failed && !task.error.isNullOrBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                task.error.orEmpty(),
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(colors.error.copy(alpha = .08f))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                style = fonts.bodySmall, color = colors.error, maxLines = 3, overflow = TextOverflow.Ellipsis
            )
        }
        if (task.status == Task.Status.Interrupted) {
            Spacer(Modifier.height(6.dp))
            Text(
                "The app closed before this finished. Files already finalized are safe; nothing partial was kept.",
                style = fonts.bodySmall, color = colors.onSurfaceVariant
            )
        }
    }
}

private fun iconOf(kind: Task.Kind) = when (kind) {
    Task.Kind.Compress -> Icons.Outlined.Compress
    Task.Kind.Extract -> Icons.Outlined.Unarchive
    Task.Kind.Copy -> Icons.Outlined.ContentCopy
    Task.Kind.Move -> Icons.Outlined.DriveFileRenameOutline
    Task.Kind.Delete -> Icons.Outlined.DeleteOutline
    Task.Kind.Hash -> Icons.Outlined.Fingerprint
    Task.Kind.Scan -> Icons.Outlined.PieChartOutline
    Task.Kind.Repair -> Icons.Outlined.Build
    Task.Kind.Convert -> Icons.Outlined.Transform
    Task.Kind.Import -> Icons.Outlined.FileDownload
    Task.Kind.Export -> Icons.Outlined.FileUpload
    Task.Kind.Other -> Icons.Outlined.History
}

/** Compact relative time: "just now", "4m ago", "2h ago", then a date. */
internal fun timeAgo(millis: Long): String {
    val delta = System.currentTimeMillis() - millis
    return when {
        delta < 60_000 -> "just now"
        delta < 3_600_000 -> "${delta / 60_000}m ago"
        delta < 86_400_000 -> "${delta / 3_600_000}h ago"
        else -> dateText(millis)
    }
}
