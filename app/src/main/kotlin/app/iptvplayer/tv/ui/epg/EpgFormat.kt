package app.iptvplayer.tv.ui.epg

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** java.time gibt es erst ab API 26, die App laeuft ab 25. */
internal class EpgFormat {
    private val time = SimpleDateFormat("HH:mm", Locale.GERMANY)
    private val date = SimpleDateFormat("d.M.", Locale.GERMANY)
    private val weekday = SimpleDateFormat("EEEE", Locale.GERMANY)
    private val calendar = Calendar.getInstance()
    private val times = HashMap<Long, String>()
    private val days = HashMap<Pair<Long, Long>, String>()

    fun time(timeMs: Long): String = times.getOrPut(timeMs) { time.format(Date(timeMs)) }

    fun day(timeMs: Long, nowMs: Long): String {
        val day = dayNumber(timeMs)
        val today = dayNumber(nowMs)
        return days.getOrPut(day to today) {
            val name = when (day - today) {
                -1L -> "Gestern"
                0L -> "Heute"
                1L -> "Morgen"
                else -> weekday.format(Date(timeMs))
            }
            "$name, ${date.format(Date(timeMs))}"
        }
    }

    private fun dayNumber(timeMs: Long): Long {
        calendar.timeInMillis = timeMs
        val offset = calendar[Calendar.ZONE_OFFSET] + calendar[Calendar.DST_OFFSET]
        return Math.floorDiv(timeMs + offset, 86_400_000L)
    }
}
