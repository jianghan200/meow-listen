package com.android.musicplayer.presentation.main

import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.viewpager2.adapter.FragmentStateAdapter
import com.android.musicplayer.presentation.cloud.CloudFragment

class MainPagerAdapter(fragmentActivity: FragmentActivity) : FragmentStateAdapter(fragmentActivity) {

    override fun getItemCount(): Int = TabPosition.values().size

    override fun createFragment(position: Int): Fragment {
        return when (TabPosition.fromPosition(position)) {
            TabPosition.HOME -> HomeFragment()
            TabPosition.FOLDERS -> FoldersFragment()
            TabPosition.LIBRARY -> LibraryFragment()
            TabPosition.CLOUD -> CloudFragment()
            TabPosition.GROWTH -> GrowthFragment()
            else -> HomeFragment()
        }
    }
}
