package com.android.musicplayer.learning.domain

import com.android.musicplayer.learning.model.VideoQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutoQualityControllerTest {

    @Test
    fun bandwidthMappingKeepsHeadroom() {
        assertEquals(VideoQuality.P144, AutoQualityController.qualityForBandwidth(100_000))
        assertEquals(VideoQuality.P480, AutoQualityController.qualityForBandwidth(1_200_000))
        assertEquals(VideoQuality.P720, AutoQualityController.qualityForBandwidth(2_800_000))
        assertEquals(VideoQuality.P1080, AutoQualityController.qualityForBandwidth(6_000_000))
    }

    @Test
    fun rebufferDropsOneQualityAndRespectsCooldown() {
        val c = AutoQualityController(initialQuality = VideoQuality.P720, autoMode = true)
        c.selectAuto(1_000L)
        assertEquals(VideoQuality.P480, c.onRebuffer(5_000L))
        c.confirmSwitch(VideoQuality.P480, 5_000L)
        assertNull(c.onRebuffer(7_000L))
        assertEquals(VideoQuality.P144, c.onRebuffer(9_000L))
    }

    @Test
    fun bandwidthSamplesDowngradeWhenBelowCurrentDemand() {
        val c = AutoQualityController(initialQuality = VideoQuality.P1080, autoMode = true)
        c.selectAuto(0L)
        val target = c.onBandwidthSample(
            now = 1_000L,
            bandwidthBps = 1_000_000,
            bufferedMs = 5_000
        )
        assertEquals(VideoQuality.P480, target)
        c.confirmSwitch(VideoQuality.P480, 1_000L)
        assertNull(c.onBandwidthSample(2_000L, 1_100_000, 5_000))
    }

    @Test
    fun upgradeRequiresStableHeadroomAndBuffer() {
        val c = AutoQualityController(initialQuality = VideoQuality.P480, autoMode = true)
        c.selectAuto(0L)
        assertNull(c.onBandwidthSample(1_000L, 3_000_000, 5_000))
        assertNull(c.onBandwidthSample(5_000L, 3_000_000, 5_000))
        assertNull(c.onBandwidthSample(12_000L, 3_000_000, 2_000))
        assertEquals(
            VideoQuality.P720,
            c.onBandwidthSample(14_000L, 3_000_000, 5_000)
        )
    }

    @Test
    fun manualModeDisablesAutomaticDecisions() {
        val c = AutoQualityController(initialQuality = VideoQuality.P720, autoMode = true)
        c.selectManual(VideoQuality.P1080, 1_000L)
        assertNull(c.onRebuffer(10_000L))
        assertNull(c.onBandwidthSample(10_000L, 500_000, 2_000))
        assertEquals(VideoQuality.P1080, c.currentQuality)
        c.selectAuto(20_000L)
        assertEquals(VideoQuality.P720, c.onRebuffer(20_001L))
    }
}
