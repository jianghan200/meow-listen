package com.android.musicplayer.data.model

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

@Parcelize
data class Album(
    val name: String,
    val artist: String?,
    val songCount: Int = 0,
    val albumArt: String? = null
) : Parcelable

