package com.android.musicplayer.presentation.main

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import com.android.musicplayer.R
import com.android.musicplayer.databinding.FragmentLibraryBinding
import com.google.android.material.tabs.TabLayout

/**
 * 「曲库」二级页：把歌曲 / 专辑 / 艺术家 / 流派 / 歌单 收进同一个页面的筛选，
 * 主导航因此只需要 4 个入口，儿童不会在 8 个横滑 tab 里迷路。
 */
class LibraryFragment : Fragment() {

    enum class Section(val index: Int) {
        SONGS(0), ALBUMS(1), ARTISTS(2), GENRES(3), PLAYLISTS(4)
    }

    private var _binding: FragmentLibraryBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentLibraryBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.sectionBanner.root.clipToOutline = true
        binding.createPlaylist.setOnClickListener {
            (activity as? MainActivity)?.showCreatePlaylistDialog()
        }
        val labels = listOf(
            R.string.library_tab_songs,
            R.string.library_tab_albums,
            R.string.library_tab_artists,
            R.string.library_tab_genres,
            R.string.library_tab_playlists
        )
        labels.forEach { binding.libraryTabs.addTab(binding.libraryTabs.newTab().setText(it)) }

        binding.libraryTabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) = switchTo(tab.position)
            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })

        val restored = savedInstanceState?.getInt(STATE_SECTION, 0) ?: 0
        binding.libraryTabs.getTabAt(restored)?.select()
        if (childFragmentManager.findFragmentByTag(tagFor(restored)) == null) {
            switchTo(restored)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_SECTION, binding.libraryTabs.selectedTabPosition.coerceAtLeast(0))
    }

    fun childAt(section: Section): Fragment? =
        childFragmentManager.findFragmentByTag(tagFor(section.index))

    private fun tagFor(index: Int) = "library-$index"

    private fun switchTo(index: Int) {
        if (!isAdded) return
        binding.sectionBanner.root.visibility =
            if (index == Section.SONGS.index) View.GONE else View.VISIBLE
        binding.sectionBanner.landscape.setImageResource(
            when (index) {
                Section.ARTISTS.index -> R.drawable.meow_story_folder_forest
                Section.GENRES.index -> R.drawable.meow_story_folder_ocean
                else -> R.drawable.meow_story_folder_dawn
            }
        )
        binding.libraryPlaylistsHeader.visibility =
            if (index == Section.PLAYLISTS.index) View.VISIBLE else View.GONE
        val targetTag = tagFor(index)
        val transaction = childFragmentManager.beginTransaction()
            .setCustomAnimations(R.anim.tab_enter, 0)
        childFragmentManager.fragments.forEach { existing ->
            if (existing.tag == targetTag) transaction.show(existing) else transaction.hide(existing)
        }
        val existing = childFragmentManager.findFragmentByTag(targetTag)
        if (existing == null) {
            transaction.add(R.id.library_container, createSection(index), targetTag)
        }
        transaction.commitAllowingStateLoss()
    }

    private fun createSection(index: Int): Fragment = when (Section.values().firstOrNull { it.index == index }) {
        Section.SONGS -> SongsFragment()
        Section.ALBUMS -> AlbumsFragment()
        Section.ARTISTS -> ArtistsFragment()
        Section.GENRES -> GenresFragment()
        Section.PLAYLISTS -> PlaylistsFragment()
        null -> SongsFragment()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val STATE_SECTION = "library_section"
    }
}
