package app.iptvplayer.tv.ui.epg

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.iptvplayer.core.Channel
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private const val LOGO_PX = 96
private const val MAX_LOGOS = 60

/** Logos fuer das gezeichnete Raster. Was fehlt oder nicht laedt, bleibt die Farbkachel. */
internal class LogoCache(private val context: Context) {
    private val images = mutableStateMapOf<String, ImageBitmap>()

    operator fun get(channelId: String): ImageBitmap? = images[channelId]

    suspend fun load(channels: List<Channel>) = coroutineScope {
        if (images.size > MAX_LOGOS) images.keys.retainAll(channels.mapTo(HashSet()) { it.id })
        for (channel in channels) {
            val url = channel.logoUrl
            if (url == null || channel.id in images) continue
            launch {
                val request = ImageRequest.Builder(context).data(url).size(LOGO_PX).build()
                val result = SingletonImageLoader.get(context).execute(request)
                if (result is SuccessResult) images[channel.id] = result.image.toBitmap().asImageBitmap()
            }
        }
    }
}
