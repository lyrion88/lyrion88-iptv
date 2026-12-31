package app.iptvplayer.tv.ui.common

import app.iptvplayer.core.DeviceSyncException
import app.iptvplayer.core.ProviderException
import app.iptvplayer.tv.SyncState
import app.iptvplayer.tv.update.UpdateNotice

fun ProviderException?.userMessage(): String = when (this) {
    null -> "Speichern fehlgeschlagen. Ist auf dem Gerät noch genug Platz frei?"
    is ProviderException.WrongCredentials -> "Benutzername oder Passwort stimmen nicht."
    is ProviderException.AccountInactive -> "Der Zugang ist abgelaufen oder gesperrt."
    is ProviderException.Unreachable -> "Der Server ist nicht erreichbar oder gestört. Adresse und Internetverbindung prüfen, sonst später erneut versuchen."
    is ProviderException.InvalidResponse -> "Der Server antwortet nicht wie ein Xtream-Zugang. Adresse und Port prüfen."
}

fun DeviceSyncException.userMessage(): String = when (this) {
    is DeviceSyncException.BadAddress -> "Diese Serveradresse geht nicht. Außerhalb des Heimnetzes muss sie mit https beginnen."
    is DeviceSyncException.Unreachable -> "Der Server für den Abgleich ist gerade nicht erreichbar. Änderungen gehen später hinaus."
    is DeviceSyncException.NotASyncServer -> "Unter dieser Adresse antwortet kein passender Server für den Abgleich."
    is DeviceSyncException.WrongCode -> "Der Code stimmt nicht oder ist abgelaufen. Bitte einen neuen holen."
    is DeviceSyncException.NeedsDeviceCode -> "Es gibt schon verbundene Geräte. Bitte dort einen Code mit 24 Ziffern holen."
    is DeviceSyncException.TooManyAttempts -> "Zu viele Versuche. Bitte eine Minute warten."
    is DeviceSyncException.PairingLocked -> "Von hier aus lassen sich gerade keine weiteren Geräte verbinden. Das ist in der Verwaltung des Servers so eingestellt."
    is DeviceSyncException.JoinClosed -> "Die Verbindung kam nicht zustande: am PC abgebrochen, abgelaufen oder falsch eingetippt."
    is DeviceSyncException.Revoked -> "Der Server kennt dieses Gerät nicht mehr. Bitte neu verbinden."
}

fun UpdateNotice.userMessage(): String = when (this) {
    UpdateNotice.Newest -> "Du hast die neueste Version."
    UpdateNotice.NoRelease -> "Auf dem Server liegt gerade keine App bereit."
    UpdateNotice.Unreachable -> "Der Server ist gerade nicht erreichbar. Bitte später erneut versuchen."
    UpdateNotice.NotAvailable -> "Der Server gibt die App gerade nicht heraus. Bitte erneut suchen."
    UpdateNotice.Damaged -> "Die heruntergeladene Datei ist beschädigt. Bitte erneut versuchen."
    UpdateNotice.NoSpace -> "Der Speicher reicht nicht. Bitte Platz schaffen und erneut versuchen."
    UpdateNotice.WrongPackage -> "Die Datei vom Server ist keine neuere Version dieser App."
    UpdateNotice.PermissionOpened ->
        "Erlaube Lyrion88 IPTV die Installation und wähle dann erneut „Jetzt installieren“. Geht die Seite nicht auf: " +
            "Einstellungen > Mein Fire TV > Entwickleroptionen > Unbekannte Apps installieren."
    UpdateNotice.PermissionMissing ->
        "Einstellungen > Mein Fire TV > Entwickleroptionen > Unbekannte Apps installieren > Lyrion88 IPTV erlauben"
    UpdateNotice.Aborted -> "Die Installation wurde abgebrochen."
    UpdateNotice.Signature ->
        "Diese Version lässt sich nicht über die installierte legen, sie ist anders unterschrieben."
    UpdateNotice.Blocked -> "Das Gerät lässt die Installation nicht zu."
    UpdateNotice.Failed -> "Die Installation hat nicht geklappt. Bitte erneut versuchen."
}

fun SyncState.Failed.userMessage(): String = when {
    !onlyEpg || reason == null -> reason.userMessage()
    reason is ProviderException.Unreachable -> "Das Programm ist beim Anbieter gerade nicht erreichbar. Sender und Titel sind aktuell."
    else -> "Der Anbieter liefert gerade kein lesbares Programm. Sender und Titel sind aktuell."
}
