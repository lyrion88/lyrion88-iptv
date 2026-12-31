<img src="assets/icon.svg" width="64" height="64" alt="">

# Lyrion88 IPTV

Ein IPTV-Player mit Programmübersicht für Fire TV Sticks (Fire OS, Android), gebaut für die Bedienung mit der
Fernbedienung. Er spielt einen eigenen Xtream-Codes-Zugang ab.

*IPTV player with EPG for Fire TV sticks, for use with your own Xtream Codes account. The interface is in German.*

**Die App enthält keine Sender, Filme oder Zugänge und vermittelt auch keine.** Du brauchst einen eigenen Zugang bei einem
Anbieter, der die Inhalte rechtmäßig anbietet.

![Senderliste](docs/bilder/live.png)

## Was die App kann
- Live-TV, Filme und Serien mit den Kategorien des Anbieters, Suche, Favoriten und den letzten 10
- Programmübersicht (EPG) mit Zeitraster, Zuordnung auch von Hand
- Weiterschauen an der letzten Stelle, Staffeln und Folgen, nächste Folge
- Zwei Sender gleichzeitig, nebeneinander oder klein im Bild
- Tonspuren, Untertitel, Bildformat, Durchreichen an die Soundbar, eigene Dekoder für MP2, DTS und TrueHD
- Profile mit eigenem Verlauf
- Läuft mit 10.000 Sendern und 50.000 Titeln

![Programmübersicht](docs/bilder/epg.png)

Die Bilder zeigen erfundene Sender aus dem mitgelieferten Testserver.

## Geräte
Fire TV Sticks mit Fire OS 6 oder neuer. Entwickelt und geprüft auf dem Fire TV Stick 4K Max. Sticks mit Vega OS können keine
Android-Apps ausführen.

## Bauen und installieren
Voraussetzung: JDK 21 in `JAVA_HOME` und das Android SDK, eingetragen in `local.properties` als `sdk.dir`.

```sh
./gradlew :core:test :data:testDebugUnitTest :app:testDebugUnitTest
./gradlew :app:assembleRelease    # APK unter app/build/outputs/apk/release
adb install -r app/build/outputs/apk/release/app-release.apk
```

Die APK ist mit dem Debug-Schlüssel deines Rechners unterschrieben. Zum Weitergeben gehört ein eigener Schlüssel hinein.
Leistung immer mit dem Release-Build beurteilen, der Debug-Build ist deutlich langsamer.

Ohne Anbieter testen: [tools/mock-xtream](tools/mock-xtream/README.md).

## Abgleich zwischen mehreren Geräten (optional)
Ohne Server speichert die App alles auf dem Gerät. Ein Server ist hier nicht enthalten, [docs/SYNC.md](docs/SYNC.md)
beschreibt, was er können muss. Wer einen betreibt, kann dessen Namen vorgeben: `sync.server=sync.example.org` in
`local.properties` oder `-PsyncServer=…`. Sonst fragt die App danach.

## Lizenz
[GPL-3.0-or-later](LICENSE), ohne jede Gewährleistung. Du darfst die App nutzen, ändern und weitergeben. Wer sie weitergibt,
auch verändert, muss den Quellcode unter derselben Lizenz mitliefern. Grund ist auch der eingebaute Dekoder NextLib, der
selbst unter der GPL-3.0 steht. Alle fremden Bestandteile: [LICENSES/THIRD-PARTY.md](LICENSES/THIRD-PARTY.md).

Symbol, Banner und Profilbilder entstanden mit einem KI-Bildgenerator und stehen unter derselben Lizenz, soweit daran Rechte
bestehen. Veränderte Fassungen brauchen bitte einen eigenen Namen.

Das Projekt steht in keiner Verbindung zu Amazon. Fire TV ist eine Marke von Amazon.com, Inc. oder ihren verbundenen Unternehmen.
