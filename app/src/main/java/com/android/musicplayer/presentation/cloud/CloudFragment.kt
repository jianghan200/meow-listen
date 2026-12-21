package com.android.musicplayer.presentation.cloud

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.android.musicplayer.R
import com.android.musicplayer.data.model.CloudAccountState
import com.android.musicplayer.data.model.CloudDownload
import com.android.musicplayer.data.model.CloudDownloadState
import com.android.musicplayer.data.model.CloudFailureReason
import com.android.musicplayer.data.model.CloudFolder
import com.android.musicplayer.data.source.remote.baidu.CloudPathPolicy
import com.android.musicplayer.databinding.FragmentCloudBinding
import com.android.musicplayer.presentation.main.MainActivity
import com.android.musicplayer.presentation.songplayer.SongPlayerActivity
import com.android.musicplayer.utils.AudioFormats
import com.android.musicplayer.utils.NaturalNameComparator
import com.android.musicplayer.utils.message
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch
import org.koin.androidx.viewmodel.ext.android.viewModel
import kotlin.math.roundToInt

class CloudFragment : Fragment() {

    private var _binding: FragmentCloudBinding? = null
    private val binding get() = _binding!!

    private val viewModel: CloudViewModel by viewModel()

    private lateinit var entriesAdapter: CloudEntriesAdapter
    private lateinit var footerAdapter: CloudFooterAdapter
    private lateinit var offlineAdapter: CloudOfflineAdapter

    private var currentAccount: CloudAccountState = CloudAccountState.Unconfigured
    private var currentBrowser: CloudBrowserState = CloudBrowserState()
    private var currentDownloads: List<CloudDownload> = emptyList()
    private var currentWifiOnly: Boolean = true
    private var syncingTabs = false
    private var renderedCrumbsSignature: String? = null
    private var lastScrollKey: String? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentCloudBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupTabs()
        setupBrowser()
        setupOffline()
        setupLogin()
        collectState()
    }

    override fun onResume() {
        super.onResume()
        viewModel.reconcilePendingIfNeeded()
        (activity as? MainActivity)?.consumePendingCloudSection()?.let { viewModel.setSection(it) }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    /** 通知点击等场景直接切换到指定子页。 */
    fun applySection(section: CloudSection) {
        if (!isAdded) return
        viewModel.setSection(section)
    }

    /** 接住系统返回键：离线页返回网盘页，下一级目录返回上一级。 */
    fun handleBackPressed(): Boolean {
        if (viewModel.section.value == CloudSection.OFFLINE) {
            viewModel.setSection(CloudSection.BROWSE)
            return true
        }
        return viewModel.navigateUp()
    }

    // ---------------------------------------------------------------------
    // 初始化
    // ---------------------------------------------------------------------

    private fun setupTabs() {
        binding.cloudModeTabs.addTab(binding.cloudModeTabs.newTab().setText(R.string.cloud_tab_browse))
        binding.cloudModeTabs.addTab(binding.cloudModeTabs.newTab().setText(R.string.cloud_tab_offline))
        binding.cloudModeTabs.addOnTabSelectedListener(object : com.google.android.material.tabs.TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: com.google.android.material.tabs.TabLayout.Tab) {
                if (syncingTabs) return
                viewModel.setSection(if (tab.position == 0) CloudSection.BROWSE else CloudSection.OFFLINE)
            }

            override fun onTabUnselected(tab: com.google.android.material.tabs.TabLayout.Tab) = Unit
            override fun onTabReselected(tab: com.google.android.material.tabs.TabLayout.Tab) = Unit
        })
        syncTabs(CloudSection.BROWSE)
    }

    private fun setupBrowser() {
        entriesAdapter = CloudEntriesAdapter(object : CloudEntriesAdapter.Listener {
            override fun onFolderClick(folder: CloudFolder) {
                viewModel.openFolder(folder)
            }

            override fun onTrackClick(row: CloudRow.Track) {
                viewModel.playTrack(row.track)
            }

            override fun onTrackDownloadClick(row: CloudRow.Track) {
                val download = currentDownloads.firstOrNull {
                    it.songId == com.android.musicplayer.data.model.Song.cloudSongId(row.track.fsId)
                }
                if (download == null) {
                    viewModel.downloadTrack(row.track)
                } else {
                    viewModel.setSection(CloudSection.OFFLINE)
                }
            }
        })
        footerAdapter = CloudFooterAdapter { viewModel.loadMore() }
        binding.cloudBrowse.browserList.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = ConcatAdapter(entriesAdapter, footerAdapter)
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    if (dy <= 0) return
                    val layoutManager = recyclerView.layoutManager as? LinearLayoutManager ?: return
                    val total = recyclerView.adapter?.itemCount ?: 0
                    if (total <= 0) return
                    val lastVisible = layoutManager.findLastVisibleItemPosition()
                    if (lastVisible >= total - 2) viewModel.loadMore()
                }
            })
        }
        binding.cloudBrowse.browserBack.setOnClickListener { viewModel.navigateUp() }
        binding.cloudBrowse.browserPlayAll.setOnClickListener { viewModel.playAllInCurrentFolder() }
        binding.cloudBrowse.accountCard.setOnClickListener { showScopeDialog() }
        binding.cloudBrowse.accountMore.setOnClickListener { anchor -> showAccountMenu(anchor) }
    }

    private fun setupOffline() {
        offlineAdapter = CloudOfflineAdapter(object : CloudOfflineAdapter.Listener {
            override fun onSectionAction(action: OfflineSectionAction) {
                when (action) {
                    OfflineSectionAction.PAUSE_ALL -> viewModel.pauseAllDownloads()
                    OfflineSectionAction.RESUME_ALL -> viewModel.resumeAllDownloads()
                    OfflineSectionAction.NONE -> Unit
                }
            }

            override fun onTaskMore(download: CloudDownload, anchor: View) {
                showTaskMenu(download, anchor)
            }

            override fun onCompletedClick(download: CloudDownload) {
                viewModel.playOffline(download.songId)
            }

            override fun onCompletedDelete(download: CloudDownload) {
                confirmDeleteDownload(download)
            }
        })
        binding.cloudOffline.offlineList.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = offlineAdapter
        }
        binding.cloudOffline.offlineEmpty.apply {
            emptyStateTitle.setText(R.string.cloud_offline_empty_title)
            emptyStateDesc.setText(R.string.cloud_offline_empty_body)
            emptyStateAction.isVisible = true
            emptyStateAction.setText(R.string.cloud_offline_go_browse)
            emptyStateAction.setOnClickListener { viewModel.setSection(CloudSection.BROWSE) }
        }
        binding.cloudOffline.offlinePlayAll.setOnClickListener { viewModel.playOffline() }
        binding.cloudOffline.offlineWifiSwitch.setOnCheckedChangeListener { _, checked ->
            if (checked != viewModel.wifiOnly.value) viewModel.setWifiOnly(checked)
        }
        binding.cloudOffline.offlineReconnectButton.setOnClickListener {
            if (currentAccount is CloudAccountState.Disconnected) viewModel.startLogin()
        }
    }

    private fun setupLogin() {
        val login = binding.cloudBrowse.loginState
        login.loginConnectButton.setOnClickListener { viewModel.startLogin() }
        login.loginRetryButton.setOnClickListener { viewModel.retryAuthorization() }
        login.loginReopenButton.setOnClickListener { viewModel.reopenAuthorization() }
        login.loginCancelButton.setOnClickListener { viewModel.cancelAuthorization() }
    }

    private fun collectState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.section.collect { renderSection(it) } }
                launch { viewModel.account.collect { renderAccount(it) } }
                launch { viewModel.browser.collect { viewModelBrowser -> renderBrowser(viewModelBrowser) } }
                launch { viewModel.downloads.collect { renderDownloads(it) } }
                launch { viewModel.wifiOnly.collect { renderWifiOnly(it) } }
                launch { viewModel.events.collect { handleEvent(it) } }
            }
        }
    }

    // ---------------------------------------------------------------------
    // 状态渲染
    // ---------------------------------------------------------------------

    private fun renderSection(section: CloudSection) {
        syncTabs(section)
        binding.cloudBrowse.root.isVisible = section == CloudSection.BROWSE
        binding.cloudOffline.root.isVisible = section == CloudSection.OFFLINE
    }

    private fun syncTabs(section: CloudSection) {
        val index = if (section == CloudSection.BROWSE) 0 else 1
        if (binding.cloudModeTabs.selectedTabPosition == index) return
        syncingTabs = true
        binding.cloudModeTabs.getTabAt(index)?.select()
        syncingTabs = false
    }

    private fun renderAccount(state: CloudAccountState) {
        currentAccount = state
        val connected = state is CloudAccountState.Connected
        binding.cloudBrowse.browserContent.isVisible = connected
        binding.cloudBrowse.loginState.root.isVisible = !connected
        if (connected) {
            renderConnectedAccount(state as CloudAccountState.Connected)
            // 账号状态与目录状态来自两条 StateFlow；连接瞬间即使目录状态先到，也要重新渲染一次。
            renderBrowser(currentBrowser)
        } else {
            renderLoginState(state)
        }
        renderOfflineAuthBanner()
    }

    private fun renderConnectedAccount(state: CloudAccountState.Connected) {
        val browse = binding.cloudBrowse
        val name = state.profile?.name?.takeIf { it.isNotBlank() }
            ?: getString(R.string.cloud_account_default_name)
        val roots = CloudPathPolicy.normalizeRoots(state.authorizedPaths)
        val scope = when {
            CloudPathPolicy.isFullDisk(roots) -> getString(R.string.cloud_account_scope_all)
            roots.isEmpty() -> getString(R.string.cloud_account_scope_unknown)
            else -> getString(R.string.cloud_account_scope_count, roots.size)
        }
        browse.accountName.text = name
        browse.accountStatus.text = getString(R.string.cloud_account_connected) + " · " + scope

        val avatarUrl = state.profile?.avatarUrl
        if (!avatarUrl.isNullOrBlank()) {
            browse.accountAvatar.load(avatarUrl) {
                crossfade(true)
                placeholder(R.drawable.ic_meow_cat)
                error(R.drawable.ic_meow_cat)
            }
        } else {
            browse.accountAvatar.setImageResource(R.drawable.ic_meow_cat)
        }
    }

    private fun renderLoginState(state: CloudAccountState) {
        val login = binding.cloudBrowse.loginState
        when (state) {
            is CloudAccountState.Authorizing -> {
                login.loginIntroGroup.isVisible = false
                login.loginWaitingGroup.isVisible = true
                login.loginWaitingFailure.isVisible = state.failure != null
                if (state.failure != null) {
                    login.loginWaitingFailure.text = state.failure.message(requireContext())
                }
            }
            else -> {
                login.loginIntroGroup.isVisible = true
                login.loginWaitingGroup.isVisible = false
                val unconfigured = state is CloudAccountState.Unconfigured
                login.loginTitle.setText(
                    if (unconfigured) R.string.cloud_login_unconfigured_title else R.string.cloud_login_title
                )
                login.loginBody.setText(
                    if (unconfigured) R.string.cloud_login_unconfigured_body else R.string.cloud_login_body
                )
                login.loginConnectButton.isVisible = !unconfigured
                login.loginPrivacyCard.isVisible = !unconfigured
                val failure = (state as? CloudAccountState.Disconnected)?.failure
                login.loginFailureMessage.isVisible = failure != null
                if (failure != null) {
                    login.loginFailureMessage.text = getString(
                        R.string.cloud_login_failure_prefix,
                        failure.message(requireContext())
                    )
                }
            }
        }
    }

    private fun renderBrowser(state: CloudBrowserState) {
        currentBrowser = state
        val browse = binding.cloudBrowse
        if (currentAccount !is CloudAccountState.Connected) return
        entriesAdapter.submitList(state.items)
        entriesAdapter.submitDownloads(currentDownloads.associateBy { it.songId })

        val mode = state.mode
        val navVisible = mode != CloudBrowseMode.NONE
        browse.browserNav.isVisible = navVisible
        val canGoUp = mode == CloudBrowseMode.FOLDER &&
            !(state.fullDisk && state.path == "/")
        browse.browserBack.visibility = if (canGoUp) View.VISIBLE else View.INVISIBLE
        val canPlay = mode == CloudBrowseMode.FOLDER && !state.loading && state.tracks.isNotEmpty()
        browse.browserPlayAll.visibility = if (canPlay) View.VISIBLE else View.INVISIBLE
        browse.browserPlayAll.isEnabled = canPlay

        renderCrumbs(state)

        val hasItems = state.items.isNotEmpty()
        val loading = state.loading
        val error = state.error
        val isEmptyRootMode = mode == CloudBrowseMode.ROOTS && state.roots.isEmpty()
        browse.browserLoading.isVisible = loading
        browse.browserList.isVisible = hasItems && !loading
        val showState = !loading && !hasItems && (error != null || mode != CloudBrowseMode.NONE)
        browse.browserEmpty.root.isVisible = showState
        if (showState) {
            when {
                error != null -> {
                    browse.browserEmpty.emptyStateTitle.setText(R.string.cloud_load_failed_title)
                    browse.browserEmpty.emptyStateDesc.text = error.message(requireContext())
                    browse.browserEmpty.emptyStateAction.isVisible = state.path != null
                    browse.browserEmpty.emptyStateAction.setText(R.string.cloud_offline_retry)
                    browse.browserEmpty.emptyStateAction.setOnClickListener { viewModel.refreshCurrentFolder() }
                }
                isEmptyRootMode -> {
                    browse.browserEmpty.emptyStateTitle.setText(R.string.cloud_no_roots_title)
                    browse.browserEmpty.emptyStateDesc.setText(R.string.cloud_no_roots_body)
                    browse.browserEmpty.emptyStateAction.isVisible = false
                }
                else -> {
                    browse.browserEmpty.emptyStateTitle.setText(R.string.cloud_empty_title)
                    browse.browserEmpty.emptyStateDesc.setText(R.string.cloud_empty_body)
                    browse.browserEmpty.emptyStateAction.isVisible = true
                    browse.browserEmpty.emptyStateAction.setText(R.string.cloud_empty_tracks_action_retry)
                    browse.browserEmpty.emptyStateAction.setOnClickListener { viewModel.refreshCurrentFolder() }
                }
            }
        }

        val footerState = when {
            state.footerError != null -> CloudFooterAdapter.State.FAILED
            state.loadingMore -> CloudFooterAdapter.State.LOADING
            state.hasMore && !state.loading -> CloudFooterAdapter.State.READY
            else -> CloudFooterAdapter.State.HIDDEN
        }
        footerAdapter.setState(footerState)

        val scrollKey = if (mode == CloudBrowseMode.ROOTS) "roots" else state.path
        if (!loading && hasItems && scrollKey != null && scrollKey != lastScrollKey) {
            browse.browserList.scrollToPosition(0)
            lastScrollKey = scrollKey
        }
    }

    private fun renderCrumbs(state: CloudBrowserState) {
        val browse = binding.cloudBrowse
        val signature = "${state.mode}:${state.crumbs.joinToString(">") { "${it.label}|${it.path}" }}"
        if (signature == renderedCrumbsSignature) return
        renderedCrumbsSignature = signature
        val container = browse.browserCrumbs
        container.removeAllViews()
        if (state.mode == CloudBrowseMode.ROOTS) {
            container.addView(crumbLabel(getString(R.string.cloud_root_authorized), isCurrent = true, clickable = false))
        } else {
            state.crumbs.forEachIndexed { index, crumb ->
                val isLast = index == state.crumbs.lastIndex
                if (index > 0) {
                    val chevron = ImageView(requireContext()).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply {
                            marginStart = dp(2)
                            marginEnd = dp(2)
                            gravity = android.view.Gravity.CENTER_VERTICAL
                        }
                        setImageResource(R.drawable.ic_chevron_right)
                        setColorFilter(ContextCompat.getColor(requireContext(), R.color.colorTextHint))
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }
                    container.addView(chevron)
                }
                container.addView(
                    crumbLabel(
                        label = crumb.label,
                        isCurrent = isLast,
                        clickable = !isLast
                    ).apply {
                        if (!isLast) {
                            setOnClickListener { viewModel.navigateToCrumb(crumb) }
                        }
                    }
                )
            }
        }
        browse.browserCrumbScroll.post { browse.browserCrumbScroll.fullScroll(View.FOCUS_RIGHT) }
    }

    private fun crumbLabel(label: String, isCurrent: Boolean, clickable: Boolean): TextView {
        return TextView(requireContext()).apply {
            text = label
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, if (isCurrent) 16f else 13f)
            setTypeface(typeface, if (isCurrent) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
            setTextColor(
                ContextCompat.getColor(
                    requireContext(),
                    if (isCurrent) R.color.colorTextPrimary else R.color.colorTextSecondary
                )
            )
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
            gravity = android.view.Gravity.CENTER_VERTICAL
            minHeight = dp(36)
            setPadding(dp(4), 0, dp(4), 0)
            isClickable = clickable
            isFocusable = clickable
            if (clickable) {
                background = android.util.TypedValue().let { tv ->
                    requireContext().theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)
                    ContextCompat.getDrawable(requireContext(), tv.resourceId)
                }
            }
        }
    }

    private fun renderDownloads(downloads: List<CloudDownload>) {
        currentDownloads = downloads
        entriesAdapter.submitDownloads(downloads.associateBy { it.songId })
        renderOfflineRows(downloads)
    }

    private fun renderOfflineRows(downloads: List<CloudDownload>) {
        val active = downloads.filter { it.state != CloudDownloadState.COMPLETED }
            .sortedWith(
                compareBy<CloudDownload> { activePriority(it.state) }
                    .thenBy { it.createdAt }
                    .thenBy { it.songId }
            )
        val completed = downloads.filter { it.state == CloudDownloadState.COMPLETED }
            .sortedWith { a, b -> NaturalNameComparator.compare(a.title, b.title) }

        val rows = mutableListOf<OfflineItem>()
        if (active.isNotEmpty()) {
            val anyRunning = active.any {
                it.state == CloudDownloadState.QUEUED ||
                    it.state == CloudDownloadState.DOWNLOADING ||
                    it.state == CloudDownloadState.WAITING
            }
            val anyPaused = active.any { it.state == CloudDownloadState.PAUSED }
            val action = when {
                anyRunning -> OfflineSectionAction.PAUSE_ALL
                anyPaused -> OfflineSectionAction.RESUME_ALL
                else -> OfflineSectionAction.NONE
            }
            rows += OfflineItem.SectionHeader(OfflineSection.ACTIVE, active.size, action)
            rows += active.map { OfflineItem.ActiveTask(it, currentWifiOnly) }
        }
        if (completed.isNotEmpty()) {
            rows += OfflineItem.SectionHeader(OfflineSection.COMPLETED, completed.size, OfflineSectionAction.NONE)
            rows += completed.map { OfflineItem.CompletedTrack(it) }
        }
        offlineAdapter.submitList(rows)

        val completedBytes = completed.sumOf {
            if (it.downloadedBytes > 0L) it.downloadedBytes else it.sizeBytes
        }
        binding.cloudOffline.offlineStorageValue.text = getString(
            R.string.cloud_offline_storage_value,
            completed.size,
            AudioFormats.formatBytes(completedBytes)
        )
        binding.cloudOffline.offlinePlayAll.isVisible = completed.isNotEmpty()
        val empty = rows.isEmpty()
        binding.cloudOffline.offlineList.isVisible = !empty
        binding.cloudOffline.offlineEmpty.root.isVisible = empty
        renderOfflineAuthBanner()
    }

    private fun activePriority(state: CloudDownloadState): Int = when (state) {
        CloudDownloadState.DOWNLOADING -> 0
        CloudDownloadState.WAITING -> 1
        CloudDownloadState.QUEUED -> 2
        CloudDownloadState.PAUSED -> 3
        CloudDownloadState.FAILED -> 4
        CloudDownloadState.COMPLETED -> 5
    }

    private fun renderWifiOnly(enabled: Boolean) {
        currentWifiOnly = enabled
        val switch = binding.cloudOffline.offlineWifiSwitch
        if (switch.isChecked != enabled) switch.isChecked = enabled
        // 等待 Wi-Fi / 等待网络的文案依赖该开关，无需等数据库下一次进度写入。
        if (currentDownloads.isNotEmpty()) renderOfflineRows(currentDownloads)
    }

    private fun renderOfflineAuthBanner() {
        if (!::offlineAdapter.isInitialized) return
        val hasUnfinished = currentDownloads.any { it.state != CloudDownloadState.COMPLETED }
        val connected = currentAccount is CloudAccountState.Connected
        val show = hasUnfinished && !connected
        val banner = binding.cloudOffline.offlineAuthBanner
        banner.isVisible = show
        binding.cloudOffline.offlineReconnectButton.isVisible =
            show && currentAccount is CloudAccountState.Disconnected
    }

    // ---------------------------------------------------------------------
    // 事件、弹窗与跳转
    // ---------------------------------------------------------------------

    private fun handleEvent(event: CloudUiEvent) {
        val context = context ?: return
        when (event) {
            is CloudUiEvent.OpenBrowser -> openBrowser(event.url)
            is CloudUiEvent.ShowMessage -> {
                Snackbar.make(
                    binding.root,
                    getString(event.messageRes, *event.formatArgs.toTypedArray()),
                    Snackbar.LENGTH_SHORT
                ).show()
            }
            is CloudUiEvent.ShowError -> Snackbar.make(
                binding.root,
                event.reason.message(context),
                Snackbar.LENGTH_LONG
            ).show()
            is CloudUiEvent.ConfirmDownloadFolder -> confirmDownloadFolder(event)
            is CloudUiEvent.PlayQueue -> {
                SongPlayerActivity.start(
                    context = requireContext(),
                    song = event.current,
                    songList = event.queue,
                    queueSource = SongPlayerActivity.QUEUE_SOURCE_CLOUD,
                    queueName = event.queueName
                )
            }
        }
    }

    private fun openBrowser(url: String) {
        val uri = Uri.parse(url)
        try {
            val intent = CustomTabsIntent.Builder()
                .setShowTitle(true)
                .setUrlBarHidingEnabled(true)
                .build()
            intent.launchUrl(requireContext(), uri)
        } catch (e: ActivityNotFoundException) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, uri))
            } catch (ignored: ActivityNotFoundException) {
                Snackbar.make(binding.root, R.string.cloud_error_no_browser, Snackbar.LENGTH_LONG).show()
            }
        } catch (e: Exception) {
            Snackbar.make(binding.root, R.string.cloud_error_no_browser, Snackbar.LENGTH_LONG).show()
        }
    }

    private fun confirmDownloadFolder(event: CloudUiEvent.ConfirmDownloadFolder) {
        AlertDialog.Builder(requireContext(), R.style.AppTheme_Dialog)
            .setTitle(R.string.cloud_download_all_title)
            .setMessage(getString(R.string.cloud_download_all_message, event.folderName, event.count))
            .setPositiveButton(R.string.cloud_download_all_confirm) { _, _ -> viewModel.confirmFolderDownload() }
            .setNegativeButton(R.string.cloud_cancel) { _, _ -> viewModel.cancelFolderDownload() }
            .setOnCancelListener { viewModel.cancelFolderDownload() }
            .show()
    }

    private fun showAccountMenu(anchor: View) {
        val popup = PopupMenu(requireContext(), anchor)
        if (currentBrowser.mode == CloudBrowseMode.FOLDER && currentBrowser.path != null && !currentBrowser.loading) {
            popup.menu.add(0, MENU_REFRESH, 0, R.string.cloud_account_menu_refresh)
        }
        if (currentBrowser.mode == CloudBrowseMode.FOLDER && currentBrowser.tracks.isNotEmpty()) {
            popup.menu.add(0, MENU_DOWNLOAD_ALL, 1, R.string.cloud_account_menu_download_all).isEnabled =
                !currentBrowser.downloadAllPreparing
        }
        popup.menu.add(0, MENU_LOGOUT, 2, R.string.cloud_account_menu_logout)
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                MENU_REFRESH -> {
                    viewModel.refreshCurrentFolder()
                    true
                }
                MENU_DOWNLOAD_ALL -> {
                    viewModel.requestDownloadCurrentFolder()
                    true
                }
                MENU_LOGOUT -> {
                    confirmLogout()
                    true
                }
                else -> false
            }
        }
        popup.show()
    }

    private fun confirmLogout() {
        AlertDialog.Builder(requireContext(), R.style.AppTheme_Dialog)
            .setTitle(R.string.cloud_account_logout_title)
            .setMessage(R.string.cloud_account_logout_message)
            .setPositiveButton(R.string.cloud_account_logout_confirm) { _, _ -> viewModel.logout() }
            .setNegativeButton(R.string.cloud_cancel, null)
            .show()
    }

    private fun showScopeDialog() {
        val state = currentAccount as? CloudAccountState.Connected ?: return
        val roots = CloudPathPolicy.normalizeRoots(state.authorizedPaths)
        val message = when {
            CloudPathPolicy.isFullDisk(roots) -> getString(R.string.cloud_scope_dialog_all)
            roots.isEmpty() -> getString(R.string.cloud_no_roots_body)
            else -> getString(R.string.cloud_scope_dialog_paths, roots.joinToString("\n"))
        }
        AlertDialog.Builder(requireContext(), R.style.AppTheme_Dialog)
            .setTitle(R.string.cloud_scope_dialog_title)
            .setMessage(message)
            .setPositiveButton(R.string.close, null)
            .show()
    }

    private fun showTaskMenu(download: CloudDownload, anchor: View) {
        val popup = PopupMenu(requireContext(), anchor)
        if (download.state == CloudDownloadState.PAUSED) {
            popup.menu.add(0, MENU_RETRY_TASK, 0, R.string.cloud_offline_continue)
        } else if (download.state == CloudDownloadState.FAILED) {
            popup.menu.add(0, MENU_RETRY_TASK, 0, R.string.cloud_offline_retry)
        }
        popup.menu.add(0, MENU_CANCEL_TASK, 1, R.string.cloud_offline_cancel_desc)
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                MENU_RETRY_TASK -> {
                    viewModel.retryDownload(download.songId)
                    true
                }
                MENU_CANCEL_TASK -> {
                    confirmCancelDownload(download)
                    true
                }
                else -> false
            }
        }
        popup.show()
    }

    private fun confirmCancelDownload(download: CloudDownload) {
        AlertDialog.Builder(requireContext(), R.style.AppTheme_Dialog)
            .setTitle(R.string.cloud_offline_cancel_title)
            .setMessage(getString(R.string.cloud_offline_cancel_message, download.title))
            .setPositiveButton(R.string.cloud_offline_cancel_desc) { _, _ ->
                viewModel.cancelDownload(download.songId)
            }
            .setNegativeButton(R.string.cloud_offline_keep, null)
            .show()
    }

    private fun confirmDeleteDownload(download: CloudDownload) {
        AlertDialog.Builder(requireContext(), R.style.AppTheme_Dialog)
            .setTitle(R.string.cloud_offline_delete_title)
            .setMessage(getString(R.string.cloud_offline_delete_message, download.title))
            .setPositiveButton(R.string.cloud_offline_delete_confirm) { _, _ ->
                viewModel.deleteCompletedDownload(download.songId)
            }
            .setNegativeButton(R.string.cloud_offline_keep, null)
            .show()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).roundToInt()

    companion object {
        private const val MENU_REFRESH = 1001
        private const val MENU_DOWNLOAD_ALL = 1002
        private const val MENU_LOGOUT = 1003
        private const val MENU_RETRY_TASK = 1101
        private const val MENU_CANCEL_TASK = 1102
    }
}
