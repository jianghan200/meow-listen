package com.android.musicplayer.usage

import android.content.Context
import com.android.musicplayer.R
import com.android.musicplayer.data.model.FolderCategory
import com.android.musicplayer.data.model.FolderProfile
import com.android.musicplayer.data.model.FolderProfileMatcher
import com.android.musicplayer.learning.progress.LearningProgressStore
import com.android.musicplayer.utils.AppPreferences

/**
 * App 层的使用时间入口：把纯 Kotlin 策略与 SharedPreferences、文件夹分类连起来。
 * 播放服务、视频学习页和家长设置页都只通过这里读写限制状态。
 */
object UsageLimitController {

    private val lock = Any()
    private var engine: UsageLimitEngine? = null
    private var appContext: Context? = null

    @Volatile
    private var folderProfiles: List<FolderProfile> = emptyList()

    fun initialize(context: Context) {
        synchronized(lock) {
            val app = context.applicationContext
            if (appContext === app && engine != null) return
            appContext = app
            LearningProgressStore.init(app)
            engine = UsageLimitEngine(
                settingsProvider = { AppPreferences.getUsageLimitSettings(app) },
                store = PrefsUsageStateStore(app)
            )
        }
    }

    fun updateFolderProfiles(profiles: List<FolderProfile>) {
        folderProfiles = profiles
    }

    private fun engine(context: Context): UsageLimitEngine {
        initialize(context)
        return synchronized(lock) { requireNotNull(engine) }
    }

    fun isVideoPlaybackAllowed(context: Context): Boolean =
        AppPreferences.isVideoPlaybackAllowed(context)

    fun classifyFolderPath(folderPath: String?): ListeningLanguage {
        FolderProfileMatcher.nearest(folderProfiles, folderPath)?.let { profile ->
            return when (profile.categoryValue) {
                FolderCategory.CHINESE -> ListeningLanguage.CHINESE
                FolderCategory.ENGLISH -> ListeningLanguage.ENGLISH
                FolderCategory.UNSPECIFIED -> ListeningLanguage.UNSPECIFIED
            }
        }
        return ListeningLanguage.UNSPECIFIED
    }

    fun checkListeningStart(context: Context, folderPath: String?): UsageBlock? {
        val language = classifyFolderPath(folderPath)
        val block = engine(context).peek(UsageActivity.LISTENING, language)
        if (block != null) return block
        if (language == ListeningLanguage.CHINESE && exchangeBlocked(context)) {
            return UsageBlock(
                reason = UsageBlockReason.EXCHANGE_REQUIRED,
                activity = UsageActivity.LISTENING,
                language = ListeningLanguage.CHINESE
            )
        }
        return null
    }

    fun onListeningProgress(
        context: Context,
        deltaMillis: Long,
        folderPath: String?
    ): UsageBlock? {
        val language = classifyFolderPath(folderPath)
        val block = engine(context).record(UsageActivity.LISTENING, deltaMillis, language)
        LearningProgressStore.recordListening(context, language, deltaMillis)
        if (block != null) return block
        if (language == ListeningLanguage.CHINESE && exchangeBlocked(context)) {
            return UsageBlock(
                reason = UsageBlockReason.EXCHANGE_REQUIRED,
                activity = UsageActivity.LISTENING,
                language = ListeningLanguage.CHINESE
            )
        }
        return null
    }

    private fun exchangeBlocked(context: Context): Boolean {
        if (!AppPreferences.isEnglishTimeExchangeEnabled(context)) return false
        // 每次检查都从当前上下文刷新，避免家长刚切换开关/跨进程恢复时读到旧账本。
        LearningProgressStore.refresh(context)
        return LearningProgressStore.state.value.remainingChineseExchangeMs <= 0L
    }

    fun checkVideoStart(context: Context): UsageBlock? =
        engine(context).peek(UsageActivity.VIDEO)

    fun onVideoActiveTime(context: Context, deltaMillis: Long): UsageBlock? {
        val block = engine(context).record(UsageActivity.VIDEO, deltaMillis)
        if (block == null) LearningProgressStore.recordVideoStudy(context, deltaMillis)
        return block
    }

    fun usedTodayMillis(context: Context, activity: UsageActivity): Long =
        engine(context).usedTodayMillis(activity)

    fun restingRemainingMs(context: Context, activity: UsageActivity): Long =
        engine(context).restingRemainingMs(activity)

    fun currentRotationPhase(context: Context): ListeningLanguage =
        engine(context).currentRotationPhase()

    fun resetToday(context: Context) {
        engine(context).resetToday()
        LearningProgressStore.resetToday(context)
    }

    fun messageFor(context: Context, block: UsageBlock): String = when (block.reason) {
        UsageBlockReason.VIDEO_DISABLED -> context.getString(R.string.usage_block_video_disabled)
        UsageBlockReason.DAILY_LIMIT -> if (block.activity == UsageActivity.LISTENING) {
            context.getString(R.string.usage_block_listening_daily, block.limitMinutes)
        } else {
            context.getString(R.string.usage_block_video_daily, block.limitMinutes)
        }
        UsageBlockReason.SESSION_LIMIT -> {
            val minutes = remainingMinutes(block.remainingMs)
            if (block.activity == UsageActivity.LISTENING) {
                if (minutes > 0) {
                    context.getString(
                        R.string.usage_block_listening_session_rest,
                        block.limitMinutes,
                        minutes
                    )
                } else {
                    context.getString(
                        R.string.usage_block_listening_session,
                        block.limitMinutes
                    )
                }
            } else {
                if (minutes > 0) {
                    context.getString(
                        R.string.usage_block_video_session_rest,
                        block.limitMinutes,
                        minutes
                    )
                } else {
                    context.getString(R.string.usage_block_video_session, block.limitMinutes)
                }
            }
        }
        UsageBlockReason.RESTING -> {
            val minutes = remainingMinutes(block.remainingMs)
            if (block.activity == UsageActivity.LISTENING) {
                context.getString(R.string.usage_block_listening_resting, minutes)
            } else {
                context.getString(R.string.usage_block_video_resting, minutes)
            }
        }
        UsageBlockReason.LANGUAGE_SWITCH -> when (block.language) {
            ListeningLanguage.CHINESE -> context.getString(R.string.usage_block_switch_to_chinese)
            else -> context.getString(R.string.usage_block_switch_to_english)
        }
        UsageBlockReason.LANGUAGE_MISMATCH -> when (block.language) {
            ListeningLanguage.ENGLISH -> context.getString(R.string.usage_block_need_english)
            ListeningLanguage.CHINESE -> context.getString(R.string.usage_block_need_chinese)
            else -> context.getString(R.string.usage_block_need_english)
        }
        UsageBlockReason.EXCHANGE_REQUIRED ->
            context.getString(R.string.usage_block_chinese_exchange_required)
    }

    fun formatMinutes(minutes: Int): String {
        if (minutes <= 0) return "不限制"
        val hours = minutes / 60
        val rest = minutes % 60
        return when {
            hours > 0 && rest > 0 -> "${hours}小时${rest}分钟"
            hours > 0 -> "${hours}小时"
            else -> "${minutes}分钟"
        }
    }

    private fun remainingMinutes(millis: Long): Int {
        if (millis <= 0L) return 0
        return ((millis + UsageLimitEngine.MINUTE_MS - 1) / UsageLimitEngine.MINUTE_MS)
            .coerceAtLeast(1L)
            .toInt()
    }

    private class PrefsUsageStateStore(private val context: Context) : UsageLimitStateStore {
        override fun loadActivityState(activity: UsageActivity): ActivityUsageState =
            AppPreferences.getActivityUsageState(context, activity)

        override fun saveActivityState(activity: UsageActivity, state: ActivityUsageState) {
            AppPreferences.saveActivityUsageState(context, activity, state)
        }

        override fun loadRotationState(): RotationState =
            AppPreferences.getRotationState(context)

        override fun saveRotationState(state: RotationState) {
            AppPreferences.saveRotationState(context, state)
        }

        override fun resetAllState() {
            AppPreferences.resetUsageState(context)
        }
    }
}

/**
 * 把歌曲的远端/本地路径归一成文件夹路径，用于匹配家长在文件夹上标记的语言分类。
 */
fun listeningFolderPathFor(remotePath: String?, localPath: String?, fallback: String?): String? {
    val remote = remotePath?.takeIf { it.isNotBlank() }
    if (remote != null) {
        val trimmed = remote.trimEnd('/')
        val index = trimmed.lastIndexOf('/')
        return when {
            index <= 0 -> "/"
            else -> trimmed.substring(0, index)
        }
    }
    val local = localPath?.takeIf { it.isNotBlank() } ?: fallback?.takeIf { it.isNotBlank() }
    if (local == null) return null
    val normalized = local.replace('\\', '/')
    val index = normalized.lastIndexOf('/')
    return if (index > 0) normalized.substring(0, index) else normalized
}
