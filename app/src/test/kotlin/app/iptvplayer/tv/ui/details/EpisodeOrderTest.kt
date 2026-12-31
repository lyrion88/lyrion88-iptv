package app.iptvplayer.tv.ui.details

import app.iptvplayer.core.Episode
import app.iptvplayer.core.Season
import app.iptvplayer.core.Series
import app.iptvplayer.core.SeriesDetails
import app.iptvplayer.core.WatchItem
import app.iptvplayer.core.WatchKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE

private fun episode(season: Int, number: Int) =
    Episode("$season-$number", "s", season, number, "Titel $number", "", null, HOUR, "mkv")

private fun season(number: Int, vararg episodes: Int) =
    Season(number, "", episodes.map { episode(number, it) })

private fun details(vararg seasons: Season) = SeriesDetails(
    Series("s", "Serie", "c", null, null, "", "", null, null, 0),
    seasons.toList(),
)

private fun positions(vararg entries: Triple<String, Long, Long>) = entries.associate { (id, position, at) ->
    id to WatchItem(WatchKind.Episode, id, id, parentId = "s", positionMs = position, durationMs = HOUR, watchedAtMs = at)
}

class EpisodeOrderTest {
    // Ungeordnet, mit Specials und einer leeren Staffel, wie es ein Server liefern kann.
    private val series = details(season(0, 1, 2), season(2, 2, 1), season(3), season(1, 1, 2, 3))
    private val seasons = orderedSeasons(series)

    private fun target(positions: Map<String, WatchItem>) =
        resumeTarget(seasons, positions)!!.let { Triple(it.episode.id, it.positionMs, it.label) }

    @Test
    fun seasonsAreSortedSpecialsLastEmptyOnesDropped() {
        assertEquals(listOf(1, 2, 0), seasons.map { it.number })
        assertEquals(listOf("2-1", "2-2"), seasons[1].episodes.map { it.id })
    }

    @Test
    fun nextEpisodeCrossesSeasons() {
        assertEquals("1-2", nextEpisode(series, "1-1")?.id)
        assertEquals("2-1", nextEpisode(series, "1-3")?.id)
    }

    @Test
    fun nextEpisodeEndsAfterTheLastSeasonAndNeverEntersSpecials() {
        assertNull(nextEpisode(series, "2-2"))
        assertEquals("0-2", nextEpisode(series, "0-1")?.id)
        assertNull(nextEpisode(series, "0-2"))
        assertNull(nextEpisode(series, "unbekannt"))
    }

    @Test
    fun previousEpisodeCrossesSeasonsButStaysOutOfSpecials() {
        assertEquals("1-1", previousEpisode(series, "1-2")?.id)
        assertEquals("1-3", previousEpisode(series, "2-1")?.id)
        assertEquals("0-1", previousEpisode(series, "0-2")?.id)
        assertNull(previousEpisode(series, "0-1"))
        assertNull(previousEpisode(series, "1-1"))
        assertNull(previousEpisode(series, "unbekannt"))
    }

    @Test
    fun switchingContinuesOnlyUnfinishedEpisodes() {
        val saved = positions(Triple("1-1", HOUR, 1L), Triple("1-2", 20 * MINUTE, 2L), Triple("1-3", 5_000L, 3L))
        assertEquals(0L, startOf(episode(1, 1), saved))
        assertEquals(20 * MINUTE, startOf(episode(1, 2), saved))
        assertEquals(0L, startOf(episode(1, 3), saved))
        assertEquals(0L, startOf(episode(2, 1), saved))
    }

    @Test
    fun startsWithTheFirstEpisode() {
        assertEquals(Triple("1-1", 0L, "Staffel 1, Folge 1 abspielen"), target(emptyMap()))
    }

    @Test
    fun resumesTheLastWatchedUnfinishedEpisode() {
        val saved = positions(
            Triple("1-1", 10 * MINUTE, 1L),
            Triple("2-1", HOUR, 2L),
            Triple("1-3", 20 * MINUTE, 3L),
        )

        assertEquals(Triple("1-3", 20 * MINUTE, "Folge 3 fortsetzen"), target(saved))
    }

    @Test
    fun anEpisodeFinishedLaterCountsMoreThanAnOldUnfinishedOne() {
        val old = Triple("1-1", 10 * MINUTE, 1L)
        assertEquals("2-2", target(positions(old, Triple("2-1", HOUR, 2L))).first)
        // Nach dem Finale bleibt das Angefangene.
        assertEquals("1-1", target(positions(old, Triple("2-2", HOUR, 2L))).first)
    }

    @Test
    fun offersTheEpisodeAfterTheLastFinishedOne() {
        assertEquals(
            Triple("2-1", 0L, "Staffel 2, Folge 1 abspielen"),
            target(positions(Triple("1-3", HOUR, 2L), Triple("1-1", HOUR, 1L))),
        )
        // Zuletzt, nicht am weitesten hinten.
        assertEquals("1-2", target(positions(Triple("2-1", HOUR, 1L), Triple("1-1", HOUR, 2L))).first)
    }

    @Test
    fun afterTheFinaleItStartsOver() {
        assertEquals("1-1", target(positions(Triple("2-2", HOUR, 1L))).first)
    }

    @Test
    fun episodesThatWereBarelyStartedDoNotCount() {
        assertEquals("1-2", target(positions(Triple("1-1", HOUR, 1L), Triple("2-2", 5_000L, 2L))).first)
    }

    @Test
    fun unknownEpisodesInThePositionsAreIgnored() {
        assertEquals("1-1", target(positions(Triple("9-9", 20 * MINUTE, 1L))).first)
    }

    @Test
    fun specialsAreLabelledAsSuch() {
        assertEquals("Special 2 fortsetzen", target(positions(Triple("0-2", 20 * MINUTE, 1L))).third)
        val onlySpecials = orderedSeasons(details(season(0, 1)))
        assertEquals("Special 1 abspielen", resumeTarget(onlySpecials, emptyMap())?.label)
    }

    @Test
    fun aSeriesWithoutEpisodesHasNoTarget() {
        assertNull(resumeTarget(orderedSeasons(details(season(1))), emptyMap()))
    }

    @Test
    fun focusGoesToWhatThePlayerSavedLast() {
        val saved = positions(Triple("1-1", HOUR, 10L), Triple("1-2", 5 * MINUTE, 20L))

        // Der Player ist selbst weitergeschaltet.
        assertEquals("1-2", focusAfterPlayback(saved, "1-1", markAtStartMs = 5L))
        // Nichts gespeichert: die gestartete Folge, nicht eine ältere aus dem Verlauf.
        assertEquals("2-1", focusAfterPlayback(saved, "2-1", markAtStartMs = 20L))
        assertEquals("2-1", focusAfterPlayback(emptyMap(), "2-1", markAtStartMs = 0L))
    }
}
