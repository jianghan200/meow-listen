package com.android.musicplayer.presentation.learning

import android.content.Intent
import android.os.Bundle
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
import com.android.musicplayer.databinding.ActivityMembershipBinding
import com.android.musicplayer.learning.account.AccountState
import com.android.musicplayer.learning.account.isActiveAt
import com.android.musicplayer.presentation.tv.TvFocusStyler
import com.android.musicplayer.utils.ThemeManager
import com.android.musicplayer.utils.TvMode
import kotlinx.coroutines.launch
import org.koin.androidx.viewmodel.ext.android.viewModel

class MembershipActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMembershipBinding
    private val viewModel: AccountViewModel by viewModel()

    private var lastState: AccountState? = null
    private var lastBusy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applySavedTheme(this)
        val isTv = TvMode.isTelevision(this)
        if (isTv) setTheme(R.style.AppTheme_Tv)
        super.onCreate(savedInstanceState)
        binding = ActivityMembershipBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.membershipAppBar.updatePadding(top = bars.top)
            binding.membershipScroll.updatePadding(bottom = bars.bottom)
            insets
        }
        binding.membershipToolbar.setNavigationOnClickListener { finish() }
        binding.membershipLoginButton.setOnClickListener {
            startActivity(Intent(this, AccountActivity::class.java))
        }
        binding.membershipRedeemButton.setOnClickListener { redeem() }
        if (isTv) {
            TvFocusStyler.install(
                binding.membershipLoginButton,
                TvFocusStyler.BUTTON_FOCUS_SCALE
            )
            TvFocusStyler.install(
                binding.membershipRedeemButton,
                TvFocusStyler.BUTTON_FOCUS_SCALE
            )
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state ->
                    lastState = state
                    render()
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.busy.collect { busy ->
                    lastBusy = busy
                    render()
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.events.collect { event ->
                    when (event) {
                        is AccountEvent.Message -> Toast.makeText(
                            this@MembershipActivity,
                            event.messageRes,
                            Toast.LENGTH_SHORT
                        ).show()
                        is AccountEvent.MembershipActivated -> {
                            binding.membershipCode.setText("")
                            binding.membershipCodeLayout.error = null
                            Toast.makeText(
                                this@MembershipActivity,
                                R.string.membership_redeem_success,
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                        else -> Unit
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshAccount()
    }

    private fun render() {
        val state = lastState ?: return
        binding.membershipLoadingGroup.isVisible = state.loading
        binding.membershipContentGroup.isVisible = !state.loading
        if (state.loading) return

        val loggedIn = state.user != null
        val configured = viewModel.configured
        val active = state.membership?.isActiveAt(System.currentTimeMillis()) == true
        val membership = state.membership

        when {
            !configured -> {
                binding.membershipStatusTitle.setText(R.string.membership_not_configured)
                binding.membershipStatusExpiry.isVisible = false
                binding.membershipStatusNote.isVisible = false
            }
            active -> {
                binding.membershipStatusTitle.setText(R.string.membership_active_title)
                binding.membershipStatusExpiry.isVisible = membership?.expiresAt != null
                if (membership?.expiresAt != null) {
                    binding.membershipStatusExpiry.text = getString(
                        R.string.membership_expires,
                        LearningFormat.date(membership.expiresAt)
                    )
                }
                binding.membershipStatusNote.isVisible = true
                binding.membershipStatusNote.setText(R.string.membership_purchase_note)
            }
            else -> {
                binding.membershipStatusTitle.setText(R.string.membership_free_title)
                binding.membershipStatusExpiry.isVisible = false
                binding.membershipStatusNote.isVisible = true
                binding.membershipStatusNote.setText(R.string.membership_purchase_note)
            }
        }

        binding.membershipLoginCard.isVisible = !loggedIn && configured
        binding.membershipRedeemCard.isVisible = loggedIn && configured
        binding.membershipRedeemButton.isEnabled = !lastBusy
        binding.membershipRedeemProgress.isVisible = lastBusy
        if (!configured) {
            binding.membershipLoginCard.isVisible = false
            binding.membershipRedeemCard.isVisible = false
        }
        if (TvMode.isTelevision(this)) {
            binding.root.post {
                if (isFinishing || isDestroyed) return@post
                val current = currentFocus
                if (current != null && current.isShown) return@post
                val target: android.view.View = when {
                    binding.membershipLoginCard.isShown -> binding.membershipLoginButton
                    binding.membershipRedeemCard.isShown -> binding.membershipCode
                    else -> return@post
                }
                if (target.isShown && !target.hasFocus()) {
                    if (!target.requestFocus()) target.requestFocusFromTouch()
                }
            }
        }
    }

    private fun redeem() {
        binding.membershipCodeLayout.error = null
        val code = binding.membershipCode.text?.toString().orEmpty().trim()
        if (code.isEmpty()) {
            binding.membershipCodeLayout.error = getString(R.string.membership_code_invalid)
            return
        }
        viewModel.redeemMembership(code)
    }
}
