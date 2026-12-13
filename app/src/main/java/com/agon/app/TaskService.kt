package com.agon.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.agon.app.data.Task
import com.agon.app.data.sizeText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Keeps long operations (compression, extraction, hashing) alive while the user leaves the app.
 *
 * The service never owns the work itself: it mirrors [com.agon.app.data.TaskStore] into a
 * progress notification and holds the process at foreground priority. Cancellation is routed
 * back to the ViewModel through an intent action, exactly like the in-app Cancel button.
 */
class TaskService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watcher: Job? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        watcher = scope.launch {
            com.agon.app.data.TaskStore.tasks.collectLatest { tasks ->
                val active = tasks.firstOrNull { it.status == Task.Status.Running }
                if (active == null) {
                    stopSelf()
                } else {
                    notify(active)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            onCancel?.invoke()
        }
        // Not sticky: an interrupted task is reported honestly as Interrupted on next launch.
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        watcher?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun notify(task: Task) {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cancelIntent = PendingIntent.getService(
            this, 1,
            Intent(this, TaskService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(task.title)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancelIntent)
        if (task.total > 0) {
            builder.setProgress(1000, (task.fraction * 1000).toInt(), false)
            builder.setContentText(
                buildString {
                    append(sizeText(task.done)).append(" / ").append(sizeText(task.total))
                    if (task.detail.isNotBlank()) append("  •  ").append(task.detail)
                }
            )
        } else {
            builder.setProgress(0, 0, true)
            if (task.detail.isNotBlank()) builder.setContentText(task.detail)
        }
        val notification: Notification = builder.build()
        starts(notification)
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(ID, notification)
    }

    private fun starts(notification: Notification) {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(ID, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(ID, notification)
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) != null) return
        val channel = NotificationChannel(CHANNEL, "File operations", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Progress for compression, extraction and other long tasks"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL = "zipvale.tasks"
        const val ID = 41
        const val ACTION_CANCEL = "com.agon.app.action.CANCEL_TASK"

        /** Set by the ViewModel so the notification's Cancel button cancels the running task. */
        @Volatile var onCancel: (() -> Unit)? = null

        /** Start (or reuse) the foreground service. Safe to call on any operation. */
        fun start(context: Context) {
            val intent = Intent(context, TaskService::class.java)
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, TaskService::class.java))
        }
    }
}
