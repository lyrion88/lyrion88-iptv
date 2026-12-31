package app.iptvplayer.tv.ui.photo

internal const val PHOTO_SIZE = 256
internal const val MAX_PHOTO_BYTES = 9000

private const val MIN_SIDE = 16
private const val MAX_SIDE = 8192
private const val MAX_PIXELS = 40_000_000L
private const val MAX_DECODED_PIXELS = 4_000_000L

internal fun isAcceptableSize(width: Int, height: Int): Boolean =
    width in MIN_SIDE..MAX_SIDE && height in MIN_SIDE..MAX_SIDE && width.toLong() * height <= MAX_PIXELS

/** Zweierpotenz für BitmapFactory: die kurze Seite bleibt mindestens so groß wie das Ziel, außer es wird zu viel. */
internal fun sampleSize(width: Int, height: Int): Int {
    var sample = 1
    while (minOf(width, height) / (sample * 2) >= PHOTO_SIZE) sample *= 2
    while ((width / sample).toLong() * (height / sample) > MAX_DECODED_PIXELS) sample *= 2
    return sample
}
