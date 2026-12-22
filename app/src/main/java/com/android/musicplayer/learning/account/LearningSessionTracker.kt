package com.android.musicplayer.learning.account

import android.os.SystemClock
import com.android.musicplayer.learning.domain.LessonRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * Counts focused learning time across the lesson, quiz and word-review screens.
 *
 * Screens call [onActivityResumed] / [onActivityPaused]. The tracker reference-counts
 * active screens and writes one session record per continuous learning window. Commands
 * are serialized on a background coroutine so a fast pause cannot race a pending start.
 */
class LearningSessionTracker(
    private val repository: LessonRepository,
    private val clock: () -> Long = { SystemClock.elapsedRealtime() }
) {
    private sealed interface Command {
        data class Resumed(val lessonId: String?) : Command
        data object Paused : Command
    }

    private val commands = Channel<Command>(Channel.UNLIMITED)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        scope.launch {
            var activeCount = 0
            var sessionId: String? = null
            var startedAt = 0L
            for (command in commands) {
                when (command) {
                    is Command.Resumed -> {
                        activeCount += 1
                        if (activeCount == 1) {
                            // Capture the start before touching Room so the session
                            // does not lose the duration of the database write.
                            startedAt = clock()
                            sessionId = runCatching { repository.startSession(command.lessonId) }
                                .getOrNull()
                        }
                    }
                    Command.Paused -> {
                        if (activeCount > 0) activeCount -= 1
                        if (activeCount == 0) {
                            val id = sessionId
                            val elapsed = (clock() - startedAt).coerceAtLeast(0L)
                            sessionId = null
                            if (id != null) {
                                runCatching { repository.endSession(id, elapsed) }
                            }
                        }
                    }
                }
            }
        }
    }

    fun onActivityResumed(lessonId: String?) {
        commands.trySend(Command.Resumed(lessonId))
    }

    fun onActivityPaused() {
        commands.trySend(Command.Paused)
    }
}
