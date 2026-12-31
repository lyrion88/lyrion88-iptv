# Mock-Xtream-Server

Testserver ohne echten Anbieter. Nur Node.js und ffmpeg, keine Pakete.

```sh
node tools/mock-xtream/server.js [--port 8090] [--scale small|large] [--max-connections 2] [--scenario ok]
node --test tools/mock-xtream/test.js
```

Zugang: `demo` / `demo`. Der Server hört auf 127.0.0.1, im Emulator: `http://10.0.2.2:8090`.
ffmpeg aus dem Suchpfad oder aus der Umgebungsvariable `FFMPEG`. Beim ersten Start entstehen die
Testclips in `media/` (etwa 20 s, 90 MB). Zum Neuerzeugen den Ordner löschen.

## Adressen
- `/player_api.php?username=demo&password=demo[&action=…]`
- `/xmltv.php?username=demo&password=demo` (gzip, wenn angefragt)
- `/live/demo/demo/{id}.ts` und `.m3u8`, `/movie/demo/demo/{id}.{mp4|mkv}`, `/series/demo/demo/{id}.{mp4|mkv}`
- `/img/{logo|poster|backdrop|still}/{id}.png` (jede Nummer mit Rest 5 bei Teilung durch 11 fehlt)
- `/_control?scenario=X`, `/_control/status`
- `/_control?failChannel=ID:STATUS` lässt nur diesen Sender mit dem Status antworten (`ID:0` hebt auf, `0` alle)
- `/_control?drop=ID` kappt die offene TS-Verbindung des Senders (`0` alle)
- `/_control?hlsOnly=1` weist `.ts`-Live-Adressen mit 403 ab, `allowed_output_formats` ist dann `["m3u8"]`
- `/_control/status?log` liefert die Liste der Anfragen statt nur ihrer Zahl

## Sender
Das Testbild hängt von der Nummer ab, `(stream_id - 1) % 6`:

| Rest | Inhalt |
|---|---|
| 0 | H.264 + AAC |
| 1 | H.264, zwei AAC-Tonspuren (deu 440 Hz, eng 880 Hz) |
| 2 | H.264 1080i + MP2 |
| 3 | H.264 + AC3 |
| 4 | HEVC + AAC (invertiertes Bild) |
| 5 | H.264 + AAC + DVB-Untertitel |

Filme und Folgen sind derselbe 12-Minuten-Clip (MP4 oder MKV): Zeitanzeige, Ton deu/eng, Untertitel deu.

## Kanaltest 5.1
Sender und Film „Kanaltest 5.1“ (beide `stream_id` 90001, am Ende der ersten Kategorie, ohne EPG) haben echten
5.1-Ton in AAC, der Film läuft 2 Minuten:

| Kanal | Ton | Pegel |
|---|---|---|
| vorne links / rechts | 300 / 500 Hz | -12 dBFS |
| Center | 800 Hz | -28 dBFS (absichtlich leise) |
| LFE | 60 Hz | -14 dBFS |
| hinten links / rechts | 1100 / 1500 Hz | -14 dBFS |

Zum Hören: Bei „Stereo“ liegen 300 und 1100 Hz nur links, 500 und 1500 Hz nur rechts, 800 Hz in der Mitte,
die 60 Hz entfallen. „Sprache verständlicher“ macht die 800 Hz deutlich lauter.

## EPG
Nach `(stream_id - 1) % 20`: 0 ohne EPG, 1 Kennung ohne XMLTV-Eintrag, 2 `epg_channel_id` leer und
3 Kennung weicht ab (beide nur über `display-name` zuzuordnen), sonst passende Kennung.
`get_short_epg` liefert bei passender Kennung Sendungen und bei 1, damit sich das Ersatzprogramm testen lässt.
Zwei Kanäle `zusatz-….de` stehen nur im XMLTV und passen zu keinem Sender.
`/_control/status` zählt die Abrufe unter `shortEpgRequests`.

## Szenarien
| Name | Verhalten |
|---|---|
| `ok` | normal |
| `wrong-password` | `auth: 0`, Streams und XMLTV 401 |
| `expired` | Status `Expired`, Streams 403 |
| `html-error` | alles 200 mit HTML |
| `http-500` | alles 500 |
| `slow` | jede Antwort 3 s verzögert |
| `drop-stream` | Live-Stream bricht nach 10 s ab (gilt für neu geöffnete) |
| `empty` | leere Listen, XMLTV ohne Sender |
| `offline-epg` | XMLTV 404 |

## Verbindungsgrenze
Ist sie erreicht, antworten Streams mit 403. Jeder TS-Stream zählt einzeln. Anfragen auf denselben Film
zählen als eine Verbindung (Spulen). HLS kennt kein Verbindungsende: ein Sender bleibt nach dem letzten
Abruf noch 6 s belegt, schnelles Umschalten per HLS kann deshalb 403 liefern.
