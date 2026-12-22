package com.android.musicplayer.presentation.songplayer

import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.fragment.app.FragmentManager
import coil.load
import coil.request.CachePolicy
import com.android.musicplayer.R
import com.android.musicplayer.utils.displayArtist
import com.android.musicplayer.data.model.Song
import com.android.player.SongPlayerViewModel
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import java.io.File
import java.net.URLDecoder
import java.text.DecimalFormat

class SongPlayerDetailBottomSheet : BottomSheetDialogFragment() {

    companion object {
        private const val TAG = "SongPlayerDetailBottomSheet"

        fun show(fragmentManager: FragmentManager, song: Song, viewModel: SongPlayerViewModel) {
            val fragment = SongPlayerDetailBottomSheet().apply {
                arguments = Bundle().apply {
                    putParcelable("song", song)
                }
                this.viewModel = viewModel
            }
            fragment.show(fragmentManager, TAG)
        }
    }

    private var song: Song? = null
    private var viewModel: SongPlayerViewModel? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        song = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            arguments?.getParcelable("song", Song::class.java)
        } else {
            @Suppress("DEPRECATION")
            arguments?.getParcelable("song")
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        return inflater.inflate(R.layout.bottom_sheet_song_detail, container, false)
    }

    override fun onStart() {
        super.onStart()
        val dialog = dialog ?: return
        if (!resources.getBoolean(R.bool.is_tablet)) return
        val maxWidth = resources.getDimensionPixelSize(R.dimen.song_detail_sheet_max_width)
        val screenWidth = resources.displayMetrics.widthPixels
        val lp = dialog.window?.attributes ?: return
        lp.width = minOf(screenWidth, maxWidth)
        lp.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        dialog.window?.attributes = lp
    }

    private var albumArtView: ImageView? = null
    private var titleTextView: TextView? = null
    private var artistTextView: TextView? = null
    private var albumTextView: TextView? = null
    private var genreTextView: TextView? = null
    private var durationTextView: TextView? = null
    private var fileNameTextView: TextView? = null
    private var filePathTextView: TextView? = null
    private var fileSizeTextView: TextView? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        albumArtView = view.findViewById(R.id.detail_album_art)
        titleTextView = view.findViewById(R.id.detail_title)
        artistTextView = view.findViewById(R.id.detail_artist)
        albumTextView = view.findViewById(R.id.detail_album_text)
        genreTextView = view.findViewById(R.id.detail_genre_text)
        durationTextView = view.findViewById(R.id.detail_duration_text)
        fileNameTextView = view.findViewById(R.id.detail_file_name_text)
        filePathTextView = view.findViewById(R.id.detail_file_path_text)
        fileSizeTextView = view.findViewById(R.id.detail_file_size_text)

        // Show initial data
        song?.let { updateUI(it) }

        // Dismiss when song changes (don't show stale info for a different song)
        viewModel?.mediaItemData?.observe(viewLifecycleOwner) { mediaItem ->
            val newId = mediaItem.mediaId
            if (newId != song?.id) {
                dismissAllowingStateLoss()
            }
        }
    }

    private fun updateUI(song: Song) {
        titleTextView?.text = song.title ?: ""
        artistTextView?.text = song.artist.displayArtist(requireContext())

        if (!song.albumArt.isNullOrEmpty()) {
            albumArtView?.load(File(song.albumArt!!)) {
                placeholder(R.drawable.ic_meow_moon)
                CachePolicy.ENABLED
                error(R.drawable.ic_meow_moon)
            }
        } else {
            albumArtView?.setImageResource(R.drawable.ic_meow_moon)
        }

        albumTextView?.text = song.album ?: "-"
        genreTextView?.text = song.genre ?: "-"

        val duration = viewModel?.songDurationData?.value ?: 0
        durationTextView?.text = if (duration > 0) {
            viewModel?.songDurationTextData?.value ?: formatDuration(duration.toLong())
        } else {
            getDurationFromMetadata(song.path) ?: "-"
        }

        // Decode URI-encoded paths and extract real file path
        val realPath = getRealPath(song.path)
        val file = File(realPath)
        fileNameTextView?.text = file.name
        filePathTextView?.text = file.parent ?: realPath
        fileSizeTextView?.text = if (file.exists()) formatFileSize(file.length()) else "-"
    }

    private fun getRealPath(path: String): String {
        // Handle URI strings like "file:///storage/.../%E5%90%8C%E6%A0%A1..."
        return try {
            if (path.startsWith("file://")) {
                val uri = Uri.parse(path)
                val decoded = URLDecoder.decode(uri.path ?: path, "UTF-8")
                decoded
            } else if (path.contains("%")) {
                URLDecoder.decode(path, "UTF-8")
            } else {
                path
            }
        } catch (_: Exception) {
            path
        }
    }

    private fun getDurationFromMetadata(path: String): String? {
        return try {
            val realPath = getRealPath(path)
            val retriever = MediaMetadataRetriever()
            retriever.setDataSource(realPath)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            retriever.release()
            durationMs?.let { formatDuration(it) }
        } catch (_: Exception) {
            null
        }
    }

    private fun formatDuration(millis: Long): String {
        val totalSeconds = millis / 1000
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return "%d:%02d".format(minutes, seconds)
    }

    private fun formatFileSize(bytes: Long): String {
        val df = DecimalFormat("#.##")
        return when {
            bytes < 1024 -> "$bytes B"
            bytes < 1024 * 1024 -> "${df.format(bytes / 1024.0)} KB"
            bytes < 1024 * 1024 * 1024 -> "${df.format(bytes / (1024.0 * 1024))} MB"
            else -> "${df.format(bytes / (1024.0 * 1024 * 1024))} GB"
        }
    }
}
