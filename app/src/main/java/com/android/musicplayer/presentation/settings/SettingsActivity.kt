package com.android.musicplayer.presentation.settings

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.android.musicplayer.R
import com.android.musicplayer.data.model.MusicFolder
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.databinding.ActivitySettingsBinding
import com.android.musicplayer.databinding.DialogScanProgressBinding
import com.android.musicplayer.domain.repository.FolderRepository
import com.android.musicplayer.domain.repository.ListeningStatsRepository
import com.android.musicplayer.domain.repository.PlaylistRepository
import com.android.musicplayer.domain.usecase.SaveSongDataUseCase
import com.android.musicplayer.presentation.parent.ParentGate
import com.android.musicplayer.presentation.stats.ListeningHistoryActivity
import com.android.musicplayer.presentation.tv.TvFocusStyler
import com.android.musicplayer.utils.AppPreferences
import com.android.musicplayer.utils.BackgroundMusicScanner
import com.android.musicplayer.utils.ListeningTimeFormatter
import com.android.musicplayer.utils.ThemeManager
import com.android.musicplayer.utils.TvMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.inject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * 家长设置。页面只保留真实可用的能力：曲库来源、同步、定时关闭、家长锁、播放行为、外观、维护。
 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private val folderRepository: FolderRepository by inject()
    private val playlistRepository: PlaylistRepository by inject()
    private val listeningStatsRepository: ListeningStatsRepository by inject()
    private val saveSongDataUseCase: SaveSongDataUseCase by inject()

    private var folders: List<MusicFolder> = emptyList()
    private var backgroundScanner: BackgroundMusicScanner? = null
    private var progressDialog: AlertDialog? = null
    private var progressBinding: DialogScanProgressBinding? = null
    private var isSyncing = false
    private var unlocked = false
    private var pendingSyncAfterPermission = false

    private val openFolderManager = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { refreshLibraryState() }

    private val requestAudioPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            if (pendingSyncAfterPermission) {
                pendingSyncAfterPermission = false
                startSync()
            }
        } else {
            Toast.makeText(this, R.string.folder_manage_permission_needed, Toast.LENGTH_LONG).show()
        }
        refreshLibraryState()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applySavedTheme(this)
        val isTv = TvMode.isTelevision(this)
        if (isTv) setTheme(R.style.AppTheme_Tv)
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        unlocked = savedInstanceState?.getBoolean(STATE_UNLOCKED)
            ?: ParentGate.isSessionUnlocked()

        setupStatusBar()
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        bindRows()
        updateThemeToggle()

        binding.lockIllustration.clipToOutline = true
        binding.lockedUnlockButton.setOnClickListener { showLockGate { finish() } }
        applyLockedState()
        if (isTv) setupTvFocus()

        if (AppPreferences.isParentalLockEnabled(this) && !unlocked) {
            showLockGate { finish() }
        } else {
            refreshLibraryState()
        }
    }

    private fun setupTvFocus() {
        val rows = listOf(
            binding.rowFolders.root,
            binding.rowSync.root,
            binding.rowSleep.root,
            binding.rowListening.root,
            binding.rowParentalLock.root,
            binding.rowNoisyPause.root,
            binding.rowResumePosition.root,
            binding.rowVideoPlayback.root,
            binding.rowUsageLimits.root,
            binding.rowPrune.root,
            binding.rowAbout.root
        )
        rows.forEach { TvFocusStyler.install(it, 1.01f) }
        listOf(
            binding.rowParentalLock.rowSwitch,
            binding.rowNoisyPause.rowSwitch,
            binding.rowResumePosition.rowSwitch,
            binding.rowVideoPlayback.rowSwitch
        ).forEach {
            it.isFocusable = false
            it.isFocusableInTouchMode = false
        }
        listOf(
            binding.statusGrant,
            binding.themeOptionLight,
            binding.themeOptionDark,
            binding.themeOptionSystem,
            binding.lockedUnlockButton
        ).forEach { TvFocusStyler.install(it, TvFocusStyler.BUTTON_FOCUS_SCALE) }
        binding.root.post {
            if (!::binding.isInitialized || isFinishing) return@post
            val target = if (binding.settingsLockedState.isShown) {
                binding.lockedUnlockButton
            } else {
                binding.rowFolders.root
            }
            if (target.isShown && !target.hasFocus()) {
                if (!target.requestFocus()) target.requestFocusFromTouch()
            }
        }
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
            view.setPadding(view.paddingLeft, statusBarInsets.top, view.paddingRight, view.paddingBottom)
            insets
        }
        val isDarkMode = (resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val controller = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
        controller?.isAppearanceLightStatusBars = !isDarkMode

        ViewCompat.setOnApplyWindowInsetsListener(binding.settingsScrollContainer) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            view.setPadding(view.paddingLeft, view.paddingTop, view.paddingRight, bars.bottom)
            insets
        }
    }

    // =====================================================================
    // 行绑定
    // =====================================================================

    private fun bindRows() {
        listOf(
            binding.rowFolders.rowIcon to R.color.peach,
            binding.rowSync.rowIcon to R.color.mint,
            binding.rowSleep.rowIcon to R.color.lilac,
            binding.rowListening.rowIcon to R.color.sky,
            binding.rowParentalLock.rowIcon to R.color.surface_tint_cream,
            binding.rowNoisyPause.rowIcon to R.color.peach,
            binding.rowResumePosition.rowIcon to R.color.mint,
            binding.rowVideoPlayback.rowIcon to R.color.sky,
            binding.rowUsageLimits.rowIcon to R.color.lilac,
            binding.rowPrune.rowIcon to R.color.destructive_container,
            binding.rowAbout.rowIcon to R.color.sky
        ).forEach { (icon, color) ->
            icon.backgroundTintList = android.content.res.ColorStateList.valueOf(getColor(color))
        }
        binding.rowFolders.rowIcon.setImageResource(R.drawable.ic_settings_library)
        binding.rowFolders.rowTitle.setText(R.string.settings_folders)
        binding.rowFolders.root.setOnClickListener {
            openFolderManager.launch(Intent(this, FolderManageActivity::class.java))
        }

        binding.rowSync.rowIcon.setImageResource(R.drawable.ic_settings_refresh)
        binding.rowSync.rowTitle.setText(R.string.settings_sync_library)
        binding.rowSync.rowChevron.visibility = android.view.View.GONE
        binding.rowSync.root.setOnClickListener { startSync() }

        binding.rowSleep.rowIcon.setImageResource(R.drawable.ic_timer_24)
        binding.rowSleep.rowTitle.setText(R.string.settings_sleep_timer)
        binding.rowSleep.root.setOnClickListener { showSleepTimerPicker() }

        binding.rowListening.rowIcon.setImageResource(R.drawable.ic_growth_24)
        binding.rowListening.rowTitle.setText(R.string.settings_total_listening)
        binding.rowListening.rowSummary.setText(R.string.settings_total_listening_summary)
        binding.rowListening.root.setOnClickListener {
            startActivity(Intent(this, ListeningHistoryActivity::class.java))
        }

        binding.rowParentalLock.rowIcon.setImageResource(R.drawable.ic_settings_lock)
        binding.rowParentalLock.rowTitle.setText(R.string.settings_parental_lock)
        binding.rowParentalLock.rowSwitch.isChecked = AppPreferences.isParentalLockEnabled(this)
        binding.rowParentalLock.root.setOnClickListener {
            binding.rowParentalLock.rowSwitch.performClick()
        }
        binding.rowParentalLock.rowSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked) {
                promptSetPin()
            } else {
                promptDisableLock()
            }
        }
        updateParentalLockSummary()

        binding.rowNoisyPause.rowIcon.setImageResource(R.drawable.ic_settings_audio)
        binding.rowNoisyPause.rowTitle.setText(R.string.settings_noisy_pause)
        binding.rowNoisyPause.rowSummary.setText(R.string.settings_noisy_pause_summary)
        binding.rowNoisyPause.rowSwitch.isChecked = AppPreferences.isNoisyPauseEnabled(this)
        binding.rowNoisyPause.root.setOnClickListener {
            binding.rowNoisyPause.rowSwitch.performClick()
        }
        binding.rowNoisyPause.rowSwitch.setOnCheckedChangeListener { _, isChecked ->
            AppPreferences.setNoisyPauseEnabled(this, isChecked)
        }

        binding.rowResumePosition.rowIcon.setImageResource(R.drawable.ic_settings_resume)
        binding.rowResumePosition.rowTitle.setText(R.string.settings_resume_position)
        binding.rowResumePosition.rowSummary.setText(R.string.settings_resume_position_summary)
        binding.rowResumePosition.rowSwitch.isChecked = AppPreferences.isResumePositionEnabled(this)
        binding.rowResumePosition.root.setOnClickListener {
            binding.rowResumePosition.rowSwitch.performClick()
        }
        binding.rowResumePosition.rowSwitch.setOnCheckedChangeListener { _, isChecked ->
            AppPreferences.setResumePositionEnabled(this, isChecked)
        }

        binding.rowVideoPlayback.rowIcon.setImageResource(R.drawable.ic_play_circle)
        binding.rowVideoPlayback.rowTitle.setText(R.string.settings_video_playback)
        binding.rowVideoPlayback.rowSwitch.isChecked = AppPreferences.isVideoPlaybackAllowed(this)
        updateVideoPlaybackSummary()
        binding.rowVideoPlayback.root.setOnClickListener {
            binding.rowVideoPlayback.rowSwitch.performClick()
        }
        binding.rowVideoPlayback.rowSwitch.setOnCheckedChangeListener { _, isChecked ->
            AppPreferences.setVideoPlaybackAllowed(this, isChecked)
            updateVideoPlaybackSummary()
        }

        binding.rowUsageLimits.rowIcon.setImageResource(R.drawable.ic_timer_24)
        binding.rowUsageLimits.rowTitle.setText(R.string.settings_usage_limits)
        updateUsageLimitsSummary()
        binding.rowUsageLimits.root.setOnClickListener {
            startActivity(
                Intent(this, UsageLimitActivity::class.java)
                    .putExtra(UsageLimitActivity.EXTRA_PARENT_UNLOCKED, unlocked)
            )
        }

        binding.rowPrune.rowIcon.setImageResource(R.drawable.ic_settings_clean)
        binding.rowPrune.rowTitle.setText(R.string.settings_prune_invalid)
        binding.rowPrune.rowSummary.setText(R.string.settings_prune_invalid_summary)
        binding.rowPrune.rowChevron.visibility = android.view.View.GONE
        binding.rowPrune.root.setOnClickListener { confirmPrune() }

        binding.rowAbout.rowIcon.setImageResource(R.drawable.ic_settings_info)
        binding.rowAbout.rowTitle.setText(R.string.settings_about)
        binding.rowAbout.rowSummary.setText(R.string.settings_about_summary)
        binding.rowAbout.rowChevron.visibility = android.view.View.GONE
        binding.rowAbout.root.setOnClickListener { showAboutDialog() }

        binding.statusGrant.setOnClickListener { requestPermissionForSync() }

        val version = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrNull() ?: ""
        binding.versionFooter.text = getString(R.string.settings_about_version, version)
    }

    /** 加锁时彻底隐藏设置内容，避免密码框背后露出可读信息。 */
    private fun applyLockedState() {
        val locked = AppPreferences.isParentalLockEnabled(this) && !unlocked
        binding.settingsScrollContainer.visibility = if (locked) android.view.View.GONE else android.view.View.VISIBLE
        binding.settingsLockedState.visibility = if (locked) android.view.View.VISIBLE else android.view.View.GONE
    }

    private fun updateThemeToggle() {
        val checked = when (ThemeManager.getThemeMode(this)) {
            ThemeManager.ThemeMode.LIGHT -> R.id.theme_option_light
            ThemeManager.ThemeMode.DARK -> R.id.theme_option_dark
            ThemeManager.ThemeMode.FOLLOW_SYSTEM -> R.id.theme_option_system
        }
        binding.themeToggle.check(checked)
        binding.themeToggle.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val mode = when (checkedId) {
                R.id.theme_option_light -> ThemeManager.ThemeMode.LIGHT
                R.id.theme_option_dark -> ThemeManager.ThemeMode.DARK
                else -> ThemeManager.ThemeMode.FOLLOW_SYSTEM
            }
            if (ThemeManager.getThemeMode(this) != mode) {
                ThemeManager.setThemeMode(this, mode)
            }
        }
    }

    private fun updateVideoPlaybackSummary() {
        binding.rowVideoPlayback.rowSummary.setText(
            if (AppPreferences.isVideoPlaybackAllowed(this)) {
                R.string.settings_video_playback_summary_on
            } else {
                R.string.settings_video_playback_summary_off
            }
        )
    }

    private fun updateUsageLimitsSummary() {
        val settings = AppPreferences.getUsageLimitSettings(this)
        val anyLimit = settings.listening.dailyMinutes > 0 ||
            settings.listening.sessionMinutes > 0 ||
            settings.video.dailyMinutes > 0 ||
            settings.video.sessionMinutes > 0 ||
            settings.languageRotationEnabled
        binding.rowUsageLimits.rowSummary.setText(
            if (anyLimit) R.string.settings_usage_limits_summary
            else R.string.settings_usage_limits_summary_unlimited
        )
    }

    override fun onResume() {
        super.onResume()
        if (::binding.isInitialized) {
            updateVideoPlaybackSummary()
            updateUsageLimitsSummary()
        }
    }

    private fun updateParentalLockSummary() {
        val enabled = AppPreferences.isParentalLockEnabled(this)
        binding.rowParentalLock.rowSummary.setText(
            if (enabled) R.string.settings_parental_lock_summary_on
            else R.string.settings_parental_lock_summary_off
        )
    }

    // =====================================================================
    // 曲库状态
    // =====================================================================

    private fun refreshLibraryState() {
        lifecycleScope.launch {
            folders = runCatching { folderRepository.getAllFolders() }.getOrDefault(emptyList())
            val songs = runCatching { playlistRepository.getSongs() }.getOrDefault(emptyList())
            val totalMillis = runCatching { listeningStatsRepository.getTotalListeningMillis() }
                .getOrDefault(0L)

            renderLibraryState(folders, songs.size, totalMillis)
        }
    }

    private fun renderLibraryState(folders: List<MusicFolder>, songCount: Int, totalMillis: Long) {
        val hasPermission = isStoragePermissionGranted()

        binding.statusSummary.text = if (folders.isEmpty()) {
            getString(R.string.settings_status_no_folder)
        } else {
            getString(R.string.settings_status_summary, songCount, folders.size)
        }

        val lastScan = AppPreferences.getLastScanAt(this)
        binding.statusScan.text = if (lastScan <= 0L) {
            getString(R.string.settings_status_scan_never)
        } else {
            getString(R.string.settings_status_scan_time, formatScanTime(lastScan))
        }
        binding.statusGrant.visibility = if (hasPermission) {
            android.view.View.GONE
        } else {
            android.view.View.VISIBLE
        }
        if (!hasPermission) {
            binding.statusScan.text = getString(R.string.settings_status_no_permission)
        }

        binding.rowFolders.rowSummary.setText(
            if (folders.isEmpty()) getString(R.string.settings_folders_summary_empty)
            else getString(R.string.settings_folders_summary, folders.size)
        )
        binding.rowFolders.rowValue.text = getString(R.string.settings_folders_value, folders.size)
        binding.rowFolders.rowValue.visibility = android.view.View.VISIBLE

        binding.rowSync.rowSummary.setText(R.string.settings_sync_library_summary)
        binding.rowSync.rowChevron.visibility = android.view.View.GONE

        if (totalMillis <= 0L) {
            binding.rowListening.rowValue.visibility = android.view.View.GONE
        } else {
            binding.rowListening.rowValue.text = ListeningTimeFormatter.format(totalMillis)
            binding.rowListening.rowValue.visibility = android.view.View.VISIBLE
        }

        updateSleepTimerRow()
    }

    private fun formatScanTime(timestamp: Long): String {
        val now = System.currentTimeMillis()
        val diff = now - timestamp
        val sameDay = SimpleDateFormat("yyyyMMdd", Locale.getDefault())
            .format(Date(timestamp)) == SimpleDateFormat("yyyyMMdd", Locale.getDefault()).format(Date(now))
        return if (sameDay) {
            SimpleDateFormat("今天 HH:mm", Locale.getDefault()).format(Date(timestamp))
        } else {
            SimpleDateFormat("M月d日 HH:mm", Locale.getDefault()).format(Date(timestamp))
        }
    }

    private fun updateSleepTimerRow() {
        val minutes = AppPreferences.getSleepRemainingMinutes(this)
        binding.rowSleep.rowValue.text = if (minutes <= 0) {
            getString(R.string.settings_sleep_timer_off)
        } else {
            getString(R.string.settings_sleep_timer_option, minutes)
        }
        binding.rowSleep.rowValue.visibility = android.view.View.VISIBLE
        binding.rowSleep.rowSummary.setText(
            if (minutes <= 0) getString(R.string.settings_sleep_timer_summary_off)
            else getString(R.string.settings_sleep_timer_summary_on, minutes)
        )
    }

    private fun showSleepTimerPicker() {
        val options = intArrayOf(0, 15, 30, 45, 60)
        val labels = options.map {
            if (it == 0) getString(R.string.settings_sleep_timer_option_off)
            else getString(R.string.settings_sleep_timer_option, it)
        }.toTypedArray()
        // Between presets the settings row shows the remaining time. Leave all choices unchecked.
        val selected = options.indexOf(AppPreferences.getSleepRemainingMinutes(this))

        AlertDialog.Builder(this, R.style.AppTheme_TimerDialog)
            .setTitle(R.string.settings_sleep_timer_pick)
            .setSingleChoiceItems(labels, selected) { dialog, which ->
                val minutes = options[which]
                val deadline = if (minutes == 0) 0L else System.currentTimeMillis() + minutes * 60_000L
                AppPreferences.setSleepDeadline(this, deadline)
                com.android.musicplayer.playback.SleepTimerController.sync(this)
                updateSleepTimerRow()
                dialog.dismiss()
            }
            .setNegativeButton(R.string.settings_cancel, null)
            .show()
    }

    private fun showAboutDialog() {
        val version = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrNull() ?: ""
        AlertDialog.Builder(this, R.style.AppTheme_Dialog)
            .setTitle(R.string.settings_about)
            .setMessage(getString(R.string.settings_about_message) + "\n\n" +
                getString(R.string.settings_about_version, version))
            .setPositiveButton(R.string.settings_about_close, null)
            .show()
    }

    // =====================================================================
    // 同步曲库
    // =====================================================================

    private fun isStoragePermissionGranted(): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        return ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestPermissionForSync() {
        pendingSyncAfterPermission = !isSyncing && folders.isNotEmpty()
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        requestAudioPermission.launch(permission)
    }

    private fun startSync() {
        if (isSyncing) return
        if (!isStoragePermissionGranted()) {
            requestPermissionForSync()
            return
        }
        lifecycleScope.launch {
            val currentFolders = runCatching { folderRepository.getAllFolders() }
                .getOrDefault(emptyList())
            if (currentFolders.isEmpty()) {
                Toast.makeText(this@SettingsActivity, R.string.settings_sync_no_folder, Toast.LENGTH_SHORT).show()
                return@launch
            }

            // 先取到现有曲库，避免扫描回调与读取竞态导致重复入库
            val existingPaths = runCatching { playlistRepository.getSongs().map { it.path }.toMutableSet() }
                .getOrDefault(mutableSetOf())

            isSyncing = true
            binding.rowSync.rowSummary.setText(R.string.settings_sync_library_running)
            showProgressDialog(getString(R.string.settings_scan_all_progress_initial))

            val addedCount = AtomicInteger(0)
            val scanner = BackgroundMusicScanner(
                contentResolver = contentResolver,
                onProgressUpdate = { current, total, currentFolder, currentSong ->
                    updateScanProgress(current, total, currentFolder, currentSong)
                },
                onComplete = {
                    lifecycleScope.launch {
                        finishSync(addedCount.get())
                    }
                },
                onError = { error ->
                    dismissProgressDialog()
                    isSyncing = false
                    Toast.makeText(
                        this@SettingsActivity,
                        getString(R.string.settings_sync_failed, error.message ?: ""),
                        Toast.LENGTH_LONG
                    ).show()
                    refreshLibraryState()
                }
            )
            backgroundScanner = scanner
            scanner.startScan(currentFolders) { song ->
                lifecycleScope.launch(Dispatchers.IO) {
                    synchronized(existingPaths) {
                        if (song.path in existingPaths) return@launch
                    }
                    val result = runCatching { saveSongDataUseCase.saveSongItem(song) }.getOrDefault(0L)
                    if (result > 0) {
                        synchronized(existingPaths) { existingPaths.add(song.path) }
                        addedCount.incrementAndGet()
                    }
                }
            }
        }
    }

    private suspend fun finishSync(addedSongs: Int) {
        dismissProgressDialog()
        isSyncing = false
        backgroundScanner = null
        AppPreferences.markScanFinished(this, addedSongs)
        recountFolders()
        sendBroadcast(Intent(BROADCAST_REFRESH))
        refreshLibraryState()
        Toast.makeText(
            this,
            if (addedSongs > 0) getString(R.string.settings_sync_finished, addedSongs)
            else getString(R.string.settings_sync_nothing_new),
            Toast.LENGTH_SHORT
        ).show()
    }

    /** 用真实曲库数量回填每个文件夹的 songCount（旧实现会累加，导致数字翻倍）。 */
    private suspend fun recountFolders() = withContext(Dispatchers.IO) {
        val songs = runCatching { playlistRepository.getSongs() }.getOrDefault(emptyList())
        runCatching { folderRepository.getAllFolders() }.getOrDefault(emptyList()).forEach { folder ->
            val count = songs.count { it.path.startsWith(folder.path.trimEnd('/') + "/") }
            if (count != folder.songCount) {
                folderRepository.insertFolder(folder.copy(songCount = count))
            }
        }
    }

    // =====================================================================
    // 清理失效条目
    // =====================================================================

    private fun confirmPrune() {
        AlertDialog.Builder(this, R.style.AppTheme_Dialog)
            .setTitle(R.string.settings_prune_confirm_title)
            .setMessage(R.string.settings_prune_confirm_message)
            .setPositiveButton(R.string.settings_prune_confirm) { _, _ -> pruneInvalidEntries() }
            .setNegativeButton(R.string.settings_cancel, null)
            .show()
    }

    private fun pruneInvalidEntries() {
        lifecycleScope.launch {
            val songs = runCatching { playlistRepository.getSongs() }.getOrDefault(emptyList())
            val missing = withContext(Dispatchers.IO) {
                songs.filter { it.path.isNotBlank() && !File(it.path).exists() }
            }
            missing.forEach { song ->
                runCatching { playlistRepository.delete(song) }
            }
            if (missing.isNotEmpty()) {
                recountFolders()
                sendBroadcast(Intent(BROADCAST_REFRESH))
            }
            Toast.makeText(
                this@SettingsActivity,
                if (missing.isEmpty()) getString(R.string.settings_prune_none)
                else getString(R.string.settings_prune_done, missing.size),
                Toast.LENGTH_SHORT
            ).show()
            refreshLibraryState()
        }
    }

    // =====================================================================
    // 扫描进度
    // =====================================================================

    private fun showProgressDialog(message: String) {
        if (progressDialog?.isShowing == true) {
            progressBinding?.scanProgressTitle?.text = message
            return
        }
        val scanBinding = DialogScanProgressBinding.inflate(layoutInflater)
        progressBinding = scanBinding
        scanBinding.scanProgressTitle.text = message
        scanBinding.scanProgressMessage.text = ""
        scanBinding.scanProgressBar.max = 100
        scanBinding.scanProgressBar.progress = 0
        scanBinding.scanProgressPercent.text = "0%"

        scanBinding.scanProgressPauseResume.setOnClickListener {
            val scanner = backgroundScanner ?: return@setOnClickListener
            if (scanner.isPaused()) {
                scanner.resume()
                scanBinding.scanProgressPauseResume.setText(R.string.scan_pause)
            } else {
                scanner.pause()
                scanBinding.scanProgressPauseResume.setText(R.string.scan_resume)
            }
        }
        scanBinding.scanProgressCancel.setOnClickListener {
            backgroundScanner?.cancel()
            backgroundScanner = null
            isSyncing = false
            dismissProgressDialog()
            refreshLibraryState()
        }

        progressDialog = AlertDialog.Builder(this, R.style.AppTheme_Dialog)
            .setView(scanBinding.root)
            .setCancelable(false)
            .create()
        progressDialog?.show()
    }

    private fun updateScanProgress(current: Int, total: Int, folder: String?, song: String?) {
        val scanBinding = progressBinding ?: return
        val percent = if (total > 0) (current * 100 / total).coerceIn(0, 100) else 0
        scanBinding.scanProgressBar.max = 100
        scanBinding.scanProgressBar.progress = percent
        scanBinding.scanProgressPercent.text = getString(R.string.scan_progress_percent, percent)
        val message = buildString {
            if (!folder.isNullOrBlank()) append(folder)
            if (!song.isNullOrBlank()) {
                if (isNotEmpty()) append(" · ")
                append(song)
            }
            if (isEmpty()) append(getString(R.string.scan_progress_format, current, total))
        }
        scanBinding.scanProgressMessage.text = message
    }

    private fun dismissProgressDialog() {
        if (progressDialog?.isShowing == true) {
            progressDialog?.dismiss()
        }
        progressDialog = null
        progressBinding = null
    }

    // =====================================================================
    // 家长锁
    // =====================================================================

    private fun showLockGate(onCancel: () -> Unit) {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = getString(R.string.parental_lock_hint)
        }
        val dialog = AlertDialog.Builder(this, R.style.AppTheme_Dialog)
            .setTitle(R.string.parental_lock_title)
            .setMessage(R.string.parental_lock_message)
            .setView(wrapInDialogPadding(input))
            .setPositiveButton(R.string.parental_lock_ok, null)
            .setNegativeButton(R.string.parental_lock_forgot, null)
            .setOnCancelListener { onCancel() }
            .create()
        dialog.show()
        if (TvMode.isTelevision(this)) {
            dialog.window?.decorView?.post {
                if (input.isShown) input.requestFocus()
            }
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val pin = input.text.toString()
            if (AppPreferences.verifyPin(this, pin)) {
                unlocked = true
                ParentGate.markUnlocked()
                dialog.dismiss()
                applyLockedState()
                refreshLibraryState()
            } else {
                input.setText("")
                Toast.makeText(
                    this,
                    getString(R.string.parental_lock_wrong, AppPreferences.remainingPinAttempts(this)),
                    Toast.LENGTH_SHORT
                ).show()
                if (AppPreferences.remainingPinAttempts(this) <= 0) {
                    dialog.dismiss()
                    showForgotPinDialog(onCancel)
                }
            }
        }
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
            dialog.dismiss()
            showForgotPinDialog(onCancel)
        }
    }

    private fun showForgotPinDialog(onCancel: () -> Unit) {
        // 只有连续输错达到上限才允许清除家长锁，否则孩子点一下"忘记密码"就能绕过。
        if (!AppPreferences.canResetPin(this)) {
            AlertDialog.Builder(this, R.style.AppTheme_Dialog)
                .setTitle(R.string.parental_lock_reset_title)
                .setMessage(
                    getString(
                        R.string.parental_lock_reset_locked_message,
                        AppPreferences.remainingPinAttempts(this)
                    )
                )
                .setPositiveButton(R.string.settings_about_close) { _, _ -> }
                .show()
            return
        }
        AlertDialog.Builder(this, R.style.AppTheme_Dialog)
            .setTitle(R.string.parental_lock_reset_title)
            .setMessage(R.string.parental_lock_reset_message)
            .setPositiveButton(R.string.parental_lock_reset_confirm) { _, _ ->
                AppPreferences.clearParentalLock(this)
                unlocked = true
                updateParentalLockSummary()
                binding.rowParentalLock.rowSwitch.isChecked = false
                applyLockedState()
                Toast.makeText(this, R.string.parental_lock_reset_done, Toast.LENGTH_SHORT).show()
                refreshLibraryState()
            }
            .setNegativeButton(R.string.settings_cancel) { _, _ -> onCancel() }
            .setOnCancelListener { onCancel() }
            .show()
    }

    private fun promptSetPin() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = getString(R.string.parental_lock_hint)
        }
        AlertDialog.Builder(this, R.style.AppTheme_Dialog)
            .setTitle(R.string.parental_lock_set_title)
            .setMessage(R.string.parental_lock_set_message)
            .setView(wrapInDialogPadding(input))
            .setPositiveButton(R.string.parental_lock_ok) { _, _ ->
                val pin = input.text.toString()
                when {
                    pin.length < 4 -> {
                        rejectPin(R.string.parental_lock_too_short)
                    }
                    else -> confirmPin(pin)
                }
            }
            .setNegativeButton(R.string.settings_cancel) { _, _ ->
                binding.rowParentalLock.rowSwitch.isChecked = false
            }
            .setOnCancelListener {
                binding.rowParentalLock.rowSwitch.isChecked = false
            }
            .show()
    }

    private fun confirmPin(firstPin: String) {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = getString(R.string.parental_lock_hint)
        }
        AlertDialog.Builder(this, R.style.AppTheme_Dialog)
            .setTitle(R.string.parental_lock_confirm_title)
            .setMessage(R.string.parental_lock_confirm_message)
            .setView(wrapInDialogPadding(input))
            .setPositiveButton(R.string.parental_lock_ok) { _, _ ->
                val secondPin = input.text.toString()
                if (secondPin == firstPin) {
                    AppPreferences.setParentalLock(this, firstPin)
                    unlocked = true
                    updateParentalLockSummary()
                    Toast.makeText(this, R.string.settings_parental_lock_on_toast, Toast.LENGTH_SHORT).show()
                } else {
                    binding.rowParentalLock.rowSwitch.isChecked = false
                    rejectPin(R.string.parental_lock_mismatch)
                }
            }
            .setNegativeButton(R.string.settings_cancel) { _, _ ->
                binding.rowParentalLock.rowSwitch.isChecked = false
            }
            .setOnCancelListener {
                binding.rowParentalLock.rowSwitch.isChecked = false
            }
            .show()
    }

    private fun rejectPin(messageRes: Int) {
        Toast.makeText(this, messageRes, Toast.LENGTH_SHORT).show()
        binding.rowParentalLock.rowSwitch.isChecked = AppPreferences.isParentalLockEnabled(this)
    }

    private fun promptDisableLock() {
        if (!AppPreferences.isParentalLockEnabled(this)) return
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = getString(R.string.parental_lock_hint)
        }
        AlertDialog.Builder(this, R.style.AppTheme_Dialog)
            .setTitle(R.string.settings_parental_lock)
            .setMessage(R.string.parental_lock_verify_to_disable)
            .setView(wrapInDialogPadding(input))
            .setPositiveButton(R.string.parental_lock_ok) { _, _ ->
                if (AppPreferences.verifyPin(this, input.text.toString())) {
                    AppPreferences.clearParentalLock(this)
                    updateParentalLockSummary()
                    Toast.makeText(this, R.string.settings_parental_lock_off_toast, Toast.LENGTH_SHORT).show()
                } else {
                    binding.rowParentalLock.rowSwitch.isChecked = true
                    Toast.makeText(this, R.string.parental_lock_mismatch, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(R.string.settings_cancel) { _, _ ->
                binding.rowParentalLock.rowSwitch.isChecked = true
            }
            .setOnCancelListener {
                binding.rowParentalLock.rowSwitch.isChecked = true
            }
            .show()
    }

    private fun wrapInDialogPadding(view: android.view.View): FrameLayout {
        val container = FrameLayout(this)
        val padding = (resources.displayMetrics.density * 24).toInt()
        container.setPadding(padding, padding / 2, padding, 0)
        container.addView(view)
        return container
    }

    override fun onSupportNavigateUp(): Boolean {
        @Suppress("DEPRECATION")
        onBackPressed()
        return true
    }

    override fun onDestroy() {
        super.onDestroy()
        backgroundScanner?.release()
        backgroundScanner = null
        dismissProgressDialog()
    }

    companion object {
        private const val STATE_UNLOCKED = "settings_unlocked"
        const val BROADCAST_REFRESH = "com.android.musicplayer.REFRESH_DATA"
    }
}
