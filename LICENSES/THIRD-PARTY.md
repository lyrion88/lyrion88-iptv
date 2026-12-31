# Third-party components / Fremde Bestandteile

Lyrion88 IPTV is licensed under the GPL-3.0-or-later (`GPL-3.0.txt`). The compiled app also contains the components below.

Lyrion88 IPTV steht unter der GPL-3.0-or-later (`GPL-3.0.txt`). Die fertige App enthält außerdem:

| Component / Bestandteil | License / Lizenz | Source / Quelle |
|---|---|---|
| NextLib media3ext 1.11.1-0.19.0 (audio and video decoders) | GPL-3.0 | https://github.com/anilbeesetti/nextlib/tree/v1.11.1-0.19.0 |
| in NextLib: FFmpeg 9.0.1 | LGPL-3.0-or-later | https://ffmpeg.org |
| in NextLib: Mbed TLS 3.6.7 | Apache-2.0 or GPL-2.0-or-later | https://github.com/Mbed-TLS/mbedtls |
| in NextLib: dav1d 1.5.4 | BSD-2-Clause | https://code.videolan.org/videolan/dav1d |
| in NextLib: libass 0.17.5 | ISC | https://github.com/libass/libass |
| in NextLib: FreeType 2.14.1 | FreeType License | https://freetype.org |
| in NextLib: FriBidi 1.0.16 | LGPL-2.1-or-later | https://github.com/fribidi/fribidi |
| in NextLib: HarfBuzz 14.4.0, Fontconfig 2.16.0, Expat 2.8.4 | MIT and similar | https://github.com/harfbuzz/harfbuzz, https://www.freedesktop.org/wiki/Software/fontconfig, https://github.com/libexpat/libexpat |
| in NextLib: libunibreak 7.0 | zlib | https://github.com/adah1972/libunibreak |
| AndroidX: Compose, TV Material, Media3, Room, DataStore, WorkManager, Lifecycle, Activity, Core | Apache-2.0 | https://github.com/androidx |
| Protocol Buffers (in DataStore) | BSD-3-Clause | https://github.com/protocolbuffers/protobuf |
| Kotlin, kotlinx.coroutines, kotlinx.serialization, Compose Multiplatform | Apache-2.0 | https://github.com/JetBrains/kotlin, https://github.com/Kotlin |
| OkHttp, Okio | Apache-2.0 | https://github.com/square/okhttp |
| Coil | Apache-2.0 | https://github.com/coil-kt/coil |
| ZXing (QR encoder only) | Apache-2.0 | https://github.com/zxing/zxing |
| Guava, Accompanist, Error Prone Annotations, JSpecify | Apache-2.0 | https://github.com/google/guava, https://github.com/google/accompanist |
| Public Suffix List (in OkHttp) | MPL-2.0 | https://publicsuffix.org |

The build script for the native libraries, including their sources, is part of NextLib (`ffmpeg/setup.sh`). The license texts
are in the app under `assets/native-dependencies` and in this folder.

Die Bauanleitung der nativen Bibliotheken samt Quellen steht bei NextLib unter `ffmpeg/setup.sh`. Die Lizenztexte liegen
in der App unter `assets/native-dependencies` und in diesem Ordner.
