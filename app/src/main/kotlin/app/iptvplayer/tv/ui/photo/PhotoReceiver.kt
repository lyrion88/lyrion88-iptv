package app.iptvplayer.tv.ui.photo

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.iptvplayer.tv.ui.common.ActionButton
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private class Photo(val webp: ByteArray, val image: ImageBitmap)

private sealed interface Link {
    data object Starting : Link
    data object NoNetwork : Link
    class Open(val url: String) : Link
}

/** Vollbild. onImage bekommt ein fertiges quadratisches WebP, 256 px, höchstens 9000 Bytes. */
@Composable
fun PhotoReceiver(onImage: (ByteArray) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var link by remember { mutableStateOf<Link>(Link.Starting) }
    var photo by remember { mutableStateOf<Photo?>(null) }
    // Zählt hoch, wenn zu oft ein falscher Pfad kam: neuer Server, neuer Code.
    var generation by remember { mutableIntStateOf(0) }

    // Nur solange sichtbar. Alles hier läuft auf dem Haupt-Thread, so kann beim schnellen Wechsel nichts offen bleiben.
    LifecycleStartEffect(generation) {
        var server: ReceiverServer? = null
        val watch = scope.launch {
            var bound: String? = null
            while (true) {
                val address = lanAddress(context)
                if (server == null || address?.hostAddress != bound) {
                    server?.close()
                    bound = address?.hostAddress
                    server = address?.let {
                        try {
                            ReceiverServer(
                                it, PHONE_PAGE,
                                receive = { bytes ->
                                    val webp = toProfilePhoto(bytes)
                                    val image = webp?.let { data -> BitmapFactory.decodeByteArray(data, 0, data.size) }
                                    if (webp != null && image != null) photo = Photo(webp, image.asImageBitmap())
                                    image != null
                                },
                                onExhausted = { generation++ },
                            )
                        } catch (_: IOException) {
                            null
                        }
                    }
                    link = server?.let { Link.Open(it.url) } ?: Link.NoNetwork
                }
                // Netz weg, neu da oder andere Adresse.
                delay(3_000)
            }
        }
        onStopOrDispose {
            watch.cancel()
            server?.close()
            link = Link.Starting
        }
    }

    // Nur ein Zurück, das hier gedrückt wurde, gilt. Sonst zählt das Loslassen aus dem Bildschirm davor mit.
    val backDown = remember { BooleanArray(1) }
    BackHandler(onBack = onBack)
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .onKeyEvent {
                if (it.key != Key.Back) return@onKeyEvent false
                if (it.type == KeyEventType.KeyDown) {
                    backDown[0] = true
                } else if (it.type == KeyEventType.KeyUp && backDown[0]) {
                    backDown[0] = false
                    onBack()
                }
                true
            },
        contentAlignment = Alignment.Center,
    ) {
        val received = photo
        if (received == null) {
            Waiting(link, onBack)
        } else {
            Received(received.image, onUse = { onImage(received.webp) }, onAnother = { photo = null }, onBack)
        }
    }
}

@Composable
private fun Waiting(link: Link, onBack: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val scheme = MaterialTheme.colorScheme

    Row(
        Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 40.dp),
        horizontalArrangement = Arrangement.spacedBy(40.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Eigenes Bild vom Handy", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            if (link is Link.NoNetwork) {
                Text(
                    "Kein Heimnetz gefunden. Bitte den Fernseher mit dem WLAN oder per LAN-Kabel verbinden. " +
                        "Sobald die Verbindung steht, erscheint hier die Adresse.",
                    style = MaterialTheme.typography.bodyLarge,
                )
            } else {
                Text(
                    "1. Handy ins selbe WLAN wie den Fernseher bringen.\n" +
                        "2. QR-Code scannen oder Adresse im Browser eingeben.\n" +
                        "3. Foto wählen und senden.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = scheme.onSurfaceVariant,
                )
                Text(
                    (link as? Link.Open)?.url?.removePrefix("http://") ?: "Adresse wird vorbereitet …",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = scheme.primary,
                )
            }
            ActionButton("Abbrechen", onBack, Modifier.padding(top = 8.dp).focusRequester(focus))
        }
        if (link is Link.Open) QrCode(link.url, Modifier.size(280.dp).clip(RoundedCornerShape(12.dp)))
    }
}

@Composable
private fun Received(image: ImageBitmap, onUse: () -> Unit, onAnother: () -> Unit, onBack: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Text(
            "Bild angekommen",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        Image(image, contentDescription = "Empfangenes Bild", Modifier.size(280.dp).clip(RoundedCornerShape(16.dp)))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ActionButton("Übernehmen", onUse, Modifier.focusRequester(focus))
            ActionButton("Anderes Foto", onAnother)
            ActionButton("Abbrechen", onBack)
        }
    }
}
