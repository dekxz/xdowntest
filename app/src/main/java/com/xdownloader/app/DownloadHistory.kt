package com.xdownloader.app

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns

/**
 * xdownloader_history.log: ONE file in Downloads/XDownloader, updated after every download.
 * One "<url>|<format identifier>" line per completed download.
 *
 * Android sometimes renames a freshly created ".log" file to ".log.txt" (or adds " (1)"), so the
 * lookup matches any file whose name starts with the log's name instead of one exact name.
 * Any extra copies created by older versions are merged into the first one and removed.
 *
 * "Pick existing history file": because Android only lets an app touch files it created, the user can
 * choose any existing .log file with the system file picker. The app keeps the (persistable) permission,
 * and from then on reads and updates that exact file instead of the default one.
 *
 * Note: Android only lets an app read files it created itself. After an uninstall, a fresh install
 * can't read the old log and starts a new one.
 */
class DownloadHistory(private val context: Context) {

    companion object {
        const val NAME = "xdownloader_history.log"
        private const val PREFIX = "xdownloader_history"
        private const val PREF_PICKED = "picked_uri"
    }

    private val resolver get() = context.contentResolver
    private val prefs = context.getSharedPreferences("xdownloader_history", Context.MODE_PRIVATE)

    /** The history file the user picked with the file picker, if it is still reachable. */
    private fun picked(): Uri? {
        val uri = prefs.getString(PREF_PICKED, null)?.let { Uri.parse(it) } ?: return null
        return try {
            if (resolver.openInputStream(uri)?.use { true } == true) uri else null
        } catch (_: Exception) {
            null
        }
    }

    /** The picked file if there is one, otherwise the app's own log(s). */
    private fun allLogs(): List<Uri> = picked()?.let { listOf(it) } ?: defaultLogs()

    /** All history files the app created in our folder, oldest first. */
    private fun defaultLogs(): List<Uri> {
        val result = mutableListOf<Uri>()
        resolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Downloads._ID),
            "${MediaStore.Downloads.DISPLAY_NAME} LIKE ? AND ${MediaStore.Downloads.RELATIVE_PATH}=?",
            arrayOf("$PREFIX%", MediaExporter.RELATIVE_PATH),
            "${MediaStore.Downloads._ID} ASC"
        )?.use { c ->
            while (c.moveToNext()) {
                result += Uri.withAppendedPath(MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0).toString())
            }
        }
        return result
    }

    fun uri(): Uri? = allLogs().firstOrNull()

    private fun readText(uri: Uri): String =
        try {
            resolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
        } catch (e: Exception) {
            ""
        }

    /** Like [readText] but returns null when the file could not be read (so we never overwrite blindly). */
    private fun readTextOrNull(uri: Uri): String? =
        try {
            resolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
        } catch (e: Exception) {
            null
        }

    @Synchronized
    fun contains(url: String, identifier: String): Boolean {
        val entry = "$url|$identifier"
        return try {
            allLogs().any { uri -> readText(uri).lines().any { it.trim() == entry } }
        } catch (_: Exception) {
            false
        }
    }

    /** Rewrites the whole (small) file. Some providers only accept certain modes, so a few are tried. */
    private fun write(uri: Uri, text: String): Boolean {
        val bytes = text.toByteArray(Charsets.UTF_8)
        for (mode in listOf("wt", "rwt", "w")) {
            try {
                if (resolver.openOutputStream(uri, mode)?.use { it.write(bytes) } != null) return true
            } catch (_: Exception) {}
        }
        return false
    }

    /** Appends [addition] to the file without touching what is already in it; falls back to rewriting [fullText]. */
    private fun appendBytes(uri: Uri, addition: String, fullText: String): Boolean {
        try {
            // append mode leaves everything already in the file untouched
            if (resolver.openOutputStream(uri, "wa")?.use { it.write(addition.toByteArray(Charsets.UTF_8)) } != null) return true
        } catch (_: Exception) {}
        // Provider without append support: rewrite the whole file (we already hold its full text).
        return write(uri, fullText)
    }

    /**
     * Adds "<url>|<identifier>" to the history log. Returns true when the entry is in the log afterwards
     * (including when it was already there) and false when it could not be written, so the caller can tell
     * the user instead of failing silently. Never throws.
     */
    @Synchronized
    fun append(url: String, identifier: String): Boolean {
        val entry = "$url|$identifier"
        return try {
            appendInternal(entry)
        } catch (_: Exception) {
            false
        }
    }

    private fun appendInternal(entry: String): Boolean {
        val pickedFile = picked()
        if (pickedFile != null) return appendToPicked(pickedFile, entry)

        val logs = defaultLogs()
        val primary = logs.firstOrNull()

        if (primary == null) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, NAME)
                // generic type so Android keeps the ".log" extension
                put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/${MediaExporter.FOLDER}")
            }
            val created = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
            return write(created, "$entry\n")
        }

        // If any existing log can't be read, stop: rewriting from a partial read would wipe the old history.
        val texts = logs.map { readTextOrNull(it) ?: return false }
        val primaryText = texts.first()
        val extras = logs.drop(1)

        if (extras.isEmpty()) {
            if (primaryText.lines().any { it.trim() == entry }) return true
            val sep = if (primaryText.isNotEmpty() && !primaryText.endsWith("\n")) "\n" else ""
            return appendBytes(primary, sep + entry + "\n", primaryText + sep + entry + "\n")
        }

        // Stray copies exist: merge them into the primary log, add the new entry, then delete the copies.
        val lines = LinkedHashSet<String>()
        for (text in texts) {
            text.lines().map { it.trim() }.filter { it.isNotEmpty() }.forEach { lines += it }
        }
        lines += entry

        // Never create a new file here: if rewriting fails the copies are kept and nothing is duplicated.
        if (!write(primary, lines.joinToString("\n") + "\n")) return false
        for (extra in extras) {
            try { resolver.delete(extra, null, null) } catch (_: Exception) {}
        }
        return true
    }

    // ---------------------------------------------------------------------------------------
    // Pick existing history file
    // ---------------------------------------------------------------------------------------

    data class PickResult(val ok: Boolean, val message: String)

    /** True when a user-picked file is in use. */
    fun isPicked(): Boolean = picked() != null

    private fun displayName(uri: Uri): String? =
        try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }

    /** Short description of which log is in use, for the UI. */
    fun label(): String =
        picked()?.let { "History file: ${displayName(it) ?: "selected file"}" }
            ?: "History file: ${NAME} (default, Downloads/${MediaExporter.FOLDER})"

    /** Appends one line to a picked file. Existing content is never rewritten unless appending is unsupported. */
    private fun appendToPicked(pickedFile: Uri, entry: String): Boolean {
        val text = readTextOrNull(pickedFile) ?: return false // can't read it -> don't risk damaging it
        if (text.lines().any { it.trim() == entry }) return true
        val sep = if (text.isNotEmpty() && !text.endsWith("\n")) "\n" else ""
        return appendBytes(pickedFile, sep + entry + "\n", text + sep + entry + "\n")
    }

    /**
     * Starts using [uri] (chosen with ACTION_OPEN_DOCUMENT) as the history file.
     * Keeps the access permission across restarts and copies over any entries of the app's own log
     * that the picked file does not have yet, so nothing is lost.
     */
    @Synchronized
    fun usePickedFile(uri: Uri): PickResult {
        // keep access after the app is closed / the phone is restarted
        try {
            resolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (e: Exception) {
            return PickResult(false, "Android did not allow read and write access to that file.\nPlease choose a file from a location that allows editing (e.g. Downloads).")
        }

        val text = readTextOrNull(uri)
            ?: return PickResult(false, "That file could not be read.")
        try {
            // open for appending without writing anything: proves we can modify it
            resolver.openOutputStream(uri, "wa")?.use { } ?: return PickResult(false, "That file could not be opened for writing.")
        } catch (e: Exception) {
            return PickResult(false, "That file could not be opened for writing.")
        }

        // bring over entries from the app's own log (if any) that the picked file lacks
        val existing = text.lines().map { it.trim() }.filter { it.isNotEmpty() }.toHashSet()
        val missing = LinkedHashSet<String>()
        for (log in defaultLogs()) {
            readText(log).lines().map { it.trim() }.filter { it.isNotEmpty() && it !in existing }.forEach { missing += it }
        }
        var merged = 0
        if (missing.isNotEmpty()) {
            val lead = if (text.isNotEmpty() && !text.endsWith("\n")) "\n" else ""
            val bytes = (lead + missing.joinToString("\n") + "\n").toByteArray(Charsets.UTF_8)
            val ok = try {
                resolver.openOutputStream(uri, "wa")?.use { it.write(bytes) } != null
            } catch (_: Exception) { false }
            if (ok) merged = missing.size
        }

        // release the permission of a previously picked file
        prefs.getString(PREF_PICKED, null)?.let { Uri.parse(it) }?.takeIf { it != uri }?.let { old ->
            try {
                resolver.releasePersistableUriPermission(
                    old, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: Exception) {}
        }
        prefs.edit().putString(PREF_PICKED, uri.toString()).apply()

        val name = displayName(uri) ?: "the selected file"
        val entries = existing.size + merged
        return PickResult(
            true,
            "Now using \"$name\" as the history log ($entries entries).\n" +
                if (merged > 0) "$merged entries from the app's previous log were added to it." else "Downloads will be checked against it and added to it."
        )
    }

    /** Goes back to the app's own log in Downloads/XDownloader. The picked file is left as it is. */
    @Synchronized
    fun useDefault() {
        prefs.getString(PREF_PICKED, null)?.let { Uri.parse(it) }?.let { old ->
            try {
                resolver.releasePersistableUriPermission(
                    old, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: Exception) {}
        }
        prefs.edit().remove(PREF_PICKED).apply()
    }
}
