package com.android.musicplayer.presentation.tv

import android.view.KeyEvent
import android.view.View
import android.widget.ScrollView
import androidx.core.widget.NestedScrollView

/**
 * 电视端只读信息页（奖励、学习报告、听歌记录）没有多按钮焦点时，
 * 让主滚动容器接管方向键上下滚动；滚到边界后再把按键交给系统寻找按钮焦点。
 */
object TvScrollKeys {

    fun install(scroll: NestedScrollView) {
        install(
            scroll,
            childProvider = { scroll.getChildAt(0) },
            viewportHeight = { scroll.height },
            scrollY = { scroll.scrollY },
            scrollBy = { dy -> scroll.smoothScrollBy(0, dy) }
        )
    }

    fun install(scroll: ScrollView) {
        install(
            scroll,
            childProvider = { scroll.getChildAt(0) },
            viewportHeight = { scroll.height },
            scrollY = { scroll.scrollY },
            scrollBy = { dy -> scroll.smoothScrollBy(0, dy) }
        )
    }

    private fun install(
        view: View,
        childProvider: () -> View?,
        viewportHeight: () -> Int,
        scrollY: () -> Int,
        scrollBy: (Int) -> Unit
    ) {
        view.isFocusable = true
        view.isFocusableInTouchMode = false
        view.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_UP) {
                return@setOnKeyListener keyCode in handledKeys
            }
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            val viewport = viewportHeight().coerceAtLeast(1)
            val contentHeight = childProvider()?.height ?: 0
            val step = (viewport * 0.55f).toInt().coerceAtLeast(1)
            val maxScroll = (contentHeight - viewport).coerceAtLeast(0)
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_PAGE_DOWN -> {
                    if (scrollY() < maxScroll - 4) {
                        scrollBy(step)
                        true
                    } else {
                        false
                    }
                }
                KeyEvent.KEYCODE_DPAD_UP,
                KeyEvent.KEYCODE_PAGE_UP -> {
                    if (scrollY() > 4) {
                        scrollBy(-step)
                        true
                    } else {
                        false
                    }
                }
                else -> false
            }
        }
        view.post { if (!view.hasFocus() && view.isShown) view.requestFocus() }
    }

    private val handledKeys = setOf(
        KeyEvent.KEYCODE_DPAD_UP,
        KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_PAGE_UP,
        KeyEvent.KEYCODE_PAGE_DOWN
    )
}
