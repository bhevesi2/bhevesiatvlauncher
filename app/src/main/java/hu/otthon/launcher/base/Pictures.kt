package hu.otthon.launcher.base

import hu.otthon.launcher.core.Scan
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.net.HttpURLConnection
import java.net.URL

object Pictures {
    /**
     * A picture made small as it is read, or whole when [maxW] is 0. Reading can only halve it, so
     * what is left well over the size is brought down after: to [maxW] with a little to spare for
     * a card that grows under the cursor, by the shorter side, so a picture cut to a square stays sharp.
     */
    fun decode(bytes: ByteArray, maxW: Int): Bitmap? {
        if (maxW <= 0) return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxW) sample *= 2
        val b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val short = minOf(b.width, b.height)
        if (short <= maxW * 1.3f) return b
        val by = maxW * 1.15f / short
        return Bitmap.createScaledBitmap(b, Math.round(b.width * by), Math.round(b.height * by), true).also { if (it !== b) b.recycle() }
    }

    /** A picture from the internet. Background thread. */
    fun web(url: String, maxW: Int, readMs: Int): Bitmap? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 4000
        c.readTimeout = readMs
        try {
            if (c.responseCode != 200) return null
            return decode(c.inputStream.use { Scan.read(it) }, maxW)
        } finally {
            c.disconnect()
        }
    }
}
