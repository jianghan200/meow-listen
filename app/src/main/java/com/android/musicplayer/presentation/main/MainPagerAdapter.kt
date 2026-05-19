package com.android.musicplayer.presentation.main

import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.viewpager2.adapter.FragmentStateAdapter

class MainPagerAdapter(fragmentActivity: FragmentActivity) : FragmentStateAdapter(fragmentActivity) {

    override fun getItemCount(): Int = TabPosition.values().size

    override fun createFragment(position: Int): Fragment {
        return when (TabPosition.fromPosition(position)) {
            TabPosition.HOME -> HomeFragment()
            TabPosition.FOLDERS -> FoldersFragment()
            TabPosition.GROWTH -> GrowthFragment()
            TabPosition.ALBUMS -> AlbumsFragment()
            TabPosition.ARTISTS -> ArtistsFragment()
            TabPosition.GENRES -> GenresFragment()
            TabPosition.PLAYLISTS -> PlaylistsFragment()
            TabPosition.SONGS -> SongsFragment()
            else -> FoldersFragment()
        }
    }
}

