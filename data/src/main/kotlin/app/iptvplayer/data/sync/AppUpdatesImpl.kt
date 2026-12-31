package app.iptvplayer.data.sync

import app.iptvplayer.core.AppRelease
import app.iptvplayer.core.AppUpdateException
import app.iptvplayer.core.AppUpdates
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONException
import org.json.JSONObject

private const val MAX_SIZE = 200L * 1024 * 1024
private const val MAX_ANSWER = 16L * 1024
private const val MAX_NAME = 40
private val SHA256 = Regex("[0-9a-fA-F]{64}")

/** Holt die App vom Server des Abgleichs. [access] liefert Adresse und Token, null ohne Verbindung. */
class AppUpdatesImpl internal constructor(
    client: OkHttpClient,
    private val access: suspend () -> Pair<String, String>?,
) : AppUpdates {
    constructor(devices: DeviceSyncImpl, client: OkHttpClient) : this(client, devices::access)

    // Ohne Frist für den ganzen Aufruf: die App ist groß, die Leitung vielleicht langsam.
    private val http = client.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        // Sonst ginge das Token an die Adresse, auf die umgeleitet wird.
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    override suspend fun latest(): AppRelease? {
        val call = call("app") ?: return null
        return run(call) { response ->
            when {
                response.code >= 500 -> throw AppUpdateException.Unreachable()
                response.code != 200 -> null
                response.body.source().request(MAX_ANSWER + 1) -> null
                else -> parse(response.body.source().readUtf8())
            }
        }
    }

    override suspend fun download(release: AppRelease, target: File, onProgress: (Float) -> Unit) {
        try {
            val call = call("app/file") ?: throw AppUpdateException.NotAvailable()
            run(call) { response ->
                when (response.code) {
                    200 -> save(response, release, target, onProgress)
                    401, 404 -> throw AppUpdateException.NotAvailable()
                    else -> throw AppUpdateException.Unreachable()
                }
            }
        } catch (e: Throwable) {
            target.delete()
            throw e
        }
    }

    private suspend fun call(path: String): Call? {
        val (address, token) = access() ?: return null
        val url = "$address/v1/$path".toHttpUrlOrNull() ?: return null
        return http.newCall(Request.Builder().url(url).header("Authorization", "Bearer $token").build())
    }

    /** Liest blockierend. Ein Abbruch der Coroutine bricht auch [call] ab, sonst liefe das Laden zu Ende. */
    private suspend fun <T> run(call: Call, read: suspend (Response) -> T): T = coroutineScope {
        val canceller = launch {
            try {
                awaitCancellation()
            } finally {
                call.cancel()
            }
        }
        try {
            withContext(Dispatchers.IO) {
                try {
                    call.execute().use { read(it) }
                } catch (_: IOException) {
                    ensureActive()
                    // Die Meldung von OkHttp nennt den Host.
                    throw AppUpdateException.Unreachable()
                }
            }
        } finally {
            canceller.cancel()
        }
    }

    private suspend fun save(response: Response, release: AppRelease, target: File, onProgress: (Float) -> Unit) {
        val digest = MessageDigest.getInstance("SHA-256")
        val input = response.body.byteStream()
        val output = writing { target.outputStream() }
        var total = 0L
        var percent = -1
        output.use {
            val buffer = ByteArray(64 * 1024)
            while (true) {
                coroutineContext.ensureActive()
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > release.size) throw AppUpdateException.Damaged()
                digest.update(buffer, 0, read)
                writing { output.write(buffer, 0, read) }
                val now = (total * 100 / release.size).toInt()
                if (now != percent) {
                    percent = now
                    onProgress(total.toFloat() / release.size)
                }
            }
        }
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        if (total != release.size || !hash.equals(release.sha256, ignoreCase = true)) throw AppUpdateException.Damaged()
    }

    private inline fun <T> writing(block: () -> T): T = try {
        block()
    } catch (_: IOException) {
        throw AppUpdateException.Storage()
    }

    private fun parse(text: String): AppRelease? {
        val json = try {
            JSONObject(text)
        } catch (_: JSONException) {
            return null
        }
        val versionCode = json.whole("versionCode")?.takeIf { it in 1..Int.MAX_VALUE } ?: return null
        val size = json.whole("size")?.takeIf { it in 1..MAX_SIZE } ?: return null
        val versionName = (json.opt("versionName") as? String)?.takeIf { it.isNotBlank() && it.length <= MAX_NAME }
            ?: return null
        val sha256 = (json.opt("sha256") as? String)?.takeIf(SHA256::matches) ?: return null
        return AppRelease(versionCode.toInt(), versionName, size, sha256)
    }

    /** null auch für Zahlen als Text oder mit Nachkommastellen, die org.json sonst umwandelt. */
    private fun JSONObject.whole(name: String): Long? = when (val value = opt(name)) {
        is Int -> value.toLong()
        is Long -> value
        else -> null
    }
}
