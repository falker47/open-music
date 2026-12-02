package app.openmusic.core

import org.junit.Assert.*
import org.junit.Test

class LocalLyricsParserTest {
    @Test fun lrcAndStaticTextRemainReadableWithoutTimedPlayback() {
        val static = LocalLyricsParser.parse("First line\nSecond line")
        assertEquals("First line\nSecond line", static.plainText)
        assertTrue(static.timedLines.isEmpty())

        val lrc = LocalLyricsParser.parse("[00:01.50] First\n[00:03.250] Second")
        assertEquals("First\nSecond", lrc.plainText)
        assertEquals(1500L, lrc.timedLines[0].startMs)
        assertEquals(3250L, lrc.timedLines[1].startMs)
    }
}
