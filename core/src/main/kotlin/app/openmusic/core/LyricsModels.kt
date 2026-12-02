package app.openmusic.core

/** Lyrics embedded in local audio files. Online lyrics are out of scope (SPEC v1, F3 #10). */
data class TimedLyricLine(val startMs: Long, val text: String)
data class ParsedLyrics(val plainText: String, val timedLines: List<TimedLyricLine>)

object LocalLyricsParser {
    private val stamp = Regex("""^\[(\d{1,2}):(\d{2})(?:\.(\d{1,3}))?\]\s*(.*)$""")

    /** Static text works without timestamps; local LRC is rendered without timing markup. */
    fun parse(raw: String): ParsedLyrics {
        val clean = raw.removePrefix("\uFEFF").trim()
        val timed = mutableListOf<TimedLyricLine>()
        val plain = mutableListOf<String>()
        for (line in clean.lines()) {
            val match = stamp.matchEntire(line.trim())
            if (match == null) {
                if (!line.trim().startsWith("[") || line.trim().contains("] ") )
                    plain.add(line)
                continue
            }
            val minutes = match.groupValues[1].toLong()
            val seconds = match.groupValues[2].toLong()
            if (seconds >= 60) continue
            val fractional = match.groupValues[3].padEnd(3, '0').take(3)
            val ms = minutes * 60_000L + seconds * 1000L +
                (fractional.toLongOrNull() ?: 0L)
            val body = match.groupValues[4]
            timed.add(TimedLyricLine(ms, body))
            plain.add(body)
        }
        return ParsedLyrics(plain.joinToString("\n").trim(), timed)
    }
}
