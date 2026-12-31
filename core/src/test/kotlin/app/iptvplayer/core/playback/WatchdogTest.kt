package app.iptvplayer.core.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spielt Messungen im Sekundentakt ab, mit eigener Uhr. */
private class Stage(live: Boolean = true) {
    val watchdog = Watchdog(live)
    var now = 0L
    var position = 0L
    var video = 0
    var audio = 0
    val verdicts = mutableListOf<Pair<Long, Verdict>>()

    fun run(
        seconds: Int,
        phase: PlayerPhase = PlayerPhase.Ready,
        playing: Boolean = true,
        moves: Boolean = true,
        videoEvery: Int = 1,
        audioFlows: Boolean = true,
        hasVideo: Boolean = true,
        hasAudio: Boolean = true,
        duration: Long = 0,
    ) {
        repeat(seconds) {
            now += 1000
            val running = phase == PlayerPhase.Ready && playing
            if (running && moves) position += 1000
            if (running && videoEvery > 0 && (now / 1000) % videoEvery == 0L) video += 25
            if (running && audioFlows) audio += 40
            val verdict = watchdog.sample(
                PlayerSample(now, phase, playing, position, duration, hasVideo, video, hasAudio, audio),
            )
            if (verdict != Verdict.None) verdicts += now to verdict
        }
    }

    val hangs get() = verdicts.mapNotNull { (it.second as? Verdict.Stuck)?.hang }
}

class WatchdogTest {
    @Test
    fun `saubere Wiedergabe meldet nur einmal stabil`() {
        val stage = Stage()
        stage.run(600)
        assertEquals(listOf<Verdict>(Verdict.Stable), stage.verdicts.map { it.second })
    }

    @Test
    fun `endloses Laden nach 12 Sekunden`() {
        val stage = Stage()
        stage.run(12, PlayerPhase.Buffering)
        assertTrue(stage.hangs.isEmpty())
        stage.run(2, PlayerPhase.Buffering)
        assertEquals(listOf(Hang.Buffering), stage.hangs)
    }

    @Test
    fun `stehende Wiedergabe trotz bereit`() {
        val stage = Stage()
        stage.run(20)
        stage.run(8, moves = false)
        assertEquals(listOf(Hang.Position), stage.hangs)
    }

    @Test
    fun `stehendes Bild bei laufendem Ton`() {
        val stage = Stage()
        stage.run(20)
        stage.run(4, videoEvery = 0)
        assertTrue(stage.hangs.isEmpty())
        stage.run(3, videoEvery = 0)
        assertEquals(listOf(Hang.Video), stage.hangs)
    }

    @Test
    fun `nie ein Bild wird nach 10 Sekunden erkannt`() {
        val stage = Stage()
        stage.run(9, videoEvery = 0)
        assertTrue(stage.hangs.isEmpty())
        stage.run(6, videoEvery = 0)
        assertEquals(listOf(Hang.Video), stage.hangs)
    }

    @Test
    fun `stehender Ton bei laufendem Bild`() {
        val stage = Stage()
        stage.run(20)
        stage.run(8, audioFlows = false)
        assertEquals(listOf(Hang.Audio), stage.hangs)
    }

    @Test
    fun `Radio ohne Bild ist kein Fehler`() {
        val stage = Stage()
        stage.run(120, hasVideo = false, videoEvery = 0)
        assertTrue(stage.hangs.isEmpty())
    }

    @Test
    fun `sehr niedrige Bildrate ist kein Fehler`() {
        val stage = Stage()
        stage.run(300, videoEvery = 4)
        assertTrue(stage.hangs.isEmpty())
    }

    @Test
    fun `Standbildsender loest hoechstens zweimal aus`() {
        val stage = Stage()
        repeat(6) {
            stage.run(20, videoEvery = 0)
            stage.watchdog.reset()
        }
        assertEquals(listOf(Hang.Video, Hang.Video), stage.hangs)
        stage.watchdog.newTitle()
        stage.run(20, videoEvery = 0)
        assertEquals(3, stage.hangs.size)
    }

    @Test
    fun `behandelte Haenger zaehlen nach dem Neuaufbau nicht als Dauerstocken`() {
        val stage = Stage()
        repeat(3) {
            stage.run(5)
            stage.run(14, PlayerPhase.Buffering)
            stage.watchdog.reconnected()
        }
        assertEquals(listOf(Hang.Buffering, Hang.Buffering, Hang.Buffering), stage.hangs)
    }

    @Test
    fun `angehalten zaehlt nichts als Haengen`() {
        val stage = Stage(live = false)
        stage.run(20)
        stage.run(100, playing = false, moves = false)
        stage.run(100, phase = PlayerPhase.Buffering, playing = false)
        assertTrue(stage.hangs.isEmpty())
    }

    @Test
    fun `kurz vor Dateiende darf alles stehen`() {
        val stage = Stage(live = false)
        stage.run(10, duration = 11_000)
        stage.run(20, moves = false, videoEvery = 0, duration = 11_000)
        assertTrue(stage.hangs.isEmpty())
    }

    @Test
    fun `neue Spur beginnt von vorn`() {
        val stage = Stage()
        stage.run(20)
        stage.run(4, videoEvery = 0)
        stage.watchdog.reset()
        stage.run(4, videoEvery = 0)
        assertTrue(stage.hangs.isEmpty())
    }

    @Test
    fun `Dauerstocken loest einmal aus und dann lange nicht`() {
        val stage = Stage()
        stage.run(10)
        repeat(20) {
            stage.run(8, PlayerPhase.Buffering)
            stage.run(4)
        }
        assertEquals(1, stage.hangs.count { it == Hang.Stuttering })
    }

    @Test
    fun `nach vielen Aussetzern zur Live-Stelle`() {
        val stage = Stage()
        stage.run(10)
        repeat(4) {
            stage.run(9, PlayerPhase.Buffering)
            stage.run(70)
        }
        assertEquals(listOf(Hang.BehindLive), stage.hangs)
    }

    @Test
    fun `Filme holen nichts auf`() {
        val stage = Stage(live = false)
        stage.run(10)
        stage.run(200, playing = false, moves = false)
        stage.run(60)
        assertTrue(stage.hangs.isEmpty())
    }

    @Test
    fun `Stufen der Wiederherstellung`() {
        fun levels(kind: FailureKind, hls: Boolean) = (0..5).map { restartLevel(kind, it, hls) }
        val restart = RestartLevel.Restart
        val new = RestartLevel.NewPlayer
        val edge = RestartLevel.LiveEdge
        assertEquals(listOf(restart, new, new, new, new, new), levels(FailureKind.Frozen, false))
        assertEquals(listOf(edge, new, new, new, new, new), levels(FailureKind.Frozen, true))
        assertEquals(listOf(restart, restart, new, restart, restart, new), levels(FailureKind.Stall, false))
        assertEquals(List(6) { restart }, levels(FailureKind.Network, false))
        assertEquals(listOf(edge, restart, restart, restart, restart, restart), levels(FailureKind.Behind, true))
        assertEquals(listOf(restart, new, new, new, new, new), levels(FailureKind.Decoder, true))
    }
}
