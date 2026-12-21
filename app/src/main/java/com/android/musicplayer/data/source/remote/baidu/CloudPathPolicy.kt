package com.android.musicplayer.data.source.remote.baidu

/**
 * 百度目录授权后，所有文件接口都必须限制在 authorized_paths 及其子目录内。
 * 这里只做规范化和边界判断，不尝试改写网盘中的真实路径；包含 "." / ".." 路径段的输入
 * 一律视为非法，防止通过拼接相对路径绕过授权边界。
 */
object CloudPathPolicy {

    private const val INVALID = "/__meow_invalid_path__\u0000"

    fun normalize(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed == "/") return "/"
        if (trimmed.indexOf('\u0000') >= 0) return INVALID
        val withSlash = if (trimmed.startsWith("/")) trimmed else "/$trimmed"
        val segments = withSlash.split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) return "/"
        if (segments.any { it == "." || it == ".." }) return INVALID
        return "/" + segments.joinToString("/")
    }

    fun normalizeRoots(rawRoots: List<String>): List<String> =
        rawRoots.asSequence()
            .map { normalize(it) }
            .filter { isValid(it) }
            .distinct()
            .toList()

    fun isWithin(path: String, authorizedRoots: List<String>): Boolean {
        val normalizedPath = normalize(path)
        if (!isValid(normalizedPath) || !isValid(normalize("/"))) return false
        return authorizedRoots.any { rawRoot ->
            val root = normalize(rawRoot)
            isValid(root) && (root == "/" || normalizedPath == root || normalizedPath.startsWith("$root/"))
        }
    }

    fun isFullDisk(authorizedRoots: List<String>): Boolean =
        authorizedRoots.any { normalize(it) == "/" }

    fun isValid(normalized: String): Boolean = normalized != INVALID
}
