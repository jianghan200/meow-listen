package com.android.player

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import com.android.player.util.formatTimeInMillisToString
import androidx.media3.common.MediaItem

class SongPlayerViewModel : ViewModel() {

    private val _mediaItemData = MutableLiveData<MediaItem>()
    val mediaItemData: LiveData<MediaItem> = _mediaItemData
    private val _isPlayingData = MutableLiveData<Boolean>()
    val isPlayingData: LiveData<Boolean> = _isPlayingData
    private val _songDurationTextData = MutableLiveData<String>()
    val songDurationTextData: LiveData<String> = _songDurationTextData
    private val _songDurationData = MutableLiveData<Int>()
    val songDurationData: LiveData<Int> = _songDurationData
    private val _songPositionTextData = MutableLiveData<String>()
    val songPositionTextData: LiveData<String> = _songPositionTextData
    private val _songPositionData = MutableLiveData<Long>()
    val songPositionData: LiveData<Long> = _songPositionData
    private val _isShuffleData = MutableLiveData<Boolean>()
    val isShuffleData: LiveData<Boolean> = _isShuffleData
    // Repeat mode: 0 = off, 1 = repeat all, 2 = repeat one
    private val _repeatModeData = MutableLiveData(0)
    val repeatModeData: LiveData<Int> = _repeatModeData

    // Combined play mode: 0 = sequential, 1 = repeat all, 2 = repeat one, 3 = shuffle
    private val _playModeData = MutableLiveData(0)
    val playModeData: LiveData<Int> = _playModeData

    fun nextPlayMode(): Int {
        val current = _playModeData.value ?: 0
        // Cycle: 1 (repeat all) -> 2 (repeat one) -> 3 (shuffle) -> 1
        val next = when (current) {
            1 -> 2  // repeat all -> repeat one
            2 -> 3  // repeat one -> shuffle
            3 -> 1  // shuffle -> repeat all
            else -> 1 // default -> repeat all
        }
        _playModeData.value = next
        // Keep shuffle/repeat LiveData in sync
        when (next) {
            3 -> { // shuffle
                _isShuffleData.value = true
                _repeatModeData.value = 0
            }
            else -> { // modes 1,2
                _isShuffleData.value = false
                _repeatModeData.value = next
            }
        }
        return next
    }

    fun setPlayMode(mode: Int) {
        _playModeData.value = mode
        when (mode) {
            3 -> {
                _isShuffleData.value = true
                _repeatModeData.value = 0
            }
            else -> {
                _isShuffleData.value = false
                _repeatModeData.value = mode
            }
        }
    }

    fun updateMediaItem(mediaItem: MediaItem?){
        _mediaItemData.value = mediaItem
    }

    fun shuffle() {
        _isShuffleData.value = _isShuffleData.value != true
    }

    fun nextRepeatMode(): Int {
        val current = _repeatModeData.value ?: 0
        val next = (current + 1) % 3
        _repeatModeData.value = next
        return next
    }

    fun setPlayingStatus(playStatus : Boolean){
        _isPlayingData.value = playStatus
    }

    fun stop() {
        _songPositionData.value = 0
        _songPositionTextData.value = formatTimeInMillisToString(_songPositionData.value?.toLong() ?: 0)
    }

    fun setChangePosition(currentPosition: Long, duration: Long) {
        // Only update position if it's valid (>= 0)
        val previous = _songPositionData.value
        if (currentPosition >= 0 && currentPosition != previous) {
            // Preserve sub-second progress for seek bars, but only format a new clock tick.
            if (previous == null || previous / 1000 != currentPosition / 1000) {
                _songPositionTextData.value = formatTimeInMillisToString(currentPosition)
            }
            _songPositionData.value = currentPosition
        }

        // Only update duration if it's valid (> 0 and not C.TIME_UNSET which is usually -1 or a large negative number)
        // ExoPlayer returns C.TIME_UNSET when duration is not yet known
        val previousDuration = _songDurationData.value
        if (duration > 0 && duration < Int.MAX_VALUE && duration.toInt() != previousDuration) {
            if (previousDuration == null || previousDuration / 1000 != duration.toInt() / 1000) {
                _songDurationTextData.value = formatTimeInMillisToString(duration)
            }
            _songDurationData.value = duration.toInt()
        }
    }

    companion object {
        private var mInstance: SongPlayerViewModel? = null

        @Synchronized
        fun getPlayerViewModelInstance(): SongPlayerViewModel {
            if (mInstance == null) {
                mInstance = SongPlayerViewModel()
            }
            return mInstance as SongPlayerViewModel
        }
    }
}