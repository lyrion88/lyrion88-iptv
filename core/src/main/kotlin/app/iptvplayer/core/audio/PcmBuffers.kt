package app.iptvplayer.core.audio

import java.nio.ByteBuffer

/*
 * PCM zwischen ByteBuffer (in dessen Byte-Reihenfolge) und Float. Zugriff ueber den Index,
 * damit je Puffer nichts angelegt wird. [at] ist die Stelle in Bytes.
 */

fun ByteBuffer.readPcm16(at: Int, into: FloatArray, samples: Int) {
    for (i in 0 until samples) into[i] = getShort(at + i * 2) / 32768f
}

fun ByteBuffer.writePcm16(at: Int, from: FloatArray, samples: Int) {
    for (i in 0 until samples) {
        val value = from[i] * 32768f
        val rounded = (if (value >= 0) value + 0.5f else value - 0.5f).toInt()
        putShort(at + i * 2, rounded.coerceIn(-32768, 32767).toShort())
    }
}

fun ByteBuffer.readPcmFloat(at: Int, into: FloatArray, samples: Int) {
    for (i in 0 until samples) into[i] = getFloat(at + i * 4)
}

fun ByteBuffer.writePcmFloat(at: Int, from: FloatArray, samples: Int) {
    for (i in 0 until samples) putFloat(at + i * 4, from[i])
}
