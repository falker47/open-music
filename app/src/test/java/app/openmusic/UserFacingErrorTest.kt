package app.openmusic

import app.openmusic.core.PlaylistNameException
import app.openmusic.core.PlaylistNameProblem
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** Errors reach the user only as string resources, never as raw exception text. */
class UserFacingErrorTest {
    @Test fun translatedErrorsCarryTheirResourceAndArguments() {
        val error = UserFacingIOException(R.string.error_drive_http, listOf(503))
        assertEquals(UserText(R.string.error_drive_http, listOf(503)), userFacingText(error))
    }

    @Test fun aWrappedTranslatedErrorIsStillTranslated() {
        val inner = UserFacingStateException(R.string.error_cloud_document_invalid)
        val wrapped = RuntimeException(IOException("transport", inner))
        assertEquals(UserText(R.string.error_cloud_document_invalid), userFacingText(wrapped))
    }

    @Test fun otherErrorsNeverShowTheirRawMessage() {
        // A system message can contain a path or URI: the UI shows its generic text instead.
        assertNull(userFacingText(IOException("/storage/emulated/0/Music/a.mp3: open failed")))
        assertNull(userFacingText(IllegalStateException("content://media/external/audio/1")))
    }

    @Test fun theTechnicalMessageIsNotUserText() {
        val error = UserFacingIOException(R.string.error_drive_storage_full)
        assertFalse(error.message.orEmpty().contains(" Drive "))
        assertEquals(error.message, error.localizedMessage)
    }

    @Test fun playlistNameProblemsFromCoreAreTranslated() {
        assertEquals(UserText(R.string.error_playlist_name_length),
            userFacingText(PlaylistNameException(PlaylistNameProblem.INVALID_LENGTH)))
        assertEquals(UserText(R.string.error_playlist_name_duplicate),
            userFacingText(PlaylistNameException(PlaylistNameProblem.DUPLICATE)))
    }

    @Test fun helpersKeepTheExceptionTypesOfRequireAndError() {
        assertThrows(IllegalArgumentException::class.java) {
            requireUserFacing(false, R.string.error_cloud_document_invalid)
        }
        requireUserFacing(true, R.string.error_cloud_document_invalid)
        val failure = assertThrows(IllegalStateException::class.java) {
            userFacingError(R.string.error_cloud_document_invalid)
        }
        assertEquals(R.string.error_cloud_document_invalid, (failure as UserFacingError).messageId)
    }

    @Test fun aCauseCycleDoesNotHang() {
        val first = IOException("a")
        val second = IOException("b", first)
        first.initCause(second)
        assertNull(userFacingText(first))
    }
}
