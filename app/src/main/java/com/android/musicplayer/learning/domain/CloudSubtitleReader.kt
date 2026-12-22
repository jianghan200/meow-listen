package com.android.musicplayer.learning.domain

import com.android.musicplayer.data.model.CloudException
import com.android.musicplayer.data.model.CloudFile
import com.android.musicplayer.domain.repository.CloudMusicRepository

/** Reads a small SRT/VTT file from the authorized Netdisk scope. */
class CloudSubtitleReader(
    private val cloudRepository: CloudMusicRepository
) {
    suspend fun load(file: CloudFile): SubtitleFileReader.LoadedSubtitle {
        val bytes = try {
            cloudRepository.readFileBytes(
                fsId = file.fsId,
                remotePath = file.path,
                maxBytes = SubtitleFileReader.MAX_BYTES.toLong()
            )
        } catch (e: CloudException) {
            if (e.apiMessage == "file_too_large") throw SubtitleTooLargeException()
            throw e
        }
        return SubtitleFileReader.parseBytes(bytes, file.fileName)
    }
}
