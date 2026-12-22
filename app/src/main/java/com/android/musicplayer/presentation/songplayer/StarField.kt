package com.android.musicplayer.presentation.songplayer

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import com.android.musicplayer.R
import kotlin.math.sin
import kotlin.random.Random

/** Separate from the cover so even a photograph stays still while the sky moves. */
class StarField(context: Context, attrs: AttributeSet) : View(context, attrs) {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val warm = context.getColor(R.color.honey)
    private val light = context.getColor(R.color.text_on_media)
    private val seed = Random(31)
    private val points = FloatArray(54 * 3) { seed.nextFloat() }
    private val star = Path().apply {
        moveTo(0f, -1f)
        quadTo(0.08f, -0.08f, 0.78f, 0f)
        quadTo(0.08f, 0.08f, 0f, 1f)
        quadTo(-0.08f, 0.08f, -0.78f, 0f)
        quadTo(-0.08f, -0.08f, 0f, -1f)
        close()
    }
    private var phase = 0f
    private val clock = ValueAnimator.ofFloat(0f, (2 * Math.PI).toFloat()).apply {
        duration = 5800
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }

    fun setPlaying(playing: Boolean) {
        if (playing && !clock.isStarted) clock.start()
        if (!playing) clock.cancel()
    }

    override fun onDetachedFromWindow() {
        clock.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val density = resources.displayMetrics.density
        for (i in points.indices step 3) {
            val x = width * points[i]
            val y = height * (0.1f + 0.48f * points[i + 1])
            val z = points[i + 2]
            val pulse = sin(phase * (1 + i % 2) + z * 28)
            ink.color = if (i % 2 == 0) light else warm
            ink.alpha = (150 + 85 * pulse).toInt()
            if (i % 12 == 0) {
                canvas.save()
                canvas.translate(x, y + 3 * density * pulse)
                val size = (4 + 5 * z + pulse) * density
                canvas.scale(size, size)
                canvas.drawPath(star, ink)
                canvas.restore()
            } else {
                canvas.drawCircle(x, y, density * (0.6f + z), ink)
            }
        }
    }
}
