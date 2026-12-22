package com.android.musicplayer.presentation.cloud

import androidx.annotation.StringRes
import com.android.musicplayer.data.model.CloudAudio
import com.android.musicplayer.data.model.CloudFailureReason
import com.android.musicplayer.data.model.CloudFolder
import com.android.musicplayer.data.model.Song

enum class CloudSection { BROWSE, FAVORITES, OFFLINE }

enum class CloudBrowseMode { NONE, ROOTS, FOLDER, SEARCH }

data class CloudCrumb(val label: String, val path: String?)

sealed interface CloudRow {
    val key: String

    data class Folder(
        val folder: CloudFolder,
        val isAuthorizedRoot: Boolean = false
    ) : CloudRow {
        override val key: String get() = "folder:${folder.path}"
    }

    data class Track(val track: CloudAudio) : CloudRow {
        override val key: String get() = "track:${track.fsId}"
    }
}

data class CloudBrowserState(
    val mode: CloudBrowseMode = CloudBrowseMode.NONE,
    val fullDisk: Boolean = false,
    val roots: List<String> = emptyList(),
    val path: String? = null,
    val crumbs: List<CloudCrumb> = emptyList(),
    val items: List<CloudRow> = emptyList(),
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val error: CloudFailureReason? = null,
    val footerError: CloudFailureReason? = null,
    val downloadAllPreparing: Boolean = false,
    val searchQuery: String = "",
    val searchFoldersOnly: Boolean = false,
    val searchRecursive: Boolean = true,
    val searchScopeLabel: String? = null
) {
    val tracks: List<CloudAudio>
        get() = items.filterIsInstance<CloudRow.Track>().map { it.track }
}

sealed interface CloudUiEvent {
    data class OpenBrowser(val url: String) : CloudUiEvent
    data class ShowMessage(
        @param:StringRes val messageRes: Int,
        val formatArgs: List<Any> = emptyList()
    ) : CloudUiEvent
    data class ShowError(val reason: CloudFailureReason) : CloudUiEvent
    data class ConfirmDownloadFolder(
        val folderName: String,
        val count: Int,
        val totalBytes: Long
    ) : CloudUiEvent
    data class PlayQueue(
        val current: Song,
        val queue: ArrayList<Song>,
        val queueName: String
    ) : CloudUiEvent
}
