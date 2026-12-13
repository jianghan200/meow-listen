package com.android.musicplayer.presentation

import android.content.res.ColorStateList
import android.widget.ImageView
import com.android.musicplayer.R

private val colors = intArrayOf(R.color.peach, R.color.mint, R.color.lilac, R.color.sky, R.color.surface_tint_cream)
private val covers = intArrayOf(
    R.drawable.meow_home_hero, R.drawable.meow_growth_tree, R.drawable.meow_song_placeholder,
    R.drawable.ic_meow_headphones, R.drawable.ic_meow_cat
)

/** Stable across sorting, search and recycled rows. Real artwork takes precedence. */
fun ImageView.bindCover(key: String?, folder: Boolean = false): Int {
    val index = (key.hashCode() and Int.MAX_VALUE) % colors.size
    backgroundTintList = ColorStateList.valueOf(context.getColor(colors[index]))
    scaleType = ImageView.ScaleType.FIT_CENTER
    val fallback = if (folder) R.drawable.ic_meow_folder_cat else covers[index]
    setImageResource(fallback)
    return fallback
}
