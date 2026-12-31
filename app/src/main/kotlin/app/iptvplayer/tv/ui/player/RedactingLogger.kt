package app.iptvplayer.tv.ui.player

import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.common.util.Log as MediaLog

private val address = Regex("""[a-zA-Z][a-zA-Z0-9+.\-]*://[^\s"']+""")
private val xtreamPath = Regex("""/(live|movie|series)/[^\s"']+""")

/** Stream-Adressen enthalten Benutzer und Passwort. */
internal fun redact(text: String): String = xtreamPath.replace(address.replace(text, "<Adresse>"), "<Pfad>")

/** ExoPlayer protokolliert Fehler samt Ausnahmen, deren Texte Adressen enthalten koennen. */
@OptIn(UnstableApi::class)
internal object RedactingLogger : MediaLog.Logger {
    fun install() = MediaLog.setLogger(this)

    override fun d(tag: String, message: String, throwable: Throwable?) {
        Log.d(tag, line(message, throwable))
    }

    override fun i(tag: String, message: String, throwable: Throwable?) {
        Log.i(tag, line(message, throwable))
    }

    override fun w(tag: String, message: String, throwable: Throwable?) {
        Log.w(tag, line(message, throwable))
    }

    override fun e(tag: String, message: String, throwable: Throwable?) {
        Log.e(tag, line(message, throwable))
    }

    // Von Ausnahmen nur Art und HTTP-Code, nie ihren Text.
    private fun line(message: String, throwable: Throwable?): String {
        val causes = generateSequence(throwable) { it.cause }.take(5).joinToString(" <- ") {
            val code = (it as? HttpDataSource.InvalidResponseCodeException)?.responseCode
            it.javaClass.simpleName + (code?.let { c -> " $c" } ?: "")
        }
        return redact(if (causes.isEmpty()) message else "$message [$causes]")
    }
}
