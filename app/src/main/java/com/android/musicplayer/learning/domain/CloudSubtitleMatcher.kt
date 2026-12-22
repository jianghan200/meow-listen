package com.android.musicplayer.learning.domain

import com.android.musicplayer.data.model.CloudFile
import java.util.Locale

/**
 * Finds the subtitle sidecar that belongs to a Netdisk video by file name.
 *
 * Videos usually arrive together with `same-name.srt`, `same-name.en.srt` or a
 * `same-name.vtt` in the same folder.  The matcher is intentionally conservative:
 * a subtitle only qualifies when its whole base name equals the video base name, or
 * when the video base name is followed by a separator and a language/suffix token.
 * That avoids grabbing `Episode1.part2.srt` for `Episode1.mp4` by accident.
 */
object CloudSubtitleMatcher {

    private val ENGLISH_TOKENS = setOf("en", "eng", "english", "enus", "engb")
    private val CHINESE_TOKENS = setOf("zh", "chi", "chs", "cht", "chinese", "cn", "sc", "tc")
    private val SEPARATOR = Regex("""[\s._\-]+""")

    fun bestMatch(videoFileName: String, candidates: List<CloudFile>): CloudFile? {
        var best: CloudFile? = null
        var bestScore = 0
        for (candidate in candidates) {
            val score = score(videoFileName, candidate.fileName)
            if (score <= 0) continue
            if (score > bestScore ||
                (score == bestScore && compareTieBreak(candidate, best) < 0)
            ) {
                best = candidate
                bestScore = score
            }
        }
        return best
    }

    /** Prefer candidates from the same folder as [video]. */
    fun bestMatch(video: CloudFile, candidates: List<CloudFile>): CloudFile? {
        val folder = folderOf(video.path)
        return bestMatch(
            videoFileName = video.fileName,
            candidates = candidates.filter { folderOf(it.path) == folder }
        )
    }

    fun score(videoFileName: String, subtitleFileName: String): Int {
        if (!CloudLearningFiles.isSubtitleByName(subtitleFileName)) return 0
        val videoStem = normalize(stemOf(videoFileName))
        val subtitleStem = normalize(stemOf(subtitleFileName))
        if (videoStem.isEmpty() || subtitleStem.isEmpty()) return 0

        val suffix = when {
            subtitleStem == videoStem -> ""
            subtitleStem.startsWith("$videoStem ") ->
                subtitleStem.removePrefix("$videoStem ").trim()
            else -> return 0
        }
        val extensionBonus = if (
            subtitleFileName.substringAfterLast('.', "").equals("srt", ignoreCase = true)
        ) 2 else 1
        if (suffix.isEmpty()) return 100 + extensionBonus
        val firstToken = suffix.substringBefore(' ')
        val languageScore = when {
            firstToken in ENGLISH_TOKENS || firstToken.startsWith("en") -> 90
            firstToken in CHINESE_TOKENS || firstToken.startsWith("zh") -> 80
            firstToken == "sdh" || firstToken == "cc" || firstToken == "forced" -> 75
            firstToken.matches(Regex("[a-z]{2,3}")) -> 70
            else -> return 0
        }
        return languageScore + extensionBonus
    }

    private fun compareTieBreak(a: CloudFile, b: CloudFile?): Int {
        if (b == null) return -1
        val nameCompare = a.fileName.lowercase(Locale.ROOT)
            .compareTo(b.fileName.lowercase(Locale.ROOT))
        if (nameCompare != 0) return nameCompare
        return a.fsId.compareTo(b.fsId)
    }

    private fun stemOf(fileName: String): String =
        fileName.substringBeforeLast('.', fileName).trim().lowercase(Locale.ROOT)

    private fun normalize(value: String): String =
        SEPARATOR.replace(value.trim(), " ").trim()

    private fun folderOf(path: String): String {
        val normalized = path.replace('\\', '/').trimEnd('/')
        val index = normalized.lastIndexOf('/')
        return if (index <= 0) "/" else normalized.substring(0, index)
    }
}
