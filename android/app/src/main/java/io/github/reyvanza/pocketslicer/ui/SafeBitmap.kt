package io.github.reyvanza.pocketslicer.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory

object SafeBitmap {
    const val MAX_PIXELS = 4_000_000L

    fun sampleSize(width: Int, height: Int, maxPixels: Long = MAX_PIXELS): Int {
        if (width <= 0 || height <= 0) return 0
        var sample = 1
        while ((width.toLong() / sample) * (height.toLong() / sample) > maxPixels) sample *= 2
        return sample
    }

    fun decode(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val sample = sampleSize(bounds.outWidth, bounds.outHeight)
        if (sample == 0 || sample > 64) return null
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return try {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        } catch (e: OutOfMemoryError) {
            null
        }
    }
}
