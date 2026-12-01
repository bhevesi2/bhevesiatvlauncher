package hu.otthon.launcher.core

import org.json.JSONObject
import java.time.OffsetDateTime

/** A release on GitHub: its name ("build-136"), the minute it was published and its APK's address. */
data class Release(val name: String, val minute: Long, val apk: String) {
    companion object {
        /** From GitHub's answer about a release; null when it has no APK. */
        fun from(o: JSONObject): Release? {
            val assets = o.optJSONArray("assets") ?: return null
            var apk: String? = null
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                if (a.optString("name").endsWith(".apk")) apk = a.optString("browser_download_url")
            }
            val published = OffsetDateTime.parse(o.optString("published_at")).toInstant().toEpochMilli() / 60_000L
            return Release(o.optString("name").ifBlank { o.optString("tag_name") }, published, apk ?: return null)
        }
    }
}

/**
 * Whether a release is newer than what is installed: a higher build number ("Build 136" against
 * version 0.1.135); only when a number cannot be read, published more than 15 minutes after this build.
 */
object Releases {
    fun isNewer(installedName: String?, installedMinute: Long, r: Release): Boolean {
        val mine = buildNumber(installedName?.substringAfterLast('.'))
        val theirs = buildNumber(r.name)
        return if (mine != null && theirs != null) theirs > mine else isNewer(installedMinute, r)
    }

    /** The build number in "Build 136" or "136". */
    fun buildNumber(s: String?): Int? = s?.let { Regex("(\\d+)\\s*$").find(it.trim())?.groupValues?.get(1)?.toIntOrNull() }

    fun isNewer(installedMinute: Long, r: Release): Boolean = r.minute > installedMinute + 15
}
