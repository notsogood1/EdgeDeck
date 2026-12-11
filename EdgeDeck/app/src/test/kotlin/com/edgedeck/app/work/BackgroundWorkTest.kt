package com.edgedeck.app.work

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import com.edgedeck.app.crash.CrashRules
import com.edgedeck.app.feature.library.ImportPhase
import com.edgedeck.app.feature.library.ImportUi
import com.edgedeck.domain.HfDownloadProgress
import com.edgedeck.domain.HfFileKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundWorkTest {
    private val key = HfFileKey("litert-community/gemma-4-E2B-it-litert-lm", "gemma-4-E2B-it_Google_Tensor_G5.litertlm")

    @Test fun runningWorkBecomesItems() {
        val items = WorkItems.of(
            downloads = mapOf(key to HfDownloadProgress.Downloading(500, 1000, 10.0)),
            import = ImportUi.Running(ImportPhase.Copying, 10, 100, 0.1f),
            importLabel = "model.litertlm",
            generating = true,
            conversationTitle = "Hello",
        )
        assertEquals(listOf(WorkItem.Kind.DOWNLOAD, WorkItem.Kind.IMPORT, WorkItem.Kind.GENERATION), items.map { it.kind })
        assertEquals("Downloading gemma-4-E2B-it_Google_Tensor_G5.litertlm", items[0].title)
        assertEquals("50%", items[0].detail)
        assertEquals(0.5f, items[0].fraction!!, 0.001f)
        assertEquals(0.1f, items[1].fraction!!, 0.001f)
        assertEquals("in \"Hello\"", items[2].detail)
    }

    @Test fun finishedOrPausedWorkIsNotActive() {
        val items = WorkItems.of(
            downloads = mapOf(
                key to HfDownloadProgress.Paused(5, 10),
                key.copy(path = "b") to HfDownloadProgress.Failed("x", partialKept = true),
            ),
            import = ImportUi.Cancelled, importLabel = null, generating = false, conversationTitle = null,
        )
        assertTrue(items.isEmpty())
    }

    @Test fun retryingDownloadStaysActive() {
        val items = WorkItems.of(
            mapOf(key to HfDownloadProgress.Retrying(2, 5, 15, "timeout", 400, 1000)), null, null, false, null,
        )
        assertEquals(1, items.size)
        assertTrue(items[0].detail.contains("retry 2 of 5"))
        assertEquals(0.4f, items[0].fraction!!, 0.001f)
    }

    @Test fun idleUnloadOnlyWhenBackgroundAndNothingRuns() {
        assertNull(IdleUnloadRule.delayMs(inForeground = true, workActive = false, modelLoaded = true, unloadAfterMinutes = 10))
        assertNull(IdleUnloadRule.delayMs(false, workActive = true, modelLoaded = true, unloadAfterMinutes = 10))
        assertNull(IdleUnloadRule.delayMs(false, false, modelLoaded = false, unloadAfterMinutes = 10))
        assertNull(IdleUnloadRule.delayMs(false, false, true, unloadAfterMinutes = null))
        assertNull(IdleUnloadRule.delayMs(false, false, true, 10, apiServerActive = true))
        assertEquals(600_000L, IdleUnloadRule.delayMs(false, false, true, 10))
    }

    @Test fun crashRules() {
        val fg = ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
        val cached = ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED
        assertTrue(CrashRules.shouldReport(ApplicationExitInfo.REASON_CRASH_NATIVE, cached))
        assertTrue(CrashRules.shouldReport(ApplicationExitInfo.REASON_ANR, cached))
        assertTrue(CrashRules.shouldReport(ApplicationExitInfo.REASON_LOW_MEMORY, fg))
        assertFalse(CrashRules.shouldReport(ApplicationExitInfo.REASON_LOW_MEMORY, cached))
        assertFalse(CrashRules.shouldReport(ApplicationExitInfo.REASON_USER_REQUESTED, fg))
        val strings = CrashRules.printableStrings("\u0001\u0002signal 11 (SIGSEGV)\u0000\u0003ab\u0000liblitertlm_jni.so\u0004".toByteArray())
        assertEquals(listOf("signal 11 (SIGSEGV)", "liblitertlm_jni.so"), strings)
    }
}
