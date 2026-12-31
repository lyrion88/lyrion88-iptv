# Abgleich zwischen den Geräten

Ein kleiner eigener Server verbindet die Geräte eines Haushalts: Zugang beim Anbieter, Profile, Verlauf mit Stellen,
Favoriten, EPG-Zuordnungen und Einstellungen. Ein neues Gerät braucht nur einen Code. Jedes Gerät behält alles auch
selbst und läuft ohne Server weiter; Änderungen gehen später hinaus.

Der Server sieht nur Verschlüsseltes. Den Schlüssel haben allein die Geräte.

Ein Server kann mehrere Haushalte tragen, etwa den eigenen und den der Eltern. Jeder hat eigene Geräte, Einträge,
Nummern, Codes und einen eigenen Schlüssel. Ein Gerät merkt davon nichts: Token und Code gehören zu genau einem Haushalt.

## Was der Server speichert
Einträge aus `key` (undurchsichtig), `updatedAtMs` und `data` (undurchsichtig).

- Alles JSON, UTF-8, Zeiten in Millisekunden seit 1970. Unbekannte Felder ignorieren beide Seiten.
- Je `key` gilt die neueste Änderung. Bei Gleichstand bleibt, was der Server hat. Zeiten in der Zukunft setzt der Server
  auf seine Uhr, sonst gewänne ein Gerät mit falscher Uhr für immer.
- Jede angenommene Änderung bekommt eine fortlaufende Nummer. Der `cursor` ist die höchste Nummer, die ein Gerät kennt.
- Gelöscht wird nichts, auch eine Löschung ist ein Eintrag.

## Schnittstelle
Fehler: passender HTTP-Status und `{"error": "<kennung>"}`. Alles außer `health`, `pair` und `join` braucht
`Authorization: Bearer <token>`, sonst 401 `unauthorized`.

### `GET /v1/health`
`{"service": "iptv-sync", "protocol": 2}`

### `POST /v1/pair`
`{"code": "12345678", "deviceName": "Wohnzimmer"}` → `{"token": "...", "deviceId": "...", "keyBox": "..."}`

Der Code hat 8 Ziffern, gilt 15 Minuten und einmal. `keyBox` stammt von dem Gerät, das den Code geholt hat. Bei einem
Code von der Kommandozeile kann sie `null` sein, dann legt das Gerät einen neuen Haushalt an. Hat der Server schon Einträge,
könnte es sie nicht lesen: 409 `needs_device_code`, der Code bleibt gültig.

Falsch oder abgelaufen: 403 `invalid_code`. Zu viele Versuche: 429 `too_many_attempts`. `deviceName` 1 bis 40 Zeichen.

### `POST /v1/join`
Verbinden mit vier Ziffern: Das neue Gerät zeigt sie, am Rechner werden sie eingetippt. Der Rechner öffnet vorher für
einen Haushalt ein Fenster von 15 Minuten, darin wird genau eine Anfrage angenommen. Gibt es kein offenes Fenster: 403
`not_open`. Hat sich schon ein Gerät gemeldet: 409 `busy`, dann muss am Rechner ein neues Fenster auf.

1. `{"commit": "...", "deviceName": "Wohnzimmer"}` → `{"joinId": "...", "expiresAtMs": 0}`. `joinId` ist nur dem Gerät
   bekannt.
2. `{"joinId": "..."}`, jede Sekunde, beantwortet den Stand:
   - `{"status": "waiting"}`
   - `{"status": "offer", "publicKey": "...", "nonce": "..."}`: Schlüssel und Zufallswert des Rechners
   - `{"status": "revealed"}`: Das Gerät hat geantwortet, die Zahl ist noch nicht eingetippt
   - `{"status": "done", "token": "...", "deviceId": "...", "keyBox": "..."}`: einmal, danach ist die Anfrage weg
3. `{"joinId": "...", "publicKey": "...", "nonce": "..."}` nach `offer` und nur einmal → `{"status": "revealed"}`. Jetzt
   zeigt das Gerät die vier Ziffern. Nicht nach `offer`: 409 `conflict`.

Abgelaufen, abgebrochen, abgelehnt oder unbekannt: 403 `closed`. Kennt der Server das Verfahren nicht, antwortet er 401
oder 404. `commit` und `nonce` haben 43 Zeichen, `publicKey` 87.

### `GET /v1/app` und `GET /v1/app/file`
Die App, die der Haushalt gerade verwenden soll: `{"versionCode": 62, "versionName": "0.2.62", "size": 0, "sha256": "..."}`,
`sha256` in Hexziffern. `file` liefert die APK. Liegt keine bereit: 404 `not_found`.

Android nimmt eine Aktualisierung nur mit derselben Unterschrift an. Ein übernommener Server kann einem Gerät, auf dem die
App schon ist, also keine fremde unterschieben. Für die erste Installation gilt das nicht: Da nimmt Android jede APK.

### `GET /app/<sechs Ziffern>`
Dieselbe APK ohne Token für die erste Installation, etwa mit der App „Downloader“. Die Ziffern gibt der Rechner aus, sie
gelten 48 Stunden. Sonst 404; bei zu vielen Fehlversuchen 429. Hier muss man dem Server vertrauen, siehe oben.

### `POST /v1/pair-codes`
Ein verbundenes Gerät holt einen Code für das nächste: `{"keyBox": "..."}` → `{"code": "12345678", "expiresAtMs": 0}`

Der Haushalt kann das abschalten, dann stellt nur noch der eigene Rechner Codes aus: 403 `pairing_locked`.

`keyBox`: 1 bis 512 Zeichen aus `A-Z a-z 0-9 - _`. Der Server löscht sie mit dem Code.

### `POST /v1/sync`
```json
{"cursor": 0, "entries": [{"key": "...", "updatedAtMs": 0, "data": "..."}]}
```
Antwort: `{"cursor": 17, "more": false, "entries": [...]}` mit allem, was neuer als der gesendete `cursor` ist, auch den
eben angenommenen eigenen Änderungen, in der Reihenfolge der Nummern. Eine Antwort trägt höchstens 500 Einträge und
rund 1 MiB, aber mindestens einen; bei `more: true` fragt das Gerät mit dem neuen `cursor` gleich weiter. Eine Anfrage
trägt höchstens 500 Einträge und 1 MiB, sonst 413 `too_large`. Formfehler: 400 `invalid`, dann wird nichts übernommen.
Ist der Platz auf dem Server erschöpft (64 MiB), kommt 507 `full`, und auch dann wird nichts übernommen.

Das Gerät verwirft Antworten über 4 MiB und `more: true` ohne höheren `cursor`.

`key`: 1 bis 64 Zeichen, `data`: 1 bis 16384 Zeichen, beide aus `A-Z a-z 0-9 - _`. `cursor` und `updatedAtMs`: ganze
Zahlen ab 0.

## Verschlüsselung
Base64url ohne Auffüllung. Der Haushaltsschlüssel `K` sind 32 zufällige Bytes.

- `key` = Base64url(HMAC-SHA256(HMAC-SHA256(`K`, `iptv-sync key`), Art und Kennung, mit Zeilenumbruch verbunden))
- `data` = Base64url(IV ‖ AES-256-GCM(HMAC-SHA256(`K`, `iptv-sync data`), Inhalt)), IV 12 Bytes, dazu `key` als
  zusätzlich gesicherte Daten, damit der Server keine Einträge vertauschen kann
- `keyBox` = Base64url(Salz ‖ IV ‖ AES-256-GCM(PBKDF2-HMAC-SHA1(Geheimziffern, Salz, 50.000 Runden), `K`)), Salz 16 Bytes

Die 16 Geheimziffern würfelt das Gerät und hängt sie an den Code des Servers. Das ergibt die 24 Ziffern, die das neue
Gerät braucht; der Server erfährt nur die ersten 8. Sechzehn, weil ein übernommener Server die `keyBox` mitschneiden und
ohne Zeitdruck durchprobieren könnte: Zwölf wären mit einer Grafikkarte in Wochen geschafft. (SHA1, weil Android 7
PBKDF2 mit SHA256 nicht kennt.) Zu Geheimziffern gehört immer eine `keyBox`, fehlt sie, bricht das Gerät ab.

Was ein übernommener Server trotzdem kann: Einträge zurückhalten, löschen oder einen alten Stand noch einmal ausliefern,
denn `updatedAtMs` ist nicht gesichert. Lesen, fälschen oder vertauschen kann er sie nicht.

Bei `join` handeln Gerät (G) und Rechner (R) den Schlüssel selbst aus. Beide würfeln ein Schlüsselpaar auf P-256
(`publicKey` = Punkt unkomprimiert, 65 Bytes) und einen Zufallswert (`nonce`, 32 Bytes). `H` ist SHA-256.

- `commit` = Base64url(H(`iptv-sync commit` ‖ publicKey_G ‖ nonce_G))
- `V` = H(`iptv-sync join` ‖ publicKey_G ‖ nonce_G ‖ publicKey_R ‖ nonce_R)
- die vier Ziffern = (die ersten 6 Bytes von H(`iptv-sync number` ‖ V), höchstes Byte zuerst) modulo 10000, mit Nullen
  aufgefüllt
- `keyBox` = Base64url(IV ‖ AES-256-GCM(HMAC-SHA256(V, x-Koordinate des gemeinsamen Punkts), `K`))

R prüft `commit` und beide Seiten, dass der fremde Punkt auf der Kurve liegt. Der Rechner gibt die `keyBox` erst heraus,
wenn die eingetippte Zahl stimmt. Weil G sich mit `commit` festlegt, bevor es den Wert von R kennt, und R nur eine Anfrage
je Fenster beantwortet, kann sich ein übernommener Server nicht durch Probieren dazwischensetzen: Er hat einen Versuch
mit 1 zu 10.000. Aus Mitgeschnittenem ist auch später nichts zu errechnen. Umgekehrt könnte er dem Gerät einen eigenen
Schlüssel geben, deshalb fragt ein Gerät, das schon einen Zugang hat, vor dem Übernehmen nach, ob der Rechner die
Verbindung meldet.

Statt eines Geräts kann auch ein Rechner den Schlüssel aufbewahren, Codes mit `keyBox` ausstellen und Einträge schreiben,
etwa Zugang und Profile von zentraler Stelle. Er dient zugleich als Sicherung: Haben alle den Schlüssel verloren, sind die Einträge unlesbar, und es hilft nur ein leerer Server.

## Inhalt
Ein JSON-Objekt mit `type` und den Feldern der Art. In `key` stecken die mit * markierten, in dieser Reihenfolge.

| `type` | Felder |
|---|---|
| `profile` | `id`*, `name`, `color`, `avatar` (Name einer Figur, `own` für ein eigenes Bild oder `null`), `createdAtMs`, `deleted` |
| `watch` | `profileId`*, `source`*, `kind`* (`Channel`, `Movie`, `Episode`), `id`*, `title`, `subtitle`, `imageUrl`, `parentId`, `positionMs`, `durationMs` |
| `favorite` | `profileId`*, `source`*, `kind`* (`Live`, `Movie`, `Series`), `id`*, `favorite` |
| `shared` | `kind`* (`Account`, `Setting`, `EpgChoice`, `Avatar`), `id`*, `value` (Text, `null` für gelöscht) |

`source` nennt den Anbieter eines Titels. Solange die App nur einen kennt, ist es `main`. Einträge zu gelöschten Profilen
verwirft jedes Gerät selbst. Eigene Bilder haben höchstens 256 × 256 Pixel und 9000 Bytes. Arten, die ein Gerät nicht kennt, überspringt es. Ein Gerät übernimmt einen Eintrag, wenn
es dazu keine eigene, neuere und noch nicht gesendete Änderung hat.

## Ablauf in der App
Senden kurz nach jeder Änderung, der Player speichert die Stelle alle 10 s. Holen beim Start, bei der Rückkehr in die App,
beim Profilwechsel, beim Öffnen eines Titels und sonst alle 20 s, solange die App offen ist.
Das vorgegebene erste Profil heißt auf jedem Gerät `default` und verschmilzt deshalb beim ersten Abgleich. Was ein
Gerät schon vor dem Verbinden hatte und nie ausdrücklich geändert wurde, geht mit Zeit 0 hinaus und überschreibt nichts.
Ton-Dekoder, Klang und Bildrate bleiben je Gerät, sie hängen am Fernseher.
