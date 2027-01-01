package hu.otthon.launcher.base

import java.net.HttpURLConnection

/**
 * Connections used again: Home Assistant and Magnus are asked every few seconds, and a new
 * connection for every question costs both sides more than the question itself.
 */
object Net {
    /**
     * Called before the first request of a process. An idle connection is kept for a short while
     * only: one left from before the TV slept would look alive and swallow the next question.
     */
    fun prepare() {
        System.setProperty("http.keepAliveDuration", "15000")
    }

    /** The end of a request: its connection waits for the next one when the answer was read to its end ([whole]), and is closed otherwise. */
    fun done(c: HttpURLConnection, whole: Boolean) {
        if (!whole) c.disconnect()
    }
}
