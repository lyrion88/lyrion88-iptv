package app.iptvplayer.tv

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import app.iptvplayer.tv.ui.AppRoot
import app.iptvplayer.tv.ui.common.allowKeyboard
import app.iptvplayer.tv.ui.player.preferUsualRate
import app.iptvplayer.tv.ui.theme.AppTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.allowKeyboard(false)
        val services = (application as IptvApplication).services
        if (services.playerDefaults.matchScreenRate) window.preferUsualRate()
        setContent { AppTheme { AppRoot(services) } }
    }

    /** Auf einer Tastatur, auch der des Emulators, ist Esc das Zurück. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_ESCAPE) return super.dispatchKeyEvent(event)
        return super.dispatchKeyEvent(
            KeyEvent(
                event.downTime, event.eventTime, event.action, KeyEvent.KEYCODE_BACK, event.repeatCount,
                event.metaState, event.deviceId, event.scanCode, event.flags, event.source,
            ),
        )
    }
}
