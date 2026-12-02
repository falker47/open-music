package app.openmusic

import android.content.Context
import androidx.annotation.StringRes
import app.openmusic.core.PlaylistNameException
import app.openmusic.core.PlaylistNameProblem
import java.io.IOException
import kotlin.contracts.ExperimentalContracts
import kotlin.contracts.contract

/**
 * An error the user may see. Its text is a string resource that the UI shows in
 * the app language (res/values, res/values-it). The exception message is only a
 * technical reference for logs and crash reports: no user text, path, URI or token.
 */
internal interface UserFacingError {
    @get:StringRes val messageId: Int
    val formatArgs: List<Any>
}

/** A string resource and its format arguments. */
internal data class UserText(@StringRes val id: Int, val args: List<Any> = emptyList())

private fun reference(@StringRes id: Int) = "user-facing error 0x" + Integer.toHexString(id)

internal open class UserFacingIOException(
    @StringRes override val messageId: Int,
    override val formatArgs: List<Any> = emptyList(),
    cause: Throwable? = null,
) : IOException(reference(messageId), cause), UserFacingError

internal class UserFacingArgumentException(
    @StringRes override val messageId: Int,
    override val formatArgs: List<Any> = emptyList(),
) : IllegalArgumentException(reference(messageId)), UserFacingError

internal class UserFacingStateException(
    @StringRes override val messageId: Int,
    override val formatArgs: List<Any> = emptyList(),
) : IllegalStateException(reference(messageId)), UserFacingError

/** Like require(): throws IllegalArgumentException, with a translated text for the user. */
@OptIn(ExperimentalContracts::class)
internal fun requireUserFacing(value: Boolean, @StringRes messageId: Int) {
    contract { returns() implies value }
    if (!value) throw UserFacingArgumentException(messageId)
}

/** Like error(): throws IllegalStateException, with a translated text for the user. */
internal fun userFacingError(@StringRes messageId: Int): Nothing =
    throw UserFacingStateException(messageId)

/**
 * The text to show for [error], or null when only the generic text fits: the raw
 * message of any other exception is never shown (it can be technical English, a
 * path or a URI).
 */
internal fun userFacingText(error: Throwable): UserText? {
    var current: Throwable? = error
    val seen = mutableSetOf<Throwable>()
    while (current != null && seen.add(current)) {
        when (current) {
            is UserFacingError -> return UserText(current.messageId, current.formatArgs)
            is PlaylistNameException -> return UserText(when (current.problem) {
                PlaylistNameProblem.INVALID_LENGTH -> R.string.error_playlist_name_length
                PlaylistNameProblem.DUPLICATE -> R.string.error_playlist_name_duplicate
            })
        }
        current = current.cause
    }
    return null
}

/** [error] as text in the app language; [fallback] when it has no translated text. */
internal fun Context.userMessage(error: Throwable, @StringRes fallback: Int = R.string.error_generic) =
    userFacingText(error)?.let { getString(it.id, *it.args.toTypedArray()) } ?: getString(fallback)
