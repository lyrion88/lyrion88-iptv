package app.iptvplayer.data.account

import app.iptvplayer.core.ProviderException
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** Ein gemeinsamer Client fuer alle Zugriffe auf den Anbieter. gzip und Weiterleitungen macht OkHttp selbst. */
object HttpClients {
    const val USER_AGENT = "IPTVPlayer/1.0"

    fun create(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().header("User-Agent", USER_AGENT).build())
        }
        .build()
}

/**
 * Laedt [url] und reicht den Inhalt an [read] weiter (auf einem Netzwerk-Thread). Wirft nur [ProviderException],
 * ohne Adresse in Meldung oder Ursache, und bricht die Anfrage ab, wenn die Coroutine abgebrochen wird.
 */
internal suspend fun <T> OkHttpClient.fetch(
    url: String,
    /** Beim Katalog betrifft ein Serverfehler nur die eine Liste, bei der Anmeldung den ganzen Zugang. */
    serverError: () -> ProviderException = { ProviderException.InvalidResponse() },
    read: (InputStream) -> T,
): T {
    // Request.url(String) wuerde die Adresse in seiner Fehlermeldung nennen.
    val address = url.toHttpUrlOrNull() ?: throw ProviderException.Unreachable()
    val call = newCall(Request.Builder().url(address).build())
    return suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(unreachable(e))
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    val result = response.use {
                        when {
                            it.code == 401 || it.code == 403 -> throw ProviderException.WrongCredentials()
                            it.code >= 500 -> throw serverError()
                            !it.isSuccessful -> throw ProviderException.InvalidResponse()
                            else -> read(it.body.byteStream())
                        }
                    }
                    continuation.resume(result)
                } catch (e: IOException) {
                    continuation.resumeWithException(unreachable(e))
                } catch (e: Throwable) {
                    continuation.resumeWithException(e)
                }
            }
        })
    }
}

// OkHttp nennt in seinen Meldungen den Host, deshalb bleibt nur die Art des Fehlers.
private fun unreachable(e: IOException) =
    ProviderException.Unreachable(IOException(e.javaClass.simpleName))
