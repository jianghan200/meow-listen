package com.android.player.notification

import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.FrameLayout
import com.android.player.R
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.ServiceTestRule
import com.android.player.service.SongPlayerService
import org.junit.Before
import org.junit.Test
import org.junit.Assert.*
import org.junit.Rule
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlayerNotificationManagerTest {

    @get:Rule
    val mServiceRule: ServiceTestRule = ServiceTestRule()
    lateinit var notificationManager: PlayerNotificationManager

    @Before
    fun setUp() {
        val intent = Intent(ApplicationProvider.getApplicationContext(), SongPlayerService::class.java)
        val binder = mServiceRule.bindService(intent)
        val serviceSong: SongPlayerService = (binder as SongPlayerService.LocalBinder).service
        notificationManager = PlayerNotificationManager(serviceSong)
    }

    @Test
    @Suppress("DEPRECATION")
    fun transportButtonsAreBoundInBothPlaybackStates() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().runOnMainSync {
            try {
                notificationManager.createMediaNotification()
                for (playing in listOf(false, true)) {
                    val notification = requireNotNull(notificationManager.generateNotification(playing))
                    val controls = requireNotNull(notification.bigContentView).apply(context, FrameLayout(context))
                    val play = controls.findViewById<View>(R.id.expanded_notification_play_image_view)
                    val pause = controls.findViewById<View>(R.id.expanded_notification_pause_image_view)
                    assertEquals(!playing, play.visibility == View.VISIBLE)
                    assertEquals(playing, pause.visibility == View.VISIBLE)
                    listOf(
                        play, pause,
                        controls.findViewById<View>(R.id.expanded_notification_skip_back_image_view),
                        controls.findViewById<View>(R.id.expanded_notification_skip_next_image_view),
                        controls.findViewById<View>(R.id.expanded_notification_clear_image_view)
                    ).forEach { assertTrue(it.hasOnClickListeners()) }
                }
            } finally {
                notificationManager.release()
            }
        }
    }

    @Test
    fun testStartNotification() {
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().runOnMainSync {
            try {
                notificationManager.createMediaNotification()
                assertTrue(notificationManager.mStarted)
            } finally {
                notificationManager.release()
            }
        }
    }
}