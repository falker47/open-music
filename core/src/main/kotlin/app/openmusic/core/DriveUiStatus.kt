package app.openmusic.core

/** Pure cloud-sync presentation state: color decisions never inspect localized text. */
enum class DriveUiTone { NEUTRAL, SUCCESS, ATTENTION, ERROR }
enum class DriveUiPhase {
    LOADING, CONFLICT, ERROR, DISCONNECTED, DELETION_PENDING, MISSING_LOCAL, PENDING, SYNCED
}

/** The app translates [phase]; [detail] is the already translated error, if any. */
data class DriveUiStatus(
    val phase: DriveUiPhase,
    val tone: DriveUiTone,
    val detail: String? = null,
)

object DriveUiStatusResolver {
    fun resolve(
        localLoaded: Boolean,
        hasConflict: Boolean,
        syncError: String?,
        linked: Boolean,
        missingLocal: Boolean,
        deletionPending: Boolean,
        pendingChanges: Boolean,
    ): DriveUiStatus = when {
        !localLoaded -> DriveUiStatus(
            DriveUiPhase.LOADING, DriveUiTone.NEUTRAL)
        hasConflict -> DriveUiStatus(
            DriveUiPhase.CONFLICT, DriveUiTone.ERROR)
        syncError != null -> DriveUiStatus(
            DriveUiPhase.ERROR, DriveUiTone.ERROR, syncError.ifBlank { null })
        !linked -> DriveUiStatus(
            DriveUiPhase.DISCONNECTED, DriveUiTone.NEUTRAL)
        deletionPending -> DriveUiStatus(
            DriveUiPhase.DELETION_PENDING, DriveUiTone.ATTENTION)
        missingLocal -> DriveUiStatus(
            DriveUiPhase.MISSING_LOCAL, DriveUiTone.ATTENTION)
        pendingChanges -> DriveUiStatus(
            DriveUiPhase.PENDING, DriveUiTone.ATTENTION)
        else -> DriveUiStatus(
            DriveUiPhase.SYNCED, DriveUiTone.SUCCESS)
    }
}
