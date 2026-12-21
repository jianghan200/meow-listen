package com.android.musicplayer.presentation.learning

import android.os.Looper
import android.view.View
import android.widget.TextView
import com.android.musicplayer.MainApplication
import com.android.musicplayer.R
import com.android.musicplayer.presentation.ShadowMultiDex
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = MainApplication::class, shadows = [ShadowMultiDex::class])
class LearningUiSmokeTest {

    @After
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun videoLibrary_inflatesEmptyStateAndAccountEntry() {
        val activity = Robolectric.buildActivity(VideoLibraryActivity::class.java).setup().get()
        shadowOf(Looper.getMainLooper()).idle()

        val empty = activity.findViewById<View>(R.id.video_library_empty)
        assertEquals(View.VISIBLE, empty.visibility)
        assertNotNull(activity.findViewById<View>(R.id.video_library_import))
        assertNotNull(activity.findViewById<TextView>(R.id.video_library_account_chip))
        assertNotNull(activity.findViewById<TextView>(R.id.video_library_stars))
    }

    @Test
    fun accountScreen_signedOut_showsAuthFormNotDashboard() {
        val activity = Robolectric.buildActivity(AccountActivity::class.java).setup().get()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.account_auth_group).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.account_dashboard_group).visibility)
        assertNotNull(activity.findViewById<View>(R.id.account_email))
        assertNotNull(activity.findViewById<View>(R.id.account_password))
    }

    @Test
    fun wordbook_inflatesEmptyState() {
        val activity = Robolectric.buildActivity(WordbookActivity::class.java).setup().get()
        shadowOf(Looper.getMainLooper()).idle()

        val empty = activity.findViewById<View>(R.id.wordbook_empty)
        assertEquals(View.VISIBLE, empty.visibility)
        assertEquals(
            activity.getString(R.string.wordbook_empty_title),
            activity.findViewById<TextView>(R.id.empty_state_title).text.toString()
        )
    }

    @Test
    fun membershipScreen_signedOut_showsLoginOrServiceState() {
        val activity = Robolectric.buildActivity(MembershipActivity::class.java).setup().get()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.membership_content_group).visibility)
        assertNotNull(activity.findViewById<TextView>(R.id.membership_status_title))
        assertNotNull(activity.findViewById<View>(R.id.membership_loading_group))
    }
}
