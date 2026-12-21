package com.android.musicplayer.presentation

import android.content.Intent
import android.net.Uri
import com.android.musicplayer.presentation.cloud.BaiduOAuthCallbackActivity
import com.android.musicplayer.presentation.main.MainActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.koin.core.context.stopKoin
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BaiduOAuthCallbackActivityTest {

    @After
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun successCallback_forwardsOnlyStatusAndOpensCloudTab() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val data = Uri.parse("meowlisten://baidu-oauth/complete?status=success")
        val callback = BaiduOAuthCallbackActivity::class.java
        val activity = Robolectric.buildActivity(callback, Intent(context, callback).setData(data))
            .setup()
            .get()

        val started = shadowOf(activity).nextStartedActivity
        assertNotNull(started)
        assertEquals(MainActivity::class.java.name, started.component?.className)
        assertEquals("success", started.getStringExtra(MainActivity.EXTRA_CLOUD_AUTH_STATUS))
        assertFalse(started.hasExtra(MainActivity.EXTRA_CLOUD_AUTH_REASON))
        assertTrue(started.getBooleanExtra(MainActivity.EXTRA_OPEN_CLOUD, false))
        assertFalse(started.hasExtra(MainActivity.EXTRA_OPEN_CLOUD_OFFLINE))
        assertTrue(activity.isFinishing)
    }

    @Test
    fun errorCallback_forwardsReason() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val data = Uri.parse("meowlisten://baidu-oauth/complete?status=error&reason=access_denied")
        val callback = BaiduOAuthCallbackActivity::class.java
        val activity = Robolectric.buildActivity(callback, Intent(context, callback).setData(data))
            .setup()
            .get()

        val started = shadowOf(activity).nextStartedActivity
        assertNotNull(started)
        assertEquals("error", started.getStringExtra(MainActivity.EXTRA_CLOUD_AUTH_STATUS))
        assertEquals("access_denied", started.getStringExtra(MainActivity.EXTRA_CLOUD_AUTH_REASON))
    }
}
