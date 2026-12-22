package com.android.musicplayer.presentation.cloud

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.android.musicplayer.R
import com.android.musicplayer.data.model.FolderCategory
import com.android.musicplayer.data.model.FolderProfile
import com.android.musicplayer.data.model.parseFolderTags

/** 文件夹分类/标签的统一展示与编辑弹窗，网盘和本地文件夹共用。 */
object FolderProfileUi {

    fun categoryLabel(context: Context, category: FolderCategory): String = when (category) {
        FolderCategory.CHINESE -> context.getString(R.string.folder_category_chinese)
        FolderCategory.ENGLISH -> context.getString(R.string.folder_category_english)
        FolderCategory.UNSPECIFIED -> context.getString(R.string.folder_category_unspecified)
    }

    fun summary(context: Context, profile: FolderProfile?): String? {
        profile ?: return null
        val parts = mutableListOf<String>()
        if (profile.categoryValue != FolderCategory.UNSPECIFIED) {
            parts += categoryLabel(context, profile.categoryValue)
        }
        if (profile.tagList.isNotEmpty()) parts += profile.tagList.joinToString(" · ")
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    fun showEditor(
        context: Context,
        folderName: String,
        profile: FolderProfile?,
        onSave: (FolderCategory, List<String>) -> Unit
    ) {
        val density = context.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
        }
        container.addView(TextView(context).apply {
            text = context.getString(R.string.folder_profile_category_label)
            setTextColor(context.getColor(R.color.colorTextPrimary))
            textSize = 14f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })

        val group = RadioGroup(context).apply {
            orientation = RadioGroup.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }
        val categories = listOf(
            FolderCategory.UNSPECIFIED,
            FolderCategory.CHINESE,
            FolderCategory.ENGLISH
        )
        val buttons = mutableMapOf<Int, FolderCategory>()
        categories.forEach { category ->
            val button = RadioButton(context).apply {
                id = View.generateViewId()
                text = categoryLabel(context, category)
                textSize = 14f
                setTextColor(context.getColor(R.color.colorTextPrimary))
                layoutParams = RadioGroup.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            buttons[button.id] = category
            group.addView(button)
            if ((profile?.categoryValue ?: FolderCategory.UNSPECIFIED) == category) {
                group.check(button.id)
            }
        }
        container.addView(group)

        container.addView(TextView(context).apply {
            text = context.getString(R.string.folder_profile_tags_label)
            setTextColor(context.getColor(R.color.colorTextPrimary))
            textSize = 14f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        })

        val input = EditText(context).apply {
            hint = context.getString(R.string.folder_profile_tags_hint)
            setText(profile?.tagList?.joinToString("，").orEmpty())
            setTextColor(context.getColor(R.color.colorTextPrimary))
            setHintTextColor(context.getColor(R.color.colorTextHint))
            textSize = 14f
            setSingleLine(true)
            setBackgroundResource(R.drawable.bg_search_field)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }
        container.addView(input)

        AlertDialog.Builder(context, R.style.AppTheme_Dialog)
            .setTitle(folderName)
            .setView(container)
            .setPositiveButton(R.string.dialog_confirm) { _, _ ->
                val selected = buttons[group.checkedRadioButtonId] ?: FolderCategory.UNSPECIFIED
                onSave(selected, parseFolderTags(input.text?.toString().orEmpty()))
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }
}
