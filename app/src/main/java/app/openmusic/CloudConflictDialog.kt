package app.openmusic

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.openmusic.core.CloudConflictReason
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.FormatStyle
import java.util.Locale

internal fun conflictReasonRes(reason: CloudConflictReason?): Int = when (reason) {
    CloudConflictReason.IDENTITY_MISMATCH -> R.string.conflict_reason_identity
    CloudConflictReason.INVALID_HISTORY -> R.string.conflict_reason_invalid_history
    CloudConflictReason.CONCURRENT_EDITS -> R.string.conflict_reason_concurrent
    CloudConflictReason.MISSING_REVISIONS -> R.string.conflict_reason_missing_revisions
    CloudConflictReason.CHECKPOINT_MISMATCH -> R.string.conflict_reason_checkpoint
    CloudConflictReason.DELETED_ON_DRIVE -> R.string.conflict_reason_deleted_on_drive
    CloudConflictReason.DELETED_ON_PHONE -> R.string.conflict_reason_deleted_on_phone
    CloudConflictReason.MISSING_REMOTE_HISTORY -> R.string.conflict_reason_missing_history
    CloudConflictReason.LOCAL_MISSING -> R.string.conflict_reason_local_missing
    null -> R.string.conflict_reason_versions_differ
}

/**
 * A date recorded by a device (ISO-8601 instant), shown in the app language and the
 * device time zone. Anything else is shown as recorded, as before.
 */
internal fun localizedRecordedDate(value: String, locale: Locale, zone: ZoneId): String = try {
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT).withLocale(locale)
        .format(Instant.parse(value).atZone(zone))
} catch (_: DateTimeParseException) {
    value.take(16)
}

/** One scrollable, vertically stacked dialog: actions never share AlertDialog's footer row. */
@Composable
internal fun CloudConflictDialog(
    conflict: CloudConflict,
    onResolve: (CloudResolution) -> Unit,
    onCancel: () -> Unit,
) {
    var selectedRemote by remember(conflict.playlistId, conflict.remoteHeads) {
        mutableStateOf(conflict.remoteHeads.firstOrNull()?.revisionId)
    }
    val heads = conflict.remoteHeads.map { it.revisionId }.toSet()
    val locale = LocalConfiguration.current.locales[0]
    val zone = ZoneId.systemDefault()
    val untitled = stringResource(R.string.track_untitled)
    fun choose(choice: CloudConflictChoice) {
        onResolve(CloudResolution(choice, heads, selectedRemote))
    }
    Dialog(onDismissRequest = onCancel) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
        ) {
            Column(
                Modifier.heightIn(max = 550.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Text(stringResource(R.string.conflict_title), style = MaterialTheme.typography.titleLarge)
                Text(conflict.title, style = MaterialTheme.typography.titleMedium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(stringResource(conflictReasonRes(conflict.reason)), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (conflict.locallyDeleted) {
                    Text(stringResource(R.string.conflict_deleted_on_phone),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary)
                }
                conflict.localPreview?.let { local ->
                    val count = pluralStringResource(R.plurals.conflict_track_count,
                        local.trackCount, local.trackCount)
                    Text(stringResource(R.string.conflict_phone_version,
                        if (local.updatedAt.isBlank()) count
                        else count + " · " + localizedRecordedDate(local.updatedAt, locale, zone)),
                        style = MaterialTheme.typography.bodyMedium)
                }
                Text(stringResource(R.string.conflict_dates_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (conflict.remoteHeads.isNotEmpty()) {
                    Text(stringResource(R.string.conflict_drive_versions), style = MaterialTheme.typography.labelLarge)
                    conflict.remoteHeads.forEachIndexed { index, head ->
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .clickable { selectedRemote = head.revisionId },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = selectedRemote == head.revisionId,
                                onClick = { selectedRemote = head.revisionId },
                            )
                            Column(Modifier.weight(1f)) {
                                val preview = conflict.remotePreviews[head.revisionId]
                                Text(
                                    stringResource(
                                        if (head.deleted) R.string.conflict_remote_deleted
                                        else R.string.conflict_remote_drive,
                                        preview?.name
                                            ?: stringResource(R.string.conflict_version_number, index + 1)),
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                                if (preview != null && !head.deleted) {
                                    val local = conflict.localPreview
                                    val deltas = if (local != null) {
                                        val localIds = local.tracks.map { it.id }.toSet()
                                        val remoteIds = preview.tracks.map { it.id }.toSet()
                                        " · +" + remoteIds.count { it !in localIds } +
                                            "/−" + localIds.count { it !in remoteIds }
                                    } else ""
                                    val count = pluralStringResource(R.plurals.conflict_track_count,
                                        preview.trackCount, preview.trackCount)
                                    Text(
                                        count + if (preview.updatedAt.isBlank()) deltas
                                            else " · " + localizedRecordedDate(
                                                preview.updatedAt, locale, zone) + deltas,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    if (local != null) {
                                        val localIds = local.tracks.map { it.id }.toSet()
                                        val additions = preview.tracks.filter {
                                            it.id !in localIds
                                        }.map { it.name ?: untitled }
                                        if (additions.isNotEmpty()) Text(
                                            stringResource(R.string.conflict_new_tracks,
                                                additions.take(2).joinToString(", ") +
                                                    if (additions.size > 2) "…" else ""),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    if (conflict.hasLocal) {
                        OutlinedButton(
                            onClick = { choose(CloudConflictChoice.KEEP_LOCAL) },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) { Text(stringResource(R.string.conflict_keep_local)) }
                    }
                    if (conflict.locallyDeleted) {
                        OutlinedButton(
                            onClick = { choose(CloudConflictChoice.KEEP_DELETED) },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) { Text(stringResource(R.string.conflict_keep_deleted)) }
                    }
                    OutlinedButton(
                        onClick = { choose(CloudConflictChoice.USE_REMOTE) },
                        enabled = selectedRemote != null,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(if (conflict.remoteHeads.any {
                                it.revisionId == selectedRemote && it.deleted
                            }) R.string.conflict_accept_drive_deletion else R.string.conflict_use_drive))
                    }
                    if (conflict.hasLocal) {
                        Button(
                            onClick = { choose(CloudConflictChoice.DUPLICATE_LOCAL) },
                            enabled = selectedRemote != null,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) { Text(stringResource(R.string.conflict_keep_both)) }
                    }
                } else {
                    Text(stringResource(R.string.conflict_history_check),
                        style = MaterialTheme.typography.bodySmall)
                }
                TextButton(
                    onClick = onCancel,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.later)) }
            }
        }
    }
}
