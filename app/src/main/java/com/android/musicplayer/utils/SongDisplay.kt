package com.android.musicplayer.utils

import android.content.Context
import com.android.musicplayer.R

/** 统一清洗音乐标签里的 <unknown>/Unknown Artist 占位值，避免界面出现英文占位符。 */
fun String?.displayArtist(context: Context): String {
    val value = this?.trim().orEmpty()
    if (value.isEmpty() ||
        value.equals("<unknown>", ignoreCase = true) ||
        value.equals("Unknown Artist", ignoreCase = true) ||
        value.equals("未知艺术家", ignoreCase = true)
    ) {
        return context.getString(R.string.unknown_artist)
    }
    return value
}
