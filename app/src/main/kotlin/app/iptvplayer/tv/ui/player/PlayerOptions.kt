package app.iptvplayer.tv.ui.player

import android.content.SharedPreferences
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import app.iptvplayer.core.picture.ZOOM_RANGE
import app.iptvplayer.core.picture.ZOOM_STEP
import app.iptvplayer.core.picture.startZoom
import app.iptvplayer.core.playback.namesLanguage
import java.util.Locale

enum class PictureMode(val title: String) {
    /** Ganzes Bild so gross wie moeglich, ohne eingebrannte schwarze Balken. */
    Auto("Automatisch"),
    Original("Original"),

    /** Vergroessert, schneidet dafuer Raender ab. */
    Zoom("Zoom"),
    Wide("16:9 strecken"),
    Classic("4:3"),
}

/** Womit jede Wiedergabe beginnt. Wird auf der Einstellungsseite gesetzt und gespeichert. */
class PlayerDefaults(private val store: SharedPreferences, private val share: (key: String, value: String) -> Unit) {
    private val audio = mutableStateOf(store.getString(AUDIO, "de").orEmpty())
    private val subtitles = mutableStateOf(store.getString(SUBTITLES, null).orEmpty())
    private val picture = mutableStateOf(
        PictureMode.entries.firstOrNull { it.name == store.getString(PICTURE, null) } ?: PictureMode.Auto,
    )
    private val screenRate = mutableStateOf(store.getBoolean("matchScreenRate", true))

    /** Sprachkuerzel, null fuer die Vorgabe des Anbieters. */
    var audioLanguage: String?
        get() = audio.value.ifEmpty { null }
        set(value) {
            audio.value = value.orEmpty()
            save(AUDIO, value.orEmpty())
        }

    /** null: aus. */
    var subtitleLanguage: String?
        get() = subtitles.value.ifEmpty { null }
        set(value) {
            subtitles.value = value.orEmpty()
            save(SUBTITLES, value.orEmpty())
        }

    var pictureMode: PictureMode
        get() = picture.value
        set(value) {
            picture.value = value
            save(PICTURE, value.name)
        }

    /** Den Fernseher auf die Bildrate des Titels stellen. Haengt am Fernseher und bleibt deshalb auf diesem Geraet. */
    var matchScreenRate: Boolean
        get() = screenRate.value
        set(value) {
            screenRate.value = value
            store.edit { putBoolean("matchScreenRate", value) }
        }

    private fun save(key: String, value: String) {
        store.edit { putString(key, value) }
        share(key, value)
    }

    /** Uebernimmt, was ein anderes Geraet eingestellt hat. */
    fun adopt(shared: Map<String, String?>) {
        shared[AUDIO]?.let { audio.value = it }
        shared[SUBTITLES]?.let { subtitles.value = it }
        shared[PICTURE]?.let { name -> PictureMode.entries.firstOrNull { it.name == name }?.let { picture.value = it } }
        store.edit { shared.forEach { (key, value) -> if (key in SHARED && value != null) putString(key, value) } }
    }

    /** Was auf diesem Geraet schon einmal eingestellt wurde. */
    fun chosen(): Map<String, String> = buildMap {
        SHARED.forEach { key -> store.getString(key, null)?.let { put(key, it) } }
    }

    private companion object {
        const val AUDIO = "defaultAudio"
        const val SUBTITLES = "defaultSubtitles"
        const val PICTURE = "pictureMode"
        val SHARED = listOf(AUDIO, SUBTITLES, PICTURE)
    }
}

/** Im Player geaendert, gilt es fuer weitere Sender und Folgen, bis man ihn verlaesst. */
class PlayerPreferences(defaults: PlayerDefaults) {
    var audioLanguage: String? = defaults.audioLanguage
    var subtitlesOn = defaults.subtitleLanguage != null
    var subtitleLanguage: String? = defaults.subtitleLanguage
    var pictureMode by mutableStateOf(defaults.pictureMode)
    val matchScreenRate = defaults.matchScreenRate

    /** null: passend zum Bild, siehe [startZoom]. */
    var zoomPercent by mutableStateOf<Int?>(null)

    /** Nur fuer Filme und Folgen. */
    var playbackSpeed by mutableFloatStateOf(1f)
}

data class PlayerOption(
    val title: String,
    val selected: Boolean,
    val enabled: Boolean = true,
    /** Gesetzt bei Werten, die Links (-1) und Rechts (+1) verstellen. */
    val step: ((Int) -> Unit)? = null,
    val apply: () -> Unit,
)

/** [note] erklaert die Gruppe in einer kurzen Zeile unter der Ueberschrift. */
data class OptionGroup(val title: String, val options: List<PlayerOption>, val note: String? = null)

/** Spurwahl des vorigen Senders verwerfen, bevorzugte Sprachen behalten. */
fun Player.resetTracksFor(preferences: PlayerPreferences) {
    trackSelectionParameters = trackSelectionParameters.buildUpon()
        .clearOverrides()
        .setPreferredAudioLanguage(preferences.audioLanguage)
        .setPreferredTextLanguage(preferences.subtitleLanguage)
        .setSelectUndeterminedTextLanguage(true)
        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !preferences.subtitlesOn)
        .build()
}

/**
 * Manche Dateien nennen die Sprache nur im Namen der Tonspur ("Deutsch AC3"). Danach waehlt Media3 nicht.
 * Eine Wahl von Hand bleibt.
 */
fun Player.preferAudioByLabel(tracks: Tracks, preferences: PlayerPreferences) {
    val wanted = preferences.audioLanguage ?: return
    val audio = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO && it.isSupported }
    if (audio.size < 2 || audio.any { it.mediaTrackGroup in trackSelectionParameters.overrides }) return
    val formats = audio.map { it.getTrackFormat(0) }
    if (formats.any { it.language?.substringBefore('-') == wanted }) return
    val index = formats.indexOfFirst { (it.language == null || it.language == "und") && namesLanguage(it.label, wanted) }
    if (index < 0 || audio[index].isSelected) return
    // Nur die Spur vormerken: select() wuerde das abgewaehlte, stumme Bild wieder hoerbar machen.
    trackSelectionParameters = trackSelectionParameters.buildUpon()
        .setOverrideForType(override(audio[index]))
        .build()
}

internal fun buildOptions(
    player: Player,
    tracks: Tracks,
    preferences: PlayerPreferences,
    picture: PictureState,
    withSpeed: Boolean = false,
): List<OptionGroup> = buildList {
    val audio = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
    if (audio.isNotEmpty()) {
        add(
            OptionGroup(
                "Ton",
                audio.mapIndexed { i, group ->
                    val format = group.getTrackFormat(0)
                    PlayerOption(audioTitle(format, i), group.isSelected, group.isSupported) {
                        preferences.audioLanguage = format.language
                        player.select(group, C.TRACK_TYPE_AUDIO)
                    }
                },
            ),
        )
    }

    val text = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
    if (text.isNotEmpty()) {
        val off = PlayerOption("Aus", text.none { it.isSelected }) {
            preferences.subtitlesOn = false
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
        }
        add(
            OptionGroup(
                "Untertitel",
                listOf(off) + text.mapIndexed { i, group ->
                    val format = group.getTrackFormat(0)
                    PlayerOption(trackName(format, "Untertitel ${i + 1}"), group.isSelected, group.isSupported) {
                        preferences.subtitlesOn = true
                        preferences.subtitleLanguage = format.language
                        player.select(group, C.TRACK_TYPE_TEXT)
                    }
                },
            ),
        )
    }

    add(
        OptionGroup(
            "Bildformat",
            PictureMode.entries.map { mode ->
                if (mode == PictureMode.Zoom) return@map zoomOption(preferences, picture)
                val title = if (mode == PictureMode.Auto) listOfNotNull(mode.title, picture.formatName).joinToString(" · ") else mode.title
                PlayerOption(title, preferences.pictureMode == mode) { preferences.pictureMode = mode }
            },
            note = "Links/Rechts ändert die Größe beim Zoom.".takeIf { preferences.pictureMode == PictureMode.Zoom },
        ),
    )

    if (withSpeed) {
        add(
            OptionGroup(
                "Wiedergabetempo",
                listOf(0.75f to "0,75×", 1f to "Normal", 1.25f to "1,25×", 1.5f to "1,5×").map { (speed, title) ->
                    PlayerOption(title, preferences.playbackSpeed == speed) {
                        preferences.playbackSpeed = speed
                        player.setPlaybackSpeed(speed)
                    }
                },
            ),
        )
    }

    qualityGroup(player, tracks)?.let(::add)
}

private fun zoomOption(preferences: PlayerPreferences, picture: PictureState): PlayerOption {
    // Liest frisch, Tasten kommen schneller als Bilder.
    fun percent() = preferences.zoomPercent ?: startZoom(picture.aspect, picture.area)
    val selected = preferences.pictureMode == PictureMode.Zoom
    return PlayerOption(
        if (selected) "Zoom  ‹ ${percent()} % ›" else PictureMode.Zoom.title,
        selected,
        step = { direction ->
            val steps = if (preferences.pictureMode == PictureMode.Zoom) direction else 0
            preferences.zoomPercent = (percent() + steps * ZOOM_STEP).coerceIn(ZOOM_RANGE)
            preferences.pictureMode = PictureMode.Zoom
        },
    ) {
        preferences.zoomPercent = percent()
        preferences.pictureMode = PictureMode.Zoom
    }
}

private fun qualityGroup(player: Player, tracks: Tracks): OptionGroup? {
    val group = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO } ?: return null
    val byHeight = (0 until group.length)
        .filter { group.isTrackSupported(it) && group.getTrackFormat(it).height > 0 }
        .groupBy { group.getTrackFormat(it).height }
    if (byHeight.size < 2) return null
    val chosen = player.trackSelectionParameters.overrides[group.mediaTrackGroup]?.trackIndices
    val auto = PlayerOption("Automatisch", chosen == null) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
            .build()
    }
    return OptionGroup(
        "Qualität",
        listOf(auto) + byHeight.toSortedMap(reverseOrder()).map { (height, indices) ->
            PlayerOption("${height}p", chosen != null && chosen.containsAll(indices)) {
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, indices))
                    .build()
            }
        },
    )
}

private fun Player.select(group: Tracks.Group, type: Int) {
    trackSelectionParameters = trackSelectionParameters.buildUpon()
        .setTrackTypeDisabled(type, false)
        .setOverrideForType(override(group))
        .build()
}

private fun override(group: Tracks.Group) =
    TrackSelectionOverride(group.mediaTrackGroup, (0 until group.length).toList())

@OptIn(UnstableApi::class)
internal fun audioCodecName(mime: String): String? = when (mime) {
    MimeTypes.AUDIO_AAC -> "AAC"
    MimeTypes.AUDIO_MPEG_L1, MimeTypes.AUDIO_MPEG_L2 -> "MP2"
    MimeTypes.AUDIO_MPEG -> "MP3"
    MimeTypes.AUDIO_AC3 -> "Dolby Digital"
    MimeTypes.AUDIO_E_AC3 -> "Dolby Digital Plus"
    MimeTypes.AUDIO_E_AC3_JOC -> "Dolby Atmos"
    MimeTypes.AUDIO_AC4 -> "Dolby AC-4"
    MimeTypes.AUDIO_TRUEHD -> "Dolby TrueHD"
    MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_EXPRESS -> "DTS"
    MimeTypes.AUDIO_DTS_HD -> "DTS-HD"
    MimeTypes.AUDIO_OPUS -> "Opus"
    MimeTypes.AUDIO_VORBIS -> "Vorbis"
    MimeTypes.AUDIO_FLAC -> "FLAC"
    else -> null
}

@OptIn(UnstableApi::class)
private fun audioTitle(format: Format, index: Int): String {
    val codec = format.sampleMimeType?.let(::audioCodecName)
    val channels = when (format.channelCount) {
        6 -> "5.1"
        8 -> "7.1"
        else -> null
    }
    return listOfNotNull(trackName(format, "Tonspur ${index + 1}"), codec, channels).joinToString(" · ")
}

private fun trackName(format: Format, fallback: String): String {
    val language = format.language?.let(::languageName)
    val label = format.label?.takeIf { it.isNotBlank() }
    val description = "Audiodeskription".takeIf { format.roleFlags and C.ROLE_FLAG_DESCRIBES_VIDEO != 0 }
    return listOfNotNull(label ?: language, description).joinToString(" · ").ifEmpty { fallback }
}

private fun languageName(code: String): String? = when (code) {
    "und", "mis", "zxx" -> null
    "mul" -> "Mehrsprachig"
    else -> Locale.forLanguageTag(code).getDisplayLanguage(Locale.GERMAN).takeIf { it.isNotEmpty() && it != code }
        ?: code.uppercase()
}
