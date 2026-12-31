package app.iptvplayer.core.xmltv

/**
 * Liest XMLTV-Zeiten wie "20261229201500 +0100", auch ohne Sekunden oder Versatz (dann UTC).
 * Von Hand, weil das je Sendung zweimal passiert. null, wenn die Angabe unbrauchbar ist.
 */
fun parseXmltvTime(text: String): Long? {
    var i = 0
    val length = text.length
    while (i < length && text[i] <= ' ') i++
    val first = i
    while (i < length && text[i] in '0'..'9') i++
    val digits = i - first
    if (digits != 12 && digits != 14) return null

    fun number(at: Int, count: Int): Int {
        var value = 0
        for (k in first + at until first + at + count) value = value * 10 + (text[k] - '0')
        return value
    }

    val year = number(0, 4)
    val month = number(4, 2)
    val day = number(6, 2)
    val hour = number(8, 2)
    val minute = number(10, 2)
    val second = if (digits == 14) number(12, 2) else 0
    if (month !in 1..12 || day < 1 || day > daysInMonth(year, month)) return null
    // "240000" kommt als Tagesende vor.
    if (hour > 24 || (hour == 24 && (minute != 0 || second != 0)) || minute > 59 || second > 60) return null

    val offsetMinutes = parseOffset(text, i) ?: return null
    val seconds = daysSinceEpoch(year, month, day) * 86_400L + hour * 3600L + minute * 60L + second
    return (seconds - offsetMinutes * 60L) * 1000L
}

/** Versatz in Minuten ab [start]. */
private fun parseOffset(text: String, start: Int): Int? {
    var i = start
    var end = text.length
    while (i < end && text[i] <= ' ') i++
    while (end > i && text[end - 1] <= ' ') end--
    if (i == end) return 0

    val sign = when (text[i]) {
        '+' -> 1
        '-' -> -1
        else -> return when (text.substring(i, end).uppercase()) {
            "Z", "UTC", "GMT" -> 0
            "BST", "CET" -> 60
            "CEST" -> 120
            else -> null
        }
    }
    var value = 0
    var count = 0
    for (k in i + 1 until end) {
        val c = text[k]
        if (c == ':' && count == 2) continue
        if (c !in '0'..'9') return null
        value = value * 10 + (c - '0')
        count++
    }
    val hours: Int
    val minutes: Int
    when (count) {
        1, 2 -> { hours = value; minutes = 0 }
        3, 4 -> { hours = value / 100; minutes = value % 100 }
        else -> return null
    }
    if (hours > 18 || minutes > 59) return null
    return sign * (hours * 60 + minutes)
}

private fun daysInMonth(year: Int, month: Int): Int = when (month) {
    2 -> if (year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)) 29 else 28
    4, 6, 9, 11 -> 30
    else -> 31
}

/** Tage seit 1970-01-01 im gregorianischen Kalender. */
private fun daysSinceEpoch(year: Int, month: Int, day: Int): Long {
    val y = (if (month <= 2) year - 1 else year).toLong()
    val era = Math.floorDiv(y, 400L)
    val yearOfEra = y - era * 400
    val dayOfYear = (153 * (if (month > 2) month - 3 else month + 9) + 2) / 5 + day - 1
    val dayOfEra = yearOfEra * 365 + yearOfEra / 4 - yearOfEra / 100 + dayOfYear
    return era * 146_097 + dayOfEra - 719_468
}
