package tw.nekomimi.nekogram.llm.utils

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object LlmUrlNormalizer {

    private const val HTTP_PREFIX = "http://"
    private const val HTTPS_PREFIX = "https://"
    private const val COMPLETIONS_SUFFIX = "/chat/completions"

    @JvmStatic
    fun normalizeBaseUrl(url: String?): String {
        if (url == null) {
            return ""
        }

        var normalized = url.trim()
        if (normalized.isEmpty()) {
            return ""
        }

        if (!hasSupportedScheme(normalized)) {
            normalized = HTTPS_PREFIX + normalized
        }

        // Only trim the path. Preserve the raw query and fragment in saved gateway URLs.
        val start = normalized.indexOf('/', normalized.indexOf("://") + 3)
        val end = normalized.indexOfAny(charArrayOf('?', '#')).takeIf { it >= 0 } ?: normalized.length
        if (start !in 0 until end) return normalized

        var path = normalized.substring(start, end).trimEnd('/')
        if (path.endsWith(COMPLETIONS_SUFFIX, ignoreCase = true)) {
            val parent = path.dropLast(COMPLETIONS_SUFFIX.length).trimEnd('/')
            // An explicit chat endpoint under an agent or responses prefix still uses chat JSON.
            if (!parent.endsWith("/agent", ignoreCase = true) && !parent.endsWith("/responses", ignoreCase = true)) {
                path = parent
            }
        }
        return normalized.replaceRange(start, end, path)
    }

    @JvmStatic
    fun isValidBaseUrl(url: String?): Boolean {
        val normalized = normalizeBaseUrl(url)
        if (normalized.isEmpty()) {
            return true
        }
        return isValidNormalizedBaseUrl(normalized)
    }

    @JvmStatic
    fun isValidNormalizedBaseUrl(url: String): Boolean {
        val parsed = url.trim().toHttpUrlOrNull() ?: return false
        if (parsed.host.isBlank()) {
            return false
        }
        return parsed.scheme.equals("http", ignoreCase = true) ||
                parsed.scheme.equals("https", ignoreCase = true)
    }

    private fun hasSupportedScheme(url: String): Boolean {
        return url.startsWith(HTTP_PREFIX, ignoreCase = true) ||
                url.startsWith(HTTPS_PREFIX, ignoreCase = true)
    }
}
