package com.android.musicplayer.presentation.settings

import android.app.AlertDialog
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.android.musicplayer.R
import com.android.musicplayer.databinding.ActivityUsageLimitsBinding
import com.android.musicplayer.learning.progress.LearningProgressStore
import com.android.musicplayer.usage.ActivityLimit
import com.android.musicplayer.usage.ListeningLanguage
import com.android.musicplayer.usage.UsageActivity
import com.android.musicplayer.usage.UsageLimitController
import com.android.musicplayer.presentation.parent.ParentGate
import com.android.musicplayer.presentation.tv.TvFocusStyler
import com.android.musicplayer.utils.AppPreferences
import com.android.musicplayer.utils.ListeningTimeFormatter
import com.android.musicplayer.utils.ThemeManager
import com.android.musicplayer.utils.TvMode

/** 家长设置：熏听/视频总时长、单次时长、休息与中英文轮换。 */
class UsageLimitActivity : AppCompatActivity() {

    private lateinit var binding: ActivityUsageLimitsBinding
    private var unlocked = false

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applySavedTheme(this)
        val isTv = TvMode.isTelevision(this)
        if (isTv) setTheme(R.style.AppTheme_Tv)
        super.onCreate(savedInstanceState)
        binding = ActivityUsageLimitsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        unlocked = (savedInstanceState?.getBoolean(STATE_UNLOCKED)
            ?: intent.getBooleanExtra(EXTRA_PARENT_UNLOCKED, false)) ||
            ParentGate.isSessionUnlocked()

        setupStatusBar()
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.toolbar.setNavigationOnClickListener { finish() }

        bindIcons()
        bindRows()
        if (isTv) setupTvFocus()

        val locked = AppPreferences.isParentalLockEnabled(this) && !unlocked
        binding.usageScrollContainer.visibility = if (locked) View.GONE else View.VISIBLE
        if (locked) {
            showLockGate { finish() }
        } else {
            refresh()
        }
    }

    private fun setupTvFocus() {
        val rows = listOf(
            binding.rowListenDaily.root,
            binding.rowListenSession.root,
            binding.rowListenRest.root,
            binding.rowVideoDaily.root,
            binding.rowVideoSession.root,
            binding.rowVideoRest.root,
            binding.rowRotationEnglish.root,
            binding.rowRotationChinese.root,
            binding.rowLearningGoal.root,
            binding.rowTimeExchange.root,
            binding.rowResetToday.root
        )
        rows.forEach { TvFocusStyler.install(it, 1.01f) }
        binding.root.post {
            if (!::binding.isInitialized || isFinishing) return@post
            if (!binding.usageScrollContainer.isShown) return@post
            val target = binding.rowListenDaily.root
            if (target.isShown && !target.hasFocus()) {
                if (!target.requestFocus()) target.requestFocusFromTouch()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (!AppPreferences.isParentalLockEnabled(this) || unlocked) refresh()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_UNLOCKED, unlocked)
    }

    private fun setupStatusBar() {
        @Suppress("DEPRECATION")
        window.statusBarColor = getColor(R.color.appBarBackground)
        ViewCompat.setOnApplyWindowInsetsListener(binding.appBar) { view, insets ->
            val statusBarInsets = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            view.setPadding(
                view.paddingLeft,
                statusBarInsets.top,
                view.paddingRight,
                view.paddingBottom
            )
            insets
        }
        val isDarkMode = (resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val controller = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
        controller?.isAppearanceLightStatusBars = !isDarkMode
        ViewCompat.setOnApplyWindowInsetsListener(binding.usageScrollContainer) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            view.setPadding(view.paddingLeft, view.paddingTop, view.paddingRight, bars.bottom)
            insets
        }
    }

    private fun bindIcons() {
        listOf(
            binding.rowListenDaily.rowIcon to R.color.sky,
            binding.rowListenSession.rowIcon to R.color.sky,
            binding.rowListenRest.rowIcon to R.color.lilac,
            binding.rowVideoDaily.rowIcon to R.color.peach,
            binding.rowVideoSession.rowIcon to R.color.peach,
            binding.rowVideoRest.rowIcon to R.color.lilac,
            binding.rowRotationEnglish.rowIcon to R.color.mint,
            binding.rowRotationChinese.rowIcon to R.color.mint,
            binding.rowLearningGoal.rowIcon to R.color.surface_tint_cream,
            binding.rowTimeExchange.rowIcon to R.color.sky,
            binding.rowResetToday.rowIcon to R.color.destructive_container
        ).forEach { (icon, color) ->
            icon.backgroundTintList = android.content.res.ColorStateList.valueOf(getColor(color))
        }
        binding.rowListenDaily.rowIcon.setImageResource(R.drawable.ic_timer_24)
        binding.rowListenSession.rowIcon.setImageResource(R.drawable.ic_timer_24)
        binding.rowListenRest.rowIcon.setImageResource(R.drawable.ic_timer_24)
        binding.rowVideoDaily.rowIcon.setImageResource(R.drawable.ic_play_circle)
        binding.rowVideoSession.rowIcon.setImageResource(R.drawable.ic_play_circle)
        binding.rowVideoRest.rowIcon.setImageResource(R.drawable.ic_timer_24)
        binding.rowRotationEnglish.rowIcon.setImageResource(R.drawable.ic_settings_audio)
        binding.rowRotationChinese.rowIcon.setImageResource(R.drawable.ic_settings_audio)
        binding.rowLearningGoal.rowIcon.setImageResource(R.drawable.ic_star)
        binding.rowTimeExchange.rowIcon.setImageResource(R.drawable.ic_growth_24)
        binding.rowResetToday.rowIcon.setImageResource(R.drawable.ic_settings_clean)

        binding.rowListenDaily.rowTitle.setText(R.string.usage_limits_listening_daily)
        binding.rowListenDaily.rowSummary.setText(R.string.usage_limits_listening_daily_summary)
        binding.rowListenSession.rowTitle.setText(R.string.usage_limits_listening_session)
        binding.rowListenSession.rowSummary.setText(R.string.usage_limits_listening_session_summary)
        binding.rowListenRest.rowTitle.setText(R.string.usage_limits_listening_rest)
        binding.rowListenRest.rowSummary.setText(R.string.usage_limits_listening_rest_summary)

        binding.rowVideoDaily.rowTitle.setText(R.string.usage_limits_video_daily)
        binding.rowVideoDaily.rowSummary.setText(R.string.usage_limits_video_daily_summary)
        binding.rowVideoSession.rowTitle.setText(R.string.usage_limits_video_session)
        binding.rowVideoSession.rowSummary.setText(R.string.usage_limits_video_session_summary)
        binding.rowVideoRest.rowTitle.setText(R.string.usage_limits_video_rest)
        binding.rowVideoRest.rowSummary.setText(R.string.usage_limits_video_rest_summary)

        binding.rowRotationEnglish.rowTitle.setText(R.string.usage_limits_rotation_english)
        binding.rowRotationEnglish.rowSummary.setText(R.string.usage_limits_rotation_english_summary)
        binding.rowLearningGoal.rowTitle.setText(R.string.usage_limits_goal_title)
        binding.rowLearningGoal.rowSummary.setText(R.string.usage_limits_goal_summary)
        binding.rowTimeExchange.rowTitle.setText(R.string.usage_limits_exchange_title)
        binding.rowTimeExchange.rowSummary.setText(R.string.usage_limits_exchange_summary)

        binding.rowRotationChinese.rowTitle.setText(R.string.usage_limits_rotation_chinese)
        binding.rowRotationChinese.rowSummary.setText(R.string.usage_limits_rotation_chinese_summary)

        binding.rowResetToday.rowTitle.setText(R.string.usage_limits_reset_today)
        binding.rowResetToday.rowSummary.setText(R.string.usage_limits_reset_today_summary)
        binding.rowResetToday.rowChevron.visibility = View.GONE
    }

    private fun bindRows() {
        binding.rowListenDaily.root.setOnClickListener {
            pickMinutes(
                R.string.usage_limits_pick_daily,
                DAILY_OPTIONS,
                AppPreferences.getUsageLimitSettings(this).listening.dailyMinutes
            ) { minutes ->
                updateLimit(UsageActivity.LISTENING) { it.copy(dailyMinutes = minutes) }
            }
        }
        binding.rowListenSession.root.setOnClickListener {
            pickMinutes(
                R.string.usage_limits_pick_session,
                SESSION_OPTIONS,
                AppPreferences.getUsageLimitSettings(this).listening.sessionMinutes
            ) { minutes ->
                updateLimit(UsageActivity.LISTENING) { it.copy(sessionMinutes = minutes) }
            }
        }
        binding.rowListenRest.root.setOnClickListener {
            pickMinutes(
                R.string.usage_limits_pick_rest,
                REST_OPTIONS,
                AppPreferences.getUsageLimitSettings(this).listening.restMinutes,
                zeroLabelRes = R.string.usage_limits_value_rest_none
            ) { minutes ->
                updateLimit(UsageActivity.LISTENING) { it.copy(restMinutes = minutes) }
            }
        }
        binding.rowVideoDaily.root.setOnClickListener {
            pickMinutes(
                R.string.usage_limits_pick_daily,
                DAILY_OPTIONS,
                AppPreferences.getUsageLimitSettings(this).video.dailyMinutes
            ) { minutes ->
                updateLimit(UsageActivity.VIDEO) { it.copy(dailyMinutes = minutes) }
            }
        }
        binding.rowVideoSession.root.setOnClickListener {
            pickMinutes(
                R.string.usage_limits_pick_session,
                SESSION_OPTIONS,
                AppPreferences.getUsageLimitSettings(this).video.sessionMinutes
            ) { minutes ->
                updateLimit(UsageActivity.VIDEO) { it.copy(sessionMinutes = minutes) }
            }
        }
        binding.rowVideoRest.root.setOnClickListener {
            pickMinutes(
                R.string.usage_limits_pick_rest,
                REST_OPTIONS,
                AppPreferences.getUsageLimitSettings(this).video.restMinutes,
                zeroLabelRes = R.string.usage_limits_value_rest_none
            ) { minutes ->
                updateLimit(UsageActivity.VIDEO) { it.copy(restMinutes = minutes) }
            }
        }
        binding.rowRotationEnglish.root.setOnClickListener {
            val settings = AppPreferences.getUsageLimitSettings(this)
            pickMinutes(
                R.string.usage_limits_pick_rotation,
                ROTATION_OPTIONS,
                settings.rotationEnglishMinutes
            ) { minutes ->
                val current = AppPreferences.getUsageLimitSettings(this)
                AppPreferences.setLanguageRotation(this, minutes, current.rotationChineseMinutes)
                refresh()
            }
        }
        binding.rowRotationChinese.root.setOnClickListener {
            val settings = AppPreferences.getUsageLimitSettings(this)
            pickMinutes(
                R.string.usage_limits_pick_rotation,
                ROTATION_OPTIONS,
                settings.rotationChineseMinutes
            ) { minutes ->
                val current = AppPreferences.getUsageLimitSettings(this)
                AppPreferences.setLanguageRotation(this, current.rotationEnglishMinutes, minutes)
                refresh()
            }
        }
        binding.rowLearningGoal.root.setOnClickListener {
            pickMinutes(
                R.string.usage_limits_goal_pick,
                GOAL_OPTIONS,
                AppPreferences.getDailyEnglishGoalMinutes(this),
                zeroLabelRes = R.string.usage_limits_value_unlimited
            ) { minutes ->
                AppPreferences.setDailyEnglishGoalMinutes(this, minutes.coerceAtLeast(5))
                LearningProgressStore.refresh(this)
                refresh()
            }
        }
        binding.rowTimeExchange.root.setOnClickListener {
            if (AppPreferences.isEnglishTimeExchangeEnabled(this)) {
                AppPreferences.setEnglishTimeExchangeEnabled(this, false)
                LearningProgressStore.refresh(this)
                refresh()
            } else {
                val dialog = AlertDialog.Builder(this, R.style.AppTheme_Dialog)
                    .setTitle(R.string.usage_limits_exchange_confirm_title)
                    .setMessage(R.string.usage_limits_exchange_confirm_body)
                    .setPositiveButton(R.string.usage_limits_exchange_enable) { _, _ ->
                        AppPreferences.setEnglishTimeExchangeEnabled(this, true)
                        LearningProgressStore.refresh(this)
                        refresh()
                    }
                    .setNegativeButton(R.string.settings_cancel, null)
                    .create()
                dialog.setOnShowListener {
                    if (TvMode.isTelevision(this)) {
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.requestFocus()
                    }
                }
                dialog.show()
            }
        }
        binding.rowResetToday.root.setOnClickListener { confirmResetToday() }
    }

    private fun updateLimit(activity: UsageActivity, transform: (ActivityLimit) -> ActivityLimit) {
        val current = AppPreferences.getUsageLimitSettings(this).limitFor(activity)
        AppPreferences.setActivityLimit(this, activity, transform(current))
        refresh()
    }

    private fun refresh() {
        val settings = AppPreferences.getUsageLimitSettings(this)
        val listenLimit = settings.listening
        val videoLimit = settings.video
        LearningProgressStore.refresh(this)
        val stats = LearningProgressStore.state.value

        binding.usageTodaySummary.text = getString(
            R.string.usage_limits_today_summary_v2,
            ListeningTimeFormatter.format(stats.englishListenMs),
            ListeningTimeFormatter.format(stats.chineseListenMs),
            ListeningTimeFormatter.format(stats.videoStudyMs)
        )

        bindValue(binding.rowListenDaily, listenLimit.dailyMinutes, daily = true)
        bindValue(binding.rowListenSession, listenLimit.sessionMinutes, daily = false)
        bindValue(binding.rowListenRest, listenLimit.restMinutes, rest = true)
        bindValue(binding.rowVideoDaily, videoLimit.dailyMinutes, daily = true)
        bindValue(binding.rowVideoSession, videoLimit.sessionMinutes, daily = false)
        bindValue(binding.rowVideoRest, videoLimit.restMinutes, rest = true)
        bindValue(binding.rowRotationEnglish, settings.rotationEnglishMinutes, rotation = true)
        bindValue(binding.rowRotationChinese, settings.rotationChineseMinutes, rotation = true)
        binding.rowLearningGoal.rowValue.visibility = View.VISIBLE
        binding.rowLearningGoal.rowValue.text = getString(
            R.string.usage_limits_value_minutes,
            AppPreferences.getDailyEnglishGoalMinutes(this)
        )
        binding.rowTimeExchange.rowValue.visibility = View.VISIBLE
        binding.rowTimeExchange.rowValue.text = getString(
            if (AppPreferences.isEnglishTimeExchangeEnabled(this)) {
                R.string.usage_limits_exchange_on
            } else {
                R.string.usage_limits_exchange_off
            }
        )

        binding.usageRotationSummary.text = if (settings.languageRotationEnabled) {
            val phase = UsageLimitController.currentRotationPhase(this)
            val phaseLabel = getString(
                if (phase == ListeningLanguage.CHINESE) R.string.usage_limits_language_chinese
                else R.string.usage_limits_language_english
            )
            getString(
                R.string.usage_limits_rotation_summary,
                UsageLimitController.formatMinutes(settings.rotationEnglishMinutes),
                UsageLimitController.formatMinutes(settings.rotationChineseMinutes)
            ) + " · " + getString(R.string.usage_limits_rotation_now, phaseLabel)
        } else {
            getString(R.string.usage_limits_rotation_summary_off)
        }
    }

    private fun bindValue(
        row: com.android.musicplayer.databinding.ViewSettingsRowBinding,
        minutes: Int,
        daily: Boolean = false,
        rest: Boolean = false,
        rotation: Boolean = false
    ) {
        row.rowValue.visibility = View.VISIBLE
        row.rowValue.text = when {
            rest && minutes <= 0 -> getString(R.string.usage_limits_value_rest_none)
            minutes <= 0 -> getString(R.string.usage_limits_value_unlimited)
            else -> getString(R.string.usage_limits_value_minutes, minutes)
        }
    }

    private fun pickMinutes(
        titleRes: Int,
        options: IntArray,
        selectedValue: Int,
        zeroLabelRes: Int = R.string.usage_limits_value_unlimited,
        onSelected: (Int) -> Unit
    ) {
        val values = options.toMutableList()
        val selected = values.indexOf(selectedValue).let { if (it < 0) -1 else it }
        val labels = options.map { minutes ->
            if (minutes <= 0) getString(zeroLabelRes)
            else getString(R.string.usage_limits_value_minutes, minutes)
        }.toTypedArray()
        val dialog = AlertDialog.Builder(this, R.style.AppTheme_TimerDialog)
            .setTitle(titleRes)
            .setSingleChoiceItems(labels, selected) { dialog, which ->
                onSelected(options[which])
                dialog.dismiss()
            }
            .setNegativeButton(R.string.settings_cancel, null)
            .show()
        if (TvMode.isTelevision(this)) {
            dialog.window?.decorView?.post {
                dialog.listView?.let { list ->
                    if (!list.hasFocus()) list.requestFocus()
                }
            }
        }
    }

    private fun confirmResetToday() {
        AlertDialog.Builder(this, R.style.AppTheme_Dialog)
            .setTitle(R.string.usage_limits_reset_confirm_title)
            .setMessage(R.string.usage_limits_reset_confirm_message)
            .setPositiveButton(R.string.usage_limits_reset_confirm) { _, _ ->
                UsageLimitController.resetToday(this)
                refresh()
                Toast.makeText(this, R.string.usage_limits_reset_done, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.settings_cancel, null)
            .show()
    }

    private fun showLockGate(onCancel: () -> Unit) {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = getString(R.string.parental_lock_hint)
        }
        val dialog = AlertDialog.Builder(this, R.style.AppTheme_Dialog)
            .setTitle(R.string.parental_lock_title)
            .setMessage(R.string.usage_limits_parent_locked_body)
            .setView(wrap(input))
            .setPositiveButton(R.string.parental_lock_ok, null)
            .setNegativeButton(R.string.settings_cancel, null)
            .setOnCancelListener { onCancel() }
            .create()
        dialog.show()
        if (TvMode.isTelevision(this)) {
            dialog.window?.decorView?.post { if (input.isShown) input.requestFocus() }
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val pin = input.text.toString()
            if (AppPreferences.verifyPin(this, pin)) {
                unlocked = true
                ParentGate.markUnlocked()
                dialog.dismiss()
                binding.usageScrollContainer.visibility = View.VISIBLE
                refresh()
            } else {
                val remaining = AppPreferences.remainingPinAttempts(this)
                input.error = getString(R.string.parental_lock_wrong, remaining)
                if (remaining <= 0) {
                    dialog.dismiss()
                    onCancel()
                }
            }
        }
    }

    private fun wrap(view: View): View {
        val container = FrameLayout(this)
        val padding = (24 * resources.displayMetrics.density).toInt()
        container.setPadding(padding, padding / 2, padding, 0)
        container.addView(view)
        return container
    }

    companion object {
        const val EXTRA_PARENT_UNLOCKED = "extra_parent_unlocked"
        private const val STATE_UNLOCKED = "state_unlocked"
        private val DAILY_OPTIONS = intArrayOf(0, 15, 30, 45, 60, 90, 120, 180)
        private val SESSION_OPTIONS = intArrayOf(0, 10, 15, 20, 30, 45, 60, 90)
        private val GOAL_OPTIONS = intArrayOf(10, 15, 20, 30, 45, 60)
        private val REST_OPTIONS = intArrayOf(0, 5, 10, 15, 20, 30, 45, 60)
        private val ROTATION_OPTIONS = intArrayOf(0, 5, 10, 15, 20, 30, 45, 60)
    }
}
