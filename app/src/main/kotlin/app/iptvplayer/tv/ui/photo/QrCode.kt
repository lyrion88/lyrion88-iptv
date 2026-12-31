package app.iptvplayer.tv.ui.photo

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder

/** Ringsum frei, sonst finden manche Kameras den Code nicht. */
private const val QUIET = 4

@Composable
internal fun QrCode(text: String, modifier: Modifier = Modifier) {
    val matrix = remember(text) { Encoder.encode(text, ErrorCorrectionLevel.M).matrix }
    Canvas(modifier.background(Color.White).semantics { contentDescription = "QR-Code zur Adresse" }) {
        // Ganze Pixel je Feld, damit keine Ritzen entstehen.
        val cell = (size.minDimension / (matrix.width + 2 * QUIET)).toInt().toFloat()
        val start = ((size.minDimension - cell * matrix.width) / 2).toInt().toFloat()
        for (y in 0 until matrix.height) {
            for (x in 0 until matrix.width) {
                if (matrix[x, y].toInt() == 1) {
                    drawRect(Color.Black, Offset(start + x * cell, start + y * cell), Size(cell, cell))
                }
            }
        }
    }
}
