package com.xdownloader.app

/**
 * Decides whether a history line is the same download as the one being requested.
 * Posts are compared by status id, so x.com / twitter.com, "?s=20", "/video/1" etc. don't matter.
 */
object HistoryMatch {

    private val STATUS_ID = Regex("""(?:x\.com|twitter\.com)/(?:[A-Za-z0-9_]+/|i/web/)status(?:es)?/(\d+)""", RegexOption.IGNORE_CASE)
    private val OTHER_FORMATS = setOf("gif", "mp3", "image")

    private fun statusId(text: String): String? = STATUS_ID.find(text)?.groupValues?.get(1)

    /** Same format, or two video qualities where either one is "best". */
    private fun sameFormat(logged: String, wanted: String): Boolean {
        val a = logged.lowercase()
        val b = wanted.lowercase()
        if (a == b) return true
        if (a in OTHER_FORMATS || b in OTHER_FORMATS) return false
        return a == "best" || b == "best"
    }

    fun matches(line: String, url: String, identifier: String): Boolean {
        val entry = line.trim().removePrefix("\uFEFF")
        val hasFormat = '|' in entry
        val loggedUrl = entry.substringBeforeLast('|').trim()
        val id = statusId(url)
        val samePost = if (id != null) statusId(loggedUrl) == id else loggedUrl == url.trim()
        if (!samePost) return false
        // a bare URL with no format counts as downloaded
        return !hasFormat || sameFormat(entry.substringAfterLast('|').trim(), identifier)
    }
}
