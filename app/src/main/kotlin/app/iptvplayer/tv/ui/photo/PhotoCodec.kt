package app.iptvplayer.tv.ui.photo

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import java.io.ByteArrayOutputStream

private val SIZES = intArrayOf(PHOTO_SIZE, 224, 192, 160, 128, 96, 64)
private val QUALITIES = intArrayOf(90, 80, 70, 60, 50, 40, 30, 20)

/** Was auch immer das Handy schickt: ein quadratisches WebP bis [MAX_PHOTO_BYTES] oder null. Nicht auf dem Haupt-Thread. */
internal fun toProfilePhoto(source: ByteArray): ByteArray? = try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(source, 0, source.size, bounds)
    if (!isAcceptableSize(bounds.outWidth, bounds.outHeight)) {
        null
    } else {
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight) }
        BitmapFactory.decodeByteArray(source, 0, source.size, options)?.let(::encode)
    }
} catch (_: Exception) {
    null
} catch (_: OutOfMemoryError) {
    null
}

private fun encode(decoded: Bitmap): ByteArray? {
    val side = minOf(decoded.width, decoded.height)
    val left = (decoded.width - side) / 2
    val top = (decoded.height - side) / 2
    val crop = Rect(left, top, left + side, top + side)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    @Suppress("DEPRECATION")
    val format = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
    val out = ByteArrayOutputStream(MAX_PHOTO_BYTES * 4)
    for (size in SIZES) {
        val square = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        Canvas(square).drawBitmap(decoded, crop, Rect(0, 0, size, size), paint)
        for (quality in QUALITIES) {
            out.reset()
            if (square.compress(format, quality, out) && out.size() <= MAX_PHOTO_BYTES) return out.toByteArray()
        }
    }
    return null
}

/** Ein fertiges Profilbild, etwa von einem anderen Geraet. null, wenn es groesser ist, als [toProfilePhoto] je liefert. */
internal fun decodeProfilePhoto(bytes: ByteArray): Bitmap? {
    if (bytes.size > MAX_PHOTO_BYTES) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth !in 1..PHOTO_SIZE || bounds.outHeight !in 1..PHOTO_SIZE) return null
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
}
