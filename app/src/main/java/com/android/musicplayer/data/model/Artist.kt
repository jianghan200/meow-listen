package com.android.musicplayer.data.model

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

@Parcelize
data class Artist(
    val name: String,
    val albumCount: Int = 0,
    val songCount: Int = 0,
    val albumArt: String? = null
) : Parcelable

