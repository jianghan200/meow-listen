package com.android.musicplayer.presentation.tv

import android.os.Bundle
import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.android.musicplayer.R
import com.android.musicplayer.data.model.CloudAccountState
import com.android.musicplayer.data.model.CloudFailureReason
import com.android.musicplayer.data.source.remote.baidu.CloudPathPolicy
import com.android.musicplayer.databinding.ActivityTvCloudBindBinding
import com.android.musicplayer.utils.ThemeManager
import com.android.musicplayer.utils.message
import kotlinx.coroutines.launch
import org.koin.androidx.viewmodel.ext.android.viewModel

/**
 * 电视端百度网盘扫码绑定页。
 *
 * 电视不提供账号密码输入；页面展示 Token Broker 生成的授权 URL 二维码，
 * 家长用手机扫码在百度官方页面完成授权后，页面通过轮询自动切换到已连接。
 */
class TvCloudBindActivity : AppCompatActivity() {

    private lateinit var binding: ActivityTvCloudBindBinding
    private val viewModel: TvCloudBindViewModel by viewModel()

    private var lastQrUrl: String? = null
    private var primaryAction = PrimaryAction.NONE
    private var secondaryAction = SecondaryAction.HIDDEN

    private enum class PrimaryAction { NONE, GENERATE, REGENERATE, REBIND, FINISH }
    private enum class SecondaryAction { HIDDEN, BACK, CANCEL, LOGOUT }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applySavedTheme(this)
        super.onCreate(savedInstanceState)
        binding = ActivityTvCloudBindBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applyInsets()
        setupFocus()
        binding.tvCloudBack.setOnClickListener {
            onBackPressedDispatcher.onBackPressed()
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                finish()
            }
        })
        binding.tvCloudPrimaryAction.setOnClickListener { handlePrimaryAction() }
        binding.tvCloudSecondaryAction.setOnClickListener { handleSecondaryAction() }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect(::render)
            }
        }
        viewModel.onActivityCreated()
        binding.root.post { binding.tvCloudPrimaryAction.requestFocus() }
    }

    override fun onStart() {
        super.onStart()
        viewModel.onActivityStarted()
    }

    override fun onStop() {
        viewModel.onActivityStopped()
        super.onStop()
    }

    private fun applyInsets() {
        val baseLeft = binding.tvCloudRoot.paddingLeft
        val baseTop = binding.tvCloudRoot.paddingTop
        val baseRight = binding.tvCloudRoot.paddingRight
        val baseBottom = binding.tvCloudRoot.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(binding.tvCloudRoot) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(
                baseLeft + bars.left,
                baseTop + bars.top,
                baseRight + bars.right,
                baseBottom + bars.bottom
            )
            insets
        }
    }

    private fun setupFocus() {
        TvFocusStyler.install(binding.tvCloudBack, 1.08f)
        TvFocusStyler.install(
            binding.tvCloudPrimaryAction,
            TvFocusStyler.BUTTON_FOCUS_SCALE
        )
        TvFocusStyler.install(
            binding.tvCloudSecondaryAction,
            TvFocusStyler.BUTTON_FOCUS_SCALE
        )
    }

    private fun handlePrimaryAction() {
        when (primaryAction) {
            PrimaryAction.GENERATE -> viewModel.generateQr()
            PrimaryAction.REGENERATE -> viewModel.regenerate()
            PrimaryAction.REBIND -> viewModel.rebind()
            PrimaryAction.FINISH -> finish()
            PrimaryAction.NONE -> Unit
        }
    }

    private fun handleSecondaryAction() {
        when (secondaryAction) {
            SecondaryAction.BACK -> finish()
            SecondaryAction.CANCEL -> viewModel.cancelPending()
            SecondaryAction.LOGOUT -> viewModel.logout()
            SecondaryAction.HIDDEN -> Unit
        }
    }

    private fun render(state: TvCloudBindUiState) {
        val account = state.account
        if (!state.configured || account is CloudAccountState.Unconfigured) {
            renderUnconfigured()
            return
        }
        if (state.busy) {
            renderGenerating()
            return
        }
        when (account) {
            is CloudAccountState.Connected -> renderConnected(account)
            is CloudAccountState.Authorizing -> renderWaiting(state, account)
            is CloudAccountState.Disconnected -> renderDisconnected(state, account)
            CloudAccountState.Unconfigured -> renderUnconfigured()
        }
    }

    private fun renderGenerating() {
        showCardResult(
            iconRes = R.drawable.ic_cloud_wait,
            tintRes = R.color.colorTextSecondary,
            caption = getString(R.string.tv_cloud_qr_generating)
        )
        binding.tvCloudQrProgress.isVisible = true
        binding.tvCloudStatusChip.setText(R.string.tv_cloud_status_generating)
        binding.tvCloudStatusChip.setTextColor(
            ContextCompat.getColor(this, R.color.colorTextAccent)
        )
        binding.tvCloudTitle.setText(R.string.tv_cloud_title_scan)
        binding.tvCloudBody.setText(R.string.tv_cloud_body_scan)
        binding.tvCloudSteps.setText(R.string.tv_cloud_steps_scan)
        binding.tvCloudDetail.isVisible = false
        binding.tvCloudPrimaryAction.setText(R.string.tv_cloud_primary_regenerate)
        primaryAction = PrimaryAction.REGENERATE
        binding.tvCloudSecondaryAction.setText(R.string.tv_cloud_secondary_cancel)
        binding.tvCloudSecondaryAction.isVisible = true
        secondaryAction = SecondaryAction.CANCEL
    }

    private fun renderWaiting(
        ui: TvCloudBindUiState,
        account: CloudAccountState.Authorizing
    ) {
        val failure = account.failure ?: ui.actionFailure
        if (lastQrUrl != account.authorizeUrl || binding.tvCloudQrImage.drawable == null) {
            val size = resources.getDimensionPixelSize(R.dimen.tv_qr_size)
            val bitmap = runCatching {
                QrCodeGenerator.generate(account.authorizeUrl, size)
            }.getOrNull()
            if (bitmap != null) {
                binding.tvCloudQrImage.setImageBitmap(bitmap)
                lastQrUrl = account.authorizeUrl
            }
        }
        binding.tvCloudQrImage.isVisible = true
        binding.tvCloudQrProgress.isVisible = false
        binding.tvCloudQrResultIcon.isVisible = false
        binding.tvCloudQrCaption.setText(R.string.tv_cloud_waiting_caption)
        binding.tvCloudStatusChip.setText(
            if (failure != null) R.string.tv_cloud_status_network
            else R.string.tv_cloud_status_waiting
        )
        binding.tvCloudStatusChip.setTextColor(
            ContextCompat.getColor(this, R.color.colorTextAccent)
        )
        binding.tvCloudTitle.setText(R.string.tv_cloud_title_scan)
        binding.tvCloudBody.setText(R.string.tv_cloud_body_scan)
        binding.tvCloudSteps.setText(R.string.tv_cloud_steps_scan)
        renderDetail(failure)
        binding.tvCloudPrimaryAction.setText(R.string.tv_cloud_primary_regenerate)
        primaryAction = PrimaryAction.REGENERATE
        binding.tvCloudSecondaryAction.setText(R.string.tv_cloud_secondary_cancel)
        binding.tvCloudSecondaryAction.isVisible = true
        secondaryAction = SecondaryAction.CANCEL
    }

    private fun renderDisconnected(
        ui: TvCloudBindUiState,
        account: CloudAccountState.Disconnected
    ) {
        val failure = ui.actionFailure ?: account.failure
        showCardResult(
            iconRes = R.drawable.ic_cloud_wait,
            tintRes = R.color.colorTextSecondary,
            caption = getString(R.string.tv_cloud_qr_caption)
        )
        binding.tvCloudStatusChip.setText(R.string.tv_cloud_status_disconnected)
        binding.tvCloudStatusChip.setTextColor(
            ContextCompat.getColor(this, R.color.colorTextAccent)
        )
        binding.tvCloudTitle.setText(R.string.tv_cloud_title_disconnected)
        binding.tvCloudBody.setText(R.string.tv_cloud_body_disconnected)
        binding.tvCloudSteps.setText(R.string.tv_cloud_steps_disconnected)
        renderDetail(failure)
        binding.tvCloudPrimaryAction.setText(
            if (failure != null) R.string.tv_cloud_primary_retry
            else R.string.tv_cloud_primary_generate
        )
        primaryAction = PrimaryAction.GENERATE
        binding.tvCloudSecondaryAction.setText(R.string.tv_cloud_secondary_back)
        binding.tvCloudSecondaryAction.isVisible = true
        secondaryAction = SecondaryAction.BACK
    }

    private fun renderConnected(account: CloudAccountState.Connected) {
        showCardResult(
            iconRes = R.drawable.ic_check,
            tintRes = R.color.success,
            caption = getString(R.string.tv_cloud_connected_caption)
        )
        binding.tvCloudStatusChip.setText(R.string.tv_cloud_status_connected)
        binding.tvCloudStatusChip.setTextColor(
            ContextCompat.getColor(this, R.color.success)
        )
        binding.tvCloudTitle.setText(R.string.tv_cloud_title_connected)
        val name = account.profile?.name?.takeIf { it.isNotBlank() }
            ?: getString(R.string.tv_cloud_profile_default)
        binding.tvCloudBody.text = getString(
            R.string.tv_cloud_body_connected,
            name,
            scopeLabel(account.authorizedPaths)
        )
        binding.tvCloudSteps.setText(R.string.tv_cloud_steps_connected)
        binding.tvCloudDetail.isVisible = false
        binding.tvCloudPrimaryAction.setText(R.string.tv_cloud_primary_rebind)
        primaryAction = PrimaryAction.REBIND
        binding.tvCloudSecondaryAction.setText(R.string.tv_cloud_secondary_logout)
        binding.tvCloudSecondaryAction.isVisible = true
        secondaryAction = SecondaryAction.LOGOUT
    }

    private fun renderUnconfigured() {
        showCardResult(
            iconRes = R.drawable.ic_cloud_error,
            tintRes = R.color.colorTextSecondary,
            caption = getString(R.string.tv_cloud_unavailable_caption)
        )
        binding.tvCloudStatusChip.setText(R.string.tv_cloud_status_unconfigured)
        binding.tvCloudStatusChip.setTextColor(
            ContextCompat.getColor(this, R.color.colorTextSecondary)
        )
        binding.tvCloudTitle.setText(R.string.tv_cloud_title_unconfigured)
        binding.tvCloudBody.setText(R.string.tv_cloud_body_unconfigured)
        binding.tvCloudSteps.setText(R.string.tv_cloud_steps_unconfigured)
        binding.tvCloudDetail.isVisible = false
        binding.tvCloudPrimaryAction.setText(R.string.tv_cloud_secondary_back)
        primaryAction = PrimaryAction.FINISH
        binding.tvCloudSecondaryAction.isVisible = false
        secondaryAction = SecondaryAction.HIDDEN
    }

    private fun showCardResult(iconRes: Int, tintRes: Int, caption: String) {
        lastQrUrl = null
        binding.tvCloudQrImage.isVisible = false
        binding.tvCloudQrImage.setImageDrawable(null)
        binding.tvCloudQrProgress.isVisible = false
        binding.tvCloudQrResultIcon.isVisible = true
        binding.tvCloudQrResultIcon.setImageResource(iconRes)
        binding.tvCloudQrResultIcon.setColorFilter(ContextCompat.getColor(this, tintRes))
        binding.tvCloudQrCaption.text = caption
    }

    private fun renderDetail(failure: CloudFailureReason?) {
        if (failure == null) {
            binding.tvCloudDetail.isVisible = false
            return
        }
        binding.tvCloudDetail.isVisible = true
        binding.tvCloudDetail.text = getString(
            R.string.tv_cloud_auth_failure,
            failure.message(this)
        )
    }

    private fun scopeLabel(authorizedPaths: List<String>): String {
        val roots = CloudPathPolicy.normalizeRoots(authorizedPaths)
        return when {
            CloudPathPolicy.isFullDisk(roots) -> getString(R.string.tv_cloud_scope_all)
            roots.isEmpty() -> getString(R.string.tv_cloud_scope_unknown)
            else -> getString(R.string.tv_cloud_scope_count, roots.size)
        }
    }
}
