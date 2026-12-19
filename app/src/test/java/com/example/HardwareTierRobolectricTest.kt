package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.hardware.DeviceProfiler
import com.example.core.security.VaultNetworkLock
import com.example.core.watchdog.CrashLoopWatchdog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HardwareTierRobolectricTest {

    @Test
    fun `watchdog detects stale crash lock and quarantines model`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val watchdog = CrashLoopWatchdog(ctx)
        watchdog.clearQuarantine(null)

        assertNull(watchdog.checkAndQuarantineOnLaunch())
        watchdog.beginModelLoad("test::qwen", "Qwen2.5-1.5B")
        val recovered = watchdog.checkAndQuarantineOnLaunch()
        assertNotNull(recovered)
        assertEquals("test::qwen", recovered!!.modelId)
        assertTrue(watchdog.getQuarantinedModelIds().contains("test::qwen"))

        watchdog.clearQuarantine("test::qwen")
        assertFalse(watchdog.getQuarantinedModelIds().contains("test::qwen"))
    }

    @Test
    fun `network whitelist allows only Hugging Face domains`() {
        assertTrue(VaultNetworkLock.isAllowedHost("huggingface.co"))
        assertTrue(VaultNetworkLock.isAllowedHost("hf.co"))
        assertTrue(VaultNetworkLock.isAllowedHost("cdn-lfs-us-1.hf.co"))
        assertFalse(VaultNetworkLock.isAllowedHost("analytics.google.com"))
        assertFalse(VaultNetworkLock.isAllowedHost("evil-example.com"))
    }

    @Test
    fun `device profiler captures non-zero logical cores and app name`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("LocalVault", ctx.getString(R.string.app_name))
        val profile = DeviceProfiler(ctx).captureProfile()
        assertTrue(profile.logicalCores >= 1)
    }
}
