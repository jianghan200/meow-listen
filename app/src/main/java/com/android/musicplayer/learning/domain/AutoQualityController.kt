package com.android.musicplayer.learning.domain

import com.android.musicplayer.learning.model.VideoQuality

/**
 * App-level ABR policy for Baidu's per-quality HLS playlists.
 *
 * The controller is timing-driven and side-effect free: callers pass a monotonic clock
 * value and decide when to actually switch the media source after it returns a target.
 */
class AutoQualityController(
    initialQuality: VideoQuality = VideoQuality.P480,
    autoMode: Boolean = true
) {

    var autoMode: Boolean = autoMode
        private set
    var currentQuality: VideoQuality = initialQuality
        private set

    private var lastSwitchAt: Long = Long.MIN_VALUE / 4
    private var stableSince: Long = 0L

    fun selectAuto(now: Long) {
        autoMode = true
        stableSince = 0L
        // Allow the first bandwidth/rebuffer decision immediately after selecting auto.
        lastSwitchAt = now - DOWNGRADE_COOLDOWN_MS
    }

    fun selectManual(quality: VideoQuality, now: Long) {
        autoMode = false
        currentQuality = quality
        stableSince = 0L
        lastSwitchAt = now
    }

    fun confirmSwitch(quality: VideoQuality, now: Long) {
        currentQuality = quality
        stableSince = 0L
        lastSwitchAt = now
    }

    fun noteFailedAttempt(now: Long) {
        stableSince = 0L
        lastSwitchAt = now
    }

    /**
     * Called when playback enters buffering. Drops one quality immediately (subject to a
     * cooldown) if auto mode is on and we are not already at the lowest quality.
     */
    fun onRebuffer(now: Long): VideoQuality? {
        if (!autoMode) return null
        if (now - lastSwitchAt < REBUFFER_COOLDOWN_MS) return null
        val lower = currentQuality.previous() ?: return null
        return lower
    }

    /**
     * Periodic bandwidth sample. Returns a different quality when a switch is warranted.
     * Downgrades use a safety margin on current demand; upgrades require sustained headroom
     * and enough buffered media to avoid oscillation.
     */
    fun onBandwidthSample(
        now: Long,
        bandwidthBps: Long,
        bufferedMs: Long
    ): VideoQuality? {
        if (!autoMode || bandwidthBps <= 0L) return null
        val target = qualityForBandwidth(bandwidthBps)
        if (target == currentQuality) {
            stableSince = 0L
            return null
        }
        if (target.ordinal < currentQuality.ordinal) {
            if (now - lastSwitchAt < DOWNGRADE_COOLDOWN_MS) return null
            if (bandwidthBps >= currentQuality.requiredBandwidthBps * DOWNGRADE_TRIGGER_RATIO) {
                return null
            }
            return target
        }
        // Upgrade: need headroom over the target's requirement and a stable window.
        if (bandwidthBps < target.requiredBandwidthBps * UPGRADE_HEADROOM_RATIO) {
            stableSince = 0L
            return null
        }
        if (stableSince == 0L) stableSince = now
        if (now - stableSince < UPGRADE_STABLE_MS || bufferedMs < MIN_BUFFER_TO_UPGRADE_MS) {
            return null
        }
        return target
    }

    companion object {
        private const val DOWNGRADE_COOLDOWN_MS = 8_000L
        private const val REBUFFER_COOLDOWN_MS = 3_000L
        private const val UPGRADE_STABLE_MS = 12_000L
        private const val MIN_BUFFER_TO_UPGRADE_MS = 4_000L
        private const val DOWNGRADE_TRIGGER_RATIO = 0.95
        private const val UPGRADE_HEADROOM_RATIO = 1.25

        fun qualityForBandwidth(bandwidthBps: Long): VideoQuality {
            val safe = (bandwidthBps * 0.8).toLong()
            return VideoQuality.entries.lastOrNull { it.requiredBandwidthBps <= safe }
                ?: VideoQuality.P144
        }
    }
}
