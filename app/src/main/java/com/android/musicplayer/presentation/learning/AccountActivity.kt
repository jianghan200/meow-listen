package com.android.musicplayer.presentation.learning

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.android.musicplayer.R
import com.android.musicplayer.databinding.ActivityAccountBinding
import com.android.musicplayer.learning.account.AccountState
import com.android.musicplayer.learning.account.LearningConsent
import com.android.musicplayer.learning.account.SyncUiState
import com.android.musicplayer.learning.account.isActiveAt
import com.android.musicplayer.presentation.tv.TvFocusStyler
import com.android.musicplayer.utils.ThemeManager
import com.android.musicplayer.utils.TvMode
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import org.koin.androidx.viewmodel.ext.android.viewModel

class AccountActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAccountBinding
    private val viewModel: AccountViewModel by viewModel()

    private var registerMode = false
    private var lastState: AccountState? = null
    private var lastConsent: String? = null
    private var lastBusy: Boolean = false
    private var lastSync: SyncUiState? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applySavedTheme(this)
        val isTv = TvMode.isTelevision(this)
        if (isTv) setTheme(R.style.AppTheme_Tv)
        super.onCreate(savedInstanceState)
        binding = ActivityAccountBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.accountAppBar.updatePadding(top = bars.top)
            binding.accountScroll.updatePadding(bottom = bars.bottom)
            insets
        }
        binding.accountToolbar.setNavigationOnClickListener { finish() }

        binding.accountAuthSwitch.setOnClickListener {
            registerMode = !registerMode
            clearFieldErrors()
            updateAuthMode()
        }
        binding.accountPrivacyViewAuth.setOnClickListener { showPrivacyPolicy() }
        binding.accountPrivacyView.setOnClickListener { showPrivacyPolicy() }
        binding.accountAuthPrimary.setOnClickListener { submitAuth() }
        binding.accountConsentButton.setOnClickListener { viewModel.acceptConsent() }
        binding.accountLogoutButton.setOnClickListener { confirmLogout() }
        binding.accountDeleteButton.setOnClickListener { confirmDelete() }
        binding.accountSyncButton.setOnClickListener { viewModel.syncNow() }
        binding.accountMembershipCard.setOnClickListener {
            startActivity(Intent(this, MembershipActivity::class.java))
        }
        binding.accountRewardsCard.setOnClickListener {
            startActivity(Intent(this, RewardsActivity::class.java))
        }
        binding.accountEmail.setOnEditorActionListener { _, _, _ ->
            binding.accountPassword.requestFocus()
            false
        }
        if (isTv) setupTvFocus()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state ->
                    lastState = state
                    renderAll()
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.consentVersion.collect { version ->
                    lastConsent = version
                    renderAll()
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.busy.collect { busy ->
                    lastBusy = busy
                    renderAll()
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.syncState.collect { sync ->
                    lastSync = sync
                    renderAll()
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.events.collect { event -> handleEvent(event) }
            }
        }
    }

    private fun setupTvFocus() {
        listOf(
            binding.accountAuthPrimary,
            binding.accountAuthSwitch,
            binding.accountPrivacyViewAuth,
            binding.accountMembershipCard,
            binding.accountRewardsCard,
            binding.accountSyncButton,
            binding.accountConsentButton,
            binding.accountPrivacyView,
            binding.accountLogoutButton,
            binding.accountDeleteButton
        ).forEach { TvFocusStyler.install(it, TvFocusStyler.BUTTON_FOCUS_SCALE) }
    }

    private fun requestTvInitialFocus() {
        if (!TvMode.isTelevision(this) || !::binding.isInitialized) return
        binding.root.post {
            if (isFinishing || isDestroyed) return@post
            val current = currentFocus
            if (current != null && current.isShown) return@post
            val target: View = when {
                binding.accountAuthGroup.isShown -> binding.accountEmail
                binding.accountDashboardGroup.isShown -> binding.accountMembershipCard
                else -> return@post
            }
            if (target.isShown && !target.hasFocus()) {
                if (!target.requestFocus()) target.requestFocusFromTouch()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshAccount()
    }

    private fun renderAll() {
        val state = lastState
        if (state != null) {
            binding.accountLoadingGroup.isVisible = state.loading
            val showDashboard = !state.loading && state.user != null
            binding.accountDashboardGroup.isVisible = showDashboard
            binding.accountAuthGroup.isVisible = !state.loading && state.user == null
            if (showDashboard) renderDashboard(state, lastConsent, lastBusy, lastSync)
            if (!state.loading && state.user == null) renderAuth()
            binding.accountAuthPrimary.isEnabled =
                viewModel.configured && !lastBusy && state.user == null
            binding.accountAuthSwitch.isEnabled = viewModel.configured && !lastBusy
            binding.accountAuthProgress.isVisible = lastBusy && state.user == null
            requestTvInitialFocus()
        } else {
            binding.accountLoadingGroup.isVisible = true
        }
    }

    private fun renderAuth() {
        binding.accountAuthNote.isVisible = !viewModel.configured
        if (!viewModel.configured) {
            binding.accountAuthNote.setText(R.string.account_server_unconfigured)
        }
        updateAuthMode()
    }

    private fun updateAuthMode() {
        binding.accountAuthTitle.setText(
            if (registerMode) R.string.account_register_title else R.string.account_login_title
        )
        binding.accountDisplayNameLayout.isVisible = registerMode
        binding.accountConsentRow.isVisible = registerMode
        binding.accountAuthPrimary.setText(
            if (registerMode) R.string.account_register else R.string.account_login
        )
        binding.accountAuthSwitch.setText(
            if (registerMode) R.string.account_switch_to_login else R.string.account_switch_to_register
        )
    }

    private fun renderDashboard(
        state: AccountState,
        consent: String?,
        busy: Boolean,
        sync: SyncUiState?
    ) {
        val user = state.user ?: return
        binding.accountUserName.text = user.displayName
        binding.accountUserEmail.text = user.email
        val activeMember = state.membership?.isActiveAt(System.currentTimeMillis()) == true
        binding.accountMembershipChip.setText(
            if (activeMember) R.string.membership_active_chip else R.string.membership_free_chip
        )
        val membership = state.membership
        binding.accountMembershipStatus.text = if (activeMember && membership?.expiresAt != null) {
            getString(
                R.string.account_membership_active,
                LearningFormat.date(membership.expiresAt)
            )
        } else {
            getString(R.string.account_membership_free)
        }

        val accepted = consent == LearningConsent.CURRENT_VERSION
        binding.accountConsentButton.isVisible = !accepted
        binding.accountConsentButton.isEnabled = !busy
        binding.accountConsentStatus.text = if (accepted) {
            getString(R.string.account_privacy_saved)
        } else {
            getString(R.string.account_consent_required_for_ai)
        }
        binding.accountConsentVersion.isVisible = accepted
        if (accepted) {
            binding.accountConsentVersion.text =
                getString(R.string.account_privacy_version, consent)
        }

        val syncing = sync?.syncing == true
        binding.accountSyncStatus.text = when {
            syncing -> getString(R.string.account_sync_syncing)
            sync?.error == true -> getString(R.string.account_sync_error)
            sync?.lastSyncedAt != null -> getString(
                R.string.account_sync_last,
                LearningFormat.dateTime(sync.lastSyncedAt)
            )
            else -> getString(R.string.account_sync_never)
        }
        binding.accountSyncButton.isEnabled = !busy && !syncing
        binding.accountSyncButton.setText(
            if (syncing) R.string.account_sync_syncing else R.string.account_sync_now
        )
        binding.accountLogoutButton.isEnabled = !busy
        binding.accountDeleteButton.isEnabled = !busy
    }

    private fun submitAuth() {
        clearFieldErrors()
        val email = binding.accountEmail.text?.toString().orEmpty().trim()
        val password = binding.accountPassword.text?.toString().orEmpty()
        if (email.length < 3 || !EMAIL_PATTERN.matches(email)) {
            binding.accountEmailLayout.error = getString(R.string.account_email_invalid)
            return
        }
        if (password.isEmpty()) {
            binding.accountPasswordLayout.error = getString(R.string.account_password_too_short)
            return
        }
        if (registerMode) {
            val name = binding.accountDisplayName.text?.toString().orEmpty().trim()
            if (password.length < 8) {
                binding.accountPasswordLayout.error = getString(R.string.account_password_too_short)
                return
            }
            if (name.isEmpty()) {
                binding.accountDisplayNameLayout.error =
                    getString(R.string.account_display_name_required)
                return
            }
            if (!binding.accountConsentCheckbox.isChecked) {
                Toast.makeText(this, R.string.account_privacy_required, Toast.LENGTH_SHORT).show()
                return
            }
            viewModel.register(email, password, name, true)
        } else {
            viewModel.login(email, password)
        }
    }

    private fun handleEvent(event: AccountEvent) {
        when (event) {
            is AccountEvent.Message -> Toast.makeText(this, event.messageRes, Toast.LENGTH_SHORT).show()
            AccountEvent.Authenticated -> {
                clearAuthFields()
                registerMode = false
                updateAuthMode()
            }
            AccountEvent.LoggedOut -> {
                clearAuthFields()
                registerMode = false
                updateAuthMode()
                Toast.makeText(this, R.string.account_logged_out, Toast.LENGTH_SHORT).show()
            }
            AccountEvent.AccountDeleted -> {
                clearAuthFields()
                registerMode = false
                updateAuthMode()
                Toast.makeText(this, R.string.account_delete_success, Toast.LENGTH_SHORT).show()
            }
            is AccountEvent.MembershipActivated -> {
                Toast.makeText(this, R.string.membership_redeem_success, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun clearAuthFields() {
        binding.accountEmail.setText("")
        binding.accountPassword.setText("")
        binding.accountDisplayName.setText("")
        binding.accountConsentCheckbox.isChecked = false
        clearFieldErrors()
    }

    private fun clearFieldErrors() {
        binding.accountEmailLayout.error = null
        binding.accountPasswordLayout.error = null
        binding.accountDisplayNameLayout.error = null
    }

    private fun showPrivacyPolicy() {
        MaterialAlertDialogBuilder(this, R.style.AppTheme_Dialog)
            .setTitle(R.string.account_privacy_title)
            .setMessage(R.string.account_privacy_policy_body)
            .setPositiveButton(R.string.account_ok, null)
            .show()
    }

    private fun confirmLogout() {
        MaterialAlertDialogBuilder(this, R.style.AppTheme_Dialog)
            .setTitle(R.string.account_logout_confirm_title)
            .setMessage(R.string.account_logout_confirm_message)
            .setNegativeButton(R.string.account_cancel, null)
            .setPositiveButton(R.string.account_logout_confirm) { _, _ -> viewModel.logout() }
            .show()
    }

    private fun confirmDelete() {
        MaterialAlertDialogBuilder(this, R.style.AppTheme_Dialog)
            .setTitle(R.string.account_delete_title)
            .setMessage(R.string.account_delete_message)
            .setNegativeButton(R.string.account_cancel, null)
            .setPositiveButton(R.string.account_delete_confirm) { _, _ -> viewModel.deleteAccount() }
            .show()
    }

    companion object {
        private val EMAIL_PATTERN = Regex("^[^\\s@]+@[^\\s@]+$")
    }
}
