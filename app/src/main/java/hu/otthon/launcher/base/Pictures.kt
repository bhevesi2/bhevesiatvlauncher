package hu.otthon.launcher.base

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.net.HttpURLConnection
import java.net.URL

object Pictures {
    /** A picture made small as it is read: roughly [maxW] pixels wide, or whole when that is 0. */
    fun decode(bytes: ByteArray, maxW: Int): Bitmap? {
        if (maxW <= 0) return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxW) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    /** A picture from the internet. Background thread. */
    fun web(url: String, maxW: Int, readMs: Int): Bitmap? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 4000
        c.readTimeout = readMs
        try {
            if (c.responseCode != 200) return null
            return decode(c.inputStream.use { it.readBytes() }, maxW)
        } finally {
            c.disconnect()
        }
    }
}
