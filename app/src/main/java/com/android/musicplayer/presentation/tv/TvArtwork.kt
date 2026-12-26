package com.android.musicplayer.presentation.tv

import android.content.Context
import android.graphics.Canvas
import android.graphics.Path
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatImageView
import com.android.musicplayer.R

private val scenes = intArrayOf(
    R.drawable.tv_whale, R.drawable.tv_deer, R.drawable.tv_moon, R.drawable.tv_plane
)
private val thumbnails = intArrayOf(
    R.drawable.tv_whale_thumb, R.drawable.tv_deer_thumb, R.drawable.tv_moon_thumb, R.drawable.tv_plane_thumb
)

private fun sceneIndex(name: String): Int = when {
    "森林" in name || "自然" in name -> 1
    "晚安" in name || "睡" in name || "月亮" in name -> 2
    "海" in name || "鲸" in name -> 0
    "早" in name || "晨" in name || "飞机" in name -> 3
    else -> (name.hashCode() and Int.MAX_VALUE) % scenes.size
}

internal fun tvScene(name: String) = scenes[sceneIndex(name)]
internal fun tvThumbnail(name: String) = thumbnails[sceneIndex(name)]

// Software-rendered TVs do not honor a parent's clipToOutline. Clip the image
// and its gradient together, leaving text and the focus stroke outside the mask.
class TvArtwork @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : AppCompatImageView(context, attrs) {
    private val mask = Path()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val radius = when (id) {
            R.id.tv_brand, R.id.tv_now_playing_art -> resources.getDimension(R.dimen.radius_thumb)
            R.id.tv_hero_art -> 24f * resources.displayMetrics.density
            R.id.tv_growth_art, R.id.tv_source_local, R.id.tv_source_cloud ->
                resources.getDimension(R.dimen.radius_card_list)
            else -> resources.getDimension(R.dimen.radius_card)
        }
        val corners = when (id) {
            R.id.tv_hero_art, R.id.tv_growth_art, R.id.tv_folder_cover -> floatArrayOf(0f, 0f, radius, radius, radius, radius, 0f, 0f)
            R.id.video_folder_icon, R.id.tv_source_local, R.id.tv_source_cloud ->
                floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
            else -> FloatArray(8) { radius }
        }
        mask.rewind()
        mask.addRoundRect(0f, 0f, w.toFloat(), h.toFloat(), corners, Path.Direction.CW)
    }

    override fun draw(canvas: Canvas) {
        val save = canvas.save()
        canvas.clipPath(mask)
        super.draw(canvas)
        canvas.restoreToCount(save)
    }
}
