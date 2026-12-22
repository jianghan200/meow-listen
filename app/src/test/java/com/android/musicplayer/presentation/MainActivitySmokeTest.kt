package com.android.musicplayer.presentation

import android.content.Intent
import android.os.Looper
import android.widget.TextView
import android.view.View
import androidx.viewpager2.widget.ViewPager2
import com.android.musicplayer.BuildConfig
import com.android.musicplayer.MainApplication
import com.android.musicplayer.R
import com.android.musicplayer.presentation.cloud.CloudFragment
import com.android.musicplayer.presentation.cloud.CloudSection
import com.android.musicplayer.presentation.main.MainActivity
import com.google.android.material.bottomnavigation.BottomNavigationView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = MainApplication::class, shadows = [ShadowMultiDex::class])
class MainActivitySmokeTest {

    @After
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun downloadNotification_reopensCloudOfflineSection() {
        val intent = Intent(RuntimeEnvironment.getApplication(), MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_OPEN_CLOUD, true)
            .putExtra(MainActivity.EXTRA_OPEN_CLOUD_OFFLINE, true)
        val activity = Robolectric.buildActivity(MainActivity::class.java, intent).setup().get()
        shadowOf(Looper.getMainLooper()).idle()

        val pager = activity.findViewById<ViewPager2>(R.id.view_pager)
        assertEquals(3, pager.currentItem)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.cloud_offline).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.cloud_browse).visibility)
    }

    @Test
    fun appStartsWithFiveTabs_andCloudTabOpensConnectionScreen() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        shadowOf(Looper.getMainLooper()).idle()

        val bottomNav = activity.findViewById<BottomNavigationView>(R.id.bottom_nav)
        assertEquals(5, bottomNav.menu.size())
        assertNotNull(bottomNav.menu.findItem(R.id.nav_cloud_item))

        bottomNav.selectedItemId = R.id.nav_cloud_item
        shadowOf(Looper.getMainLooper()).idle()

        val pager = activity.findViewById<ViewPager2>(R.id.view_pager)
        assertEquals(3, pager.currentItem)
        val fragments = activity.supportFragmentManager.fragments
        assertTrue(
            "CloudFragment should be attached after selecting the cloud tab",
            fragments.any { it is CloudFragment }
        )
        assertNotNull(activity.findViewById<View>(R.id.cloud_mode_tabs))

        // 按构建时是否配置了后端地址断言对应空态；测试不依赖本机是否传了 -P 参数。
        val configured = BuildConfig.BAIDU_BACKEND_BASE_URL.isNotBlank()
        val loginTitle = activity.findViewById<TextView>(R.id.login_title)
        assertEquals(
            activity.getString(
                if (configured) R.string.cloud_login_title else R.string.cloud_login_unconfigured_title
            ),
            loginTitle.text.toString()
        )
        assertEquals(
            if (configured) View.VISIBLE else View.GONE,
            activity.findViewById<View>(R.id.login_connect_button).visibility
        )
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.cloud_browse).visibility)

        val cloudFragment = fragments.filterIsInstance<CloudFragment>().first()
        cloudFragment.applySection(CloudSection.OFFLINE)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(View.GONE, activity.findViewById<View>(R.id.cloud_browse).visibility)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.cloud_offline).visibility)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.offline_empty).visibility)
    }
}
