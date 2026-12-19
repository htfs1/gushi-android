package com.gushiin.app.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CrashLogTest {
    @Test fun stackIsRedacted() {
        val e = IllegalStateException("login failed password=Secret123 Cookie: sid=abcdef; token=xyz")
        val s = CrashLog.format(Thread.currentThread(), e)
        assertTrue(s.contains("IllegalStateException"))
        assertTrue(s.contains("CrashLogTest"))
        assertFalse(s.contains("Secret123")); assertFalse(s.contains("abcdef")); assertFalse(s.contains("xyz"))
    }

    @Test fun pendingCrashShownOnceAndWrittenToDiag() {
        val ctx = RuntimeEnvironment.getApplication()
        java.io.File(ctx.filesDir, "last_crash.txt").writeText(CrashLog.format(Thread.currentThread(), RuntimeException("boom")))
        ctx.getSharedPreferences("crash", 0).edit().putBoolean("pending", true).commit()
        val first = CrashLog.takePending(ctx)
        assertTrue(first!!.contains("boom"))
        assertTrue(CrashLog.takePending(ctx) == null)
        assertTrue(CrashLog.last(ctx)!!.contains("boom"))   // 仍然能在诊断里复制
    }
}
