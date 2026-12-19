package com.seerium.browser

import java.net.URLEncoder

object UrlUtils {
    const val SEARCH_YANDEX = "https://yandex.ru/search/?text="
    const val SEARCH_GOOGLE = "https://www.google.com/search?q="

    private val domainRegex = Regex("^([\\p{L}\\p{N}-]+\\.)+\\p{L}{2,}(:\\d+)?(/\\S*)?$")
    private val ipRegex = Regex("^\\d{1,3}(\\.\\d{1,3}){3}(:\\d+)?(/\\S*)?$")

    fun isDomain(s: String): Boolean = domainRegex.matches(s)

    fun searchUrl(query: String, google: Boolean = false): String {
        val base = if (google) SEARCH_GOOGLE else SEARCH_YANDEX
        return base + URLEncoder.encode(query, "UTF-8")
    }

    /** Умная адресная строка: URL остаётся URL, домен получает https://, остальное уходит в поиск. */
    fun resolve(input: String): String {
        val t = input.trim()
        if (t.isEmpty()) return ""
        val lower = t.lowercase()
        if (lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("about:")) return t
        if (!t.contains(' ')) {
            if (lower.startsWith("localhost") || ipRegex.matches(t)) return "http://$t"
            if (domainRegex.matches(t)) return "https://$t"
        }
        return searchUrl(t)
    }
}
