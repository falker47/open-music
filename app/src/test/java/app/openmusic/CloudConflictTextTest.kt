package app.openmusic

import app.openmusic.core.CloudConflictReason
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudConflictTextTest {
    @Test fun recordedDatesFollowTheAppLanguage() {
        val recorded = "2026-12-02T10:15:30.123Z"
        val italian = localizedRecordedDate(recorded, Locale.ITALIAN, ZoneOffset.UTC)
        val english = localizedRecordedDate(recorded, Locale.US, ZoneOffset.UTC)
        assertTrue(italian, italian.startsWith("02/12/26"))
        assertTrue(english, english.startsWith("12/2/26"))
    }

    @Test fun anUnrecognizedDateIsShownAsRecorded() {
        assertEquals("2026-01-02", localizedRecordedDate("2026-01-02", Locale.ITALIAN, ZoneOffset.UTC))
        assertEquals("2026-01-02T10:11",
            localizedRecordedDate("2026-01-02T10:11:12+01:00[x]", Locale.US, ZoneOffset.UTC))
    }

    @Test fun everyConflictReasonHasItsOwnText() {
        val texts = (CloudConflictReason.entries + listOf(null)).map(::conflictReasonRes)
        assertEquals(texts.size, texts.toSet().size)
    }
}
