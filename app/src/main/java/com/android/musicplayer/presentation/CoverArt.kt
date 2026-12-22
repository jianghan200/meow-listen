package com.android.musicplayer.presentation

import android.content.res.ColorStateList
import android.widget.ImageView
import coil.load
import java.io.File
import com.android.musicplayer.R
import com.android.musicplayer.data.model.Song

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

private val folderIllustrations = intArrayOf(
    R.drawable.meow_story_folder_night, R.drawable.meow_story_folder_forest,
    R.drawable.meow_story_folder_ocean, R.drawable.meow_story_folder_dawn
)

/** Keep headings legible over illustrated cards in both themes, including recycled rows. */
fun android.view.View.bindFolderIllustration(key: String) {
    val selected = storyIllustrationIndex(key)
    val card = androidx.appcompat.content.res.AppCompatResources
        .getDrawable(context, R.drawable.bg_meow_card)!!.mutate()
    val art = androidx.appcompat.content.res.AppCompatResources
        .getDrawable(context, folderIllustrations[selected])!!.mutate()
    val surface = context.getColor(R.color.surface_card)
    val isNight = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
        android.content.res.Configuration.UI_MODE_NIGHT_YES
    if (isNight) art.alpha = 130
    val haze = android.graphics.drawable.GradientDrawable(
        android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
        intArrayOf(surface, surface, surface and 0x00ffffff)
    )
    background = android.graphics.drawable.LayerDrawable(arrayOf(card, art, haze))
    clipStoryCorners(R.dimen.radius_card_list)
}

private fun storyIllustrationIndex(key: String): Int = when {
    key.contains("睡") || key.contains("晚") -> 0
    key.contains("自然") || key.contains("森林") -> 1
    key.contains("英语") || key.contains("海") -> 2
    key.contains("钢琴") || key.contains("早") -> 3
    else -> (key.hashCode() and Int.MAX_VALUE) % folderIllustrations.size
}

private val coverIllustrations = intArrayOf(
    R.drawable.meow_story_cover_night, R.drawable.meow_story_cover_forest,
    R.drawable.meow_story_cover_ocean, R.drawable.meow_story_cover_dawn
)

fun ImageView.loadStoryCover(song: Song) {
    val cover = bindStoryCover(song)
    load(song.albumArt?.takeIf(String::isNotBlank)?.let(::File)) {
        placeholder(cover)
        fallback(cover)
        error(cover)
    }
}

fun ImageView.bindStoryCover(song: Song): Int =
    bindStoryCover(listOfNotNull(song.album, song.artist, song.title).joinToString(" "))

fun ImageView.bindStoryCover(key: String): Int {
    val cover = coverIllustrations[storyIllustrationIndex(key)]
    scaleType = ImageView.ScaleType.CENTER_CROP
    setImageResource(cover)
    return cover
}

internal fun android.view.View.clipStoryCorners(radius: Int) {
    val px = resources.getDimension(radius)
    outlineProvider = object : android.view.ViewOutlineProvider() {
        override fun getOutline(view: android.view.View, outline: android.graphics.Outline) {
            outline.setRoundRect(0, 0, view.width, view.height, px)
        }
    }
    clipToOutline = true
}
