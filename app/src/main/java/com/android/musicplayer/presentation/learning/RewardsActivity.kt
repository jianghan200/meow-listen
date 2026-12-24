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
import androidx.recyclerview.widget.LinearLayoutManager
import com.android.musicplayer.R
import com.android.musicplayer.databinding.ActivityRewardsBinding
import com.android.musicplayer.learning.account.AccountState
import com.android.musicplayer.learning.model.RewardItem
import com.android.musicplayer.presentation.tv.TvFocusStyler
import com.android.musicplayer.presentation.tv.TvScrollKeys
import com.android.musicplayer.utils.ThemeManager
import com.android.musicplayer.utils.TvMode
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import org.koin.androidx.viewmodel.ext.android.viewModel

class RewardsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityRewardsBinding
    private val viewModel: RewardsViewModel by viewModel()
    private lateinit var badgeAdapter: RewardsAdapter
    private lateinit var latestAdapter: RewardsAdapter
    private var lastAccount: AccountState? = null
    private var lastGame: GameUiState? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applySavedTheme(this)
        val isTv = TvMode.isTelevision(this)
        if (isTv) setTheme(R.style.AppTheme_Tv)
        super.onCreate(savedInstanceState)
        binding = ActivityRewardsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        if (isTv) {
            TvFocusStyler.install(binding.rewardsGameAction, TvFocusStyler.BUTTON_FOCUS_SCALE)
            TvFocusStyler.install(binding.rewardsGameRefresh, TvFocusStyler.BUTTON_FOCUS_SCALE)
            TvScrollKeys.install(binding.rewardsScroll)
        }

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.rewardsAppBar.updatePadding(top = bars.top)
            binding.rewardsScroll.updatePadding(bottom = bars.bottom)
            insets
        }
        binding.rewardsToolbar.setNavigationOnClickListener { finish() }

        badgeAdapter = RewardsAdapter()
        latestAdapter = RewardsAdapter()
        binding.rewardsBadgesList.layoutManager = LinearLayoutManager(this)
        binding.rewardsBadgesList.adapter = badgeAdapter
        binding.rewardsBadgesList.itemAnimator = null
        binding.rewardsBadgesList.isNestedScrollingEnabled = false
        binding.rewardsLatestList.layoutManager = LinearLayoutManager(this)
        binding.rewardsLatestList.adapter = latestAdapter
        binding.rewardsLatestList.itemAnimator = null
        binding.rewardsLatestList.isNestedScrollingEnabled = false

        binding.rewardsGameAction.setOnClickListener {
            if (lastAccount?.user == null) {
                startActivity(Intent(this, AccountActivity::class.java))
            } else {
                viewModel.generatePairCode()
            }
        }
        binding.rewardsGameRefresh.setOnClickListener { viewModel.loadGameStatus() }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(
                    viewModel.rewards,
                    viewModel.account,
                    viewModel.game
                ) { rewards, account, game -> Triple(rewards, account, game) }
                    .collect { (rewards, account, game) ->
                        lastAccount = account
                        lastGame = game
                        render(rewards, account, game)
                    }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.events.collect { event ->
                    when (event) {
                        is RewardsEvent.Message -> Toast.makeText(
                            this@RewardsActivity,
                            event.messageRes,
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.loadGameStatus()
    }

    private fun render(
        rewards: List<RewardItem>,
        account: AccountState,
        game: GameUiState
    ) {
        binding.rewardsLoadingGroup.isVisible = account.loading
        binding.rewardsContentGroup.isVisible = !account.loading
        if (account.loading) return

        val badges = rewards.filter { it.type == "BADGE" }
        val latest = rewards.filter { it.type != "BADGE" }.take(10)
        val totalStars = rewards.sumOf { it.stars }
        binding.rewardsTotalStars.text = totalStars.toString()
        binding.rewardsBadgesCount.text = getString(R.string.rewards_badges) + " " + badges.size

        badgeAdapter.submitList(badges)
        latestAdapter.submitList(latest)
        binding.rewardsBadgesList.isVisible = badges.isNotEmpty()
        binding.rewardsBadgesEmpty.isVisible = badges.isEmpty()
        binding.rewardsLatestList.isVisible = latest.isNotEmpty()
        binding.rewardsLatestEmpty.isVisible = latest.isEmpty()

        val loggedIn = account.user != null
        val configured = viewModel.configuredForUi()
        binding.rewardsGameAction.isVisible = configured && !loggedIn
        binding.rewardsGameRefresh.isVisible = loggedIn && configured
        binding.rewardsGameAction.isEnabled = !game.busy
        binding.rewardsGameRefresh.isEnabled = !game.loading && !game.busy

        when {
            !configured -> {
                binding.rewardsGameStatus.setText(R.string.account_server_unconfigured)
                binding.rewardsGameAction.isVisible = false
                binding.rewardsGameRefresh.isVisible = false
                binding.rewardsGameCode.isVisible = false
                binding.rewardsGameExpires.isVisible = false
                binding.rewardsGameWebhookHint.isVisible = false
            }
            !loggedIn -> {
                binding.rewardsGameStatus.setText(R.string.rewards_need_login)
                binding.rewardsGameAction.setText(R.string.rewards_need_login_action)
                binding.rewardsGameAction.isVisible = true
                binding.rewardsGameCode.isVisible = false
                binding.rewardsGameExpires.isVisible = false
                binding.rewardsGameWebhookHint.isVisible = false
            }
            else -> {
                binding.rewardsGameStatus.text = if (game.linked) {
                    getString(R.string.rewards_game_linked, game.gamePlayerId.orEmpty())
                } else {
                    getString(R.string.rewards_game_not_linked)
                }
                binding.rewardsGameAction.setText(R.string.rewards_game_generate)
                binding.rewardsGameAction.isVisible = true
                binding.rewardsGameRefresh.isVisible = true
                val code = game.pairCode
                binding.rewardsGameCode.isVisible = code != null
                if (code != null) binding.rewardsGameCode.text = code
                val expiresAt = game.pairCodeExpiresAt
                val minutes = if (expiresAt != null) {
                    ((expiresAt - System.currentTimeMillis() + 59_999L) / 60_000L)
                        .coerceAtLeast(0L)
                        .toInt()
                } else 0
                binding.rewardsGameExpires.isVisible = code != null
                if (code != null) {
                    binding.rewardsGameExpires.text = getString(
                        R.string.rewards_game_pair_expires,
                        code,
                        minutes
                    )
                }
                binding.rewardsGameWebhookHint.isVisible = code != null
            }
        }
    }
}
