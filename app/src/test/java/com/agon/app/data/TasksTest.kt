package com.agon.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TasksTest {
    @Test fun progressAndFinishTransitions() {
        TaskStore.clearFinished()
        val task = TaskStore.start("t1","Compressing",Task.Kind.Compress)
        assertEquals(Task.Status.Running, TaskStore.active?.status)
        TaskStore.progress("t1", 250, 1000, "photo.jpg")
        val running = TaskStore.tasks.value.first { it.id == "t1" }
        assertEquals(0.25f, running.fraction, 0.001f)
        assertEquals("photo.jpg", running.detail)
        TaskStore.finish("t1", Task.Status.Succeeded)
        val done = TaskStore.tasks.value.first { it.id == "t1" }
        assertEquals(Task.Status.Succeeded, done.status)
        assertNotNull(done.finished)
        assertNull(TaskStore.active)
    }

    @Test fun failureCarriesErrorAndRetry() {
        TaskStore.clearFinished()
        var retried = false
        TaskStore.start("t2","Extracting",Task.Kind.Extract) { retried = true }
        TaskStore.finish("t2", Task.Status.Failed, "Wrong password")
        val task = TaskStore.tasks.value.first { it.id == "t2" }
        assertEquals("Wrong password", task.error)
        assertTrue(task.canRetry)
        task.retry?.invoke()
        assertTrue(retried)
    }

    @Test fun interruptionIsReportedNotResumed() {
        TaskStore.clearFinished()
        TaskStore.start("t3","Hashing",Task.Kind.Hash)
        TaskStore.recoverInterrupted()
        val task = TaskStore.tasks.value.first { it.id == "t3" }
        assertEquals(Task.Status.Interrupted, task.status)
        assertNull(TaskStore.active)
    }

    @Test fun finishedTasksCanBeClearedButRunningKept() {
        TaskStore.clearFinished()
        TaskStore.start("t4","Compressing",Task.Kind.Compress)
        TaskStore.finish("t4", Task.Status.Canceled)
        TaskStore.start("t5","Moving",Task.Kind.Move)
        TaskStore.clearFinished()
        val ids = TaskStore.tasks.value.map { it.id }
        assertEquals(listOf("t5"), ids)
        TaskStore.finish("t5", Task.Status.Succeeded)
        TaskStore.clearFinished()
        assertTrue(TaskStore.tasks.value.isEmpty())
    }

    @Test fun unknownProgressIsIgnored() {
        TaskStore.clearFinished()
        TaskStore.progress("missing", 1, 2)
        TaskStore.finish("missing", Task.Status.Failed)
        assertFalse(TaskStore.tasks.value.any { it.id == "missing" })
    }
}
