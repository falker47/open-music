package app.openmusic

import android.content.Context
import app.openmusic.core.*
import java.time.Instant
import java.util.UUID

internal enum class CloudConflictChoice {
    KEEP_LOCAL, USE_REMOTE, DUPLICATE_LOCAL, KEEP_DELETED,
}
internal data class CloudResolution(
    val choice: CloudConflictChoice,
    val observedHeads: Set<String>,
    val remoteRevisionId: String? = null,
)
/** [name] is null for an untitled track: the dialog shows a translated placeholder. */
internal data class CloudTrackPreview(val id: String, val name: String?)
internal data class CloudVersionPreview(
    val name: String,
    val trackCount: Int,
    val updatedAt: String,
    val deleted: Boolean = false,
    val tracks: List<CloudTrackPreview> = emptyList(),
) {
    companion object {
        fun from(playlist: PortablePlaylist): CloudVersionPreview =
            CloudVersionPreview(
                playlist.name, playlist.tracks.size, playlist.updatedAt,
                tracks = playlist.tracks.map { track ->
                    CloudTrackPreview(track.entryId,
                        track.identity.metadata.title ?: track.identity.filenameHint)
                },
            )
    }
}
internal data class CloudConflict(
    val playlistId: String,
    val title: String,
    /** Null: local and cloud versions differ, with no more specific reason. */
    val reason: CloudConflictReason?,
    val remoteHeads: List<CloudRevision>,
    val hasLocal: Boolean,
    val locallyDeleted: Boolean = false,
    val localPreview: CloudVersionPreview? = null,
    val remotePreviews: Map<String, CloudVersionPreview> = emptyMap(),
)
internal data class CloudSyncOutcome(
    val playlists: List<PortablePlaylist>,
    val conflicts: List<CloudConflict> = emptyList(),
    val uploaded: Int = 0,
    val downloaded: Int = 0,
    val adopted: Int = 0,
    val deleted: Int = 0,
)

/** User-triggered, append-only Drive metadata sync. Never transfers audio or local file paths. */
internal class CloudSyncCoordinator(context: Context) {
    private val local = PlaylistStorage(context)
    private val journalStore = CloudJournalStorage(context)

    private data class Remote(val fileId: String, val revision: CloudRevision)
    private data class Work(
        val playlistId: String,
        val action: CloudSyncAction,
        val localPlaylist: PortablePlaylist?,
        val localDeletion: DeletedPlaylist?,
        val heads: List<CloudRevision>,
        val chosenRemote: Remote? = null,
        val resolution: CloudResolution? = null,
    )

    fun disconnect() = journalStore.disconnect()

    /**
     * [localCopySuffix] and [deletedPlaylistName] are translated by the caller: they
     * become part of local playlist data, created in the app language.
     */
    fun sync(
        accessToken: String,
        resolutions: Map<String, CloudResolution>,
        localCopySuffix: String,
        deletedPlaylistName: String,
    ): CloudSyncOutcome {
        val api = DriveAppDataGateway(accessToken)
        val state = local.loadState()
        val initial = state.playlists
        val localById = initial.associateBy { it.playlistId }
        requireUserFacing(localById.size == initial.size, R.string.error_duplicate_local_playlist_ids)
        val deletedById = state.deleted.associateBy { it.playlistId }
        var journal = journalStore.load()
        var files = api.listFiles()

        val bindingFiles = files.filter { it.name == CloudSnapshotCodec.BINDING_NAME }
        if (bindingFiles.size > 1)
            throw UserFacingIOException(R.string.error_cloud_multiple_identities)
        val remoteBinding = if (bindingFiles.size == 1)
            CloudSnapshotCodec.decodeBinding(api.download(bindingFiles.single().id))
        else null
        if (journal.binding != null && remoteBinding != journal.binding)
            throw UserFacingIOException(R.string.error_cloud_account_changed)
        if (remoteBinding == null) {
            if (files.isNotEmpty())
                throw UserFacingIOException(R.string.error_cloud_data_without_identity)
            val id = UUID.randomUUID().toString()
            api.upload(CloudSnapshotCodec.BINDING_NAME, "Open Music sync binding",
                CloudSnapshotCodec.binding(id))
            files = api.listFiles()
            val identity = files.filter { it.name == CloudSnapshotCodec.BINDING_NAME }
            if (identity.size != 1 ||
                CloudSnapshotCodec.decodeBinding(api.download(identity.single().id)) != id)
                throw UserFacingIOException(R.string.error_cloud_identity_unconfirmed)
            journal = CloudJournal(id, journal.checkpoints)
        } else {
            journal = CloudJournal(remoteBinding, journal.checkpoints)
        }
        journalStore.save(journal)

        val remote = files.filter { it.name != CloudSnapshotCodec.BINDING_NAME }.map { file ->
            val rev = try { CloudSnapshotCodec.parse(file) }
            catch (failure: Exception) { throw UserFacingIOException(R.string.error_cloud_document_invalid, cause = failure) }
            Remote(file.id, rev)
        }
        val grouped = remote.groupBy { it.revision.playlistId }
        val ids = (localById.keys + deletedById.keys + grouped.keys +
            journal.checkpoints.keys).toSortedSet()
        val works = mutableListOf<Work>()
        val conflicts = mutableListOf<CloudConflict>()

        for (id in ids) {
            val own = localById[id]
            val deletion = deletedById[id]
            val history = grouped[id].orEmpty()
            val revisions = history.map { it.revision }
            val decision = CloudSyncPlanner.decide(
                id, own?.let(CloudPlaylistDigest::of), journal.checkpoints[id], revisions,
                locallyDeleted = deletion != null,
            )
            if (decision.action != CloudSyncAction.CONFLICT) {
                requireUserFacing(resolutions[id] == null, R.string.error_cloud_revision_changed)
                works.add(Work(id, decision.action, own, deletion, decision.heads,
                    decision.head?.let { head -> history.firstOrNull {
                        it.revision.revisionId == head.revisionId
                    } }))
                continue
            }
            val resolution = resolutions[id]
            if (resolution == null) {
                val previews = decision.heads.associate { head ->
                    val chosen = history.single { it.revision.revisionId == head.revisionId }
                    head.revisionId to if (head.deleted) CloudVersionPreview(
                        deletion?.name ?: own?.name ?: "Playlist", 0, "", deleted = true)
                    else {
                        val snapshot = CloudSnapshotCodec.decode(
                            api.download(chosen.fileId), head)
                        CloudVersionPreview.from(snapshot)
                    }
                }
                conflicts.add(CloudConflict(
                    id, own?.name ?: deletion?.name ?: previews.values.firstOrNull()?.name
                        ?: "Playlist $id",
                    decision.reason,
                    decision.heads, own != null, deletion != null,
                    own?.let(CloudVersionPreview::from),
                    previews,
                ))
                continue
            }
            requireUserFacing(resolution.observedHeads == decision.heads.map { it.revisionId }.toSet(), R.string.error_cloud_new_changes)
            requireUserFacing(decision.heads.isNotEmpty(), R.string.error_cloud_history_incomplete)
            val chosen = when (resolution.choice) {
                CloudConflictChoice.KEEP_LOCAL -> {
                    requireUserFacing(own != null, R.string.error_local_version_unavailable)
                    null
                }
                CloudConflictChoice.KEEP_DELETED -> {
                    requireUserFacing(deletion != null, R.string.error_local_deletion_unavailable)
                    null
                }
                CloudConflictChoice.USE_REMOTE, CloudConflictChoice.DUPLICATE_LOCAL -> {
                    requireUserFacing(resolution.choice != CloudConflictChoice.DUPLICATE_LOCAL || own != null, R.string.error_local_version_to_copy_unavailable)
                    val selected = resolution.remoteRevisionId
                    requireUserFacing(!selected.isNullOrBlank() &&
                        decision.heads.any { it.revisionId == selected }, R.string.error_select_cloud_version)
                    history.single { it.revision.revisionId == selected }
                }
            }
            works.add(Work(id, CloudSyncAction.CONFLICT, own, deletion,
                decision.heads, chosen, resolution))
        }
        if (conflicts.isNotEmpty()) return CloudSyncOutcome(initial, conflicts)
        requireUserFacing(resolutions.keys.all { key -> works.any { it.playlistId == key } }, R.string.error_resolution_outdated)

        // Pre-validate every incoming snapshot before any write.
        val incoming = mutableMapOf<String, PortablePlaylist>()
        works.forEach { task ->
            val useCloud = task.action == CloudSyncAction.DOWNLOAD ||
                task.resolution?.choice == CloudConflictChoice.USE_REMOTE ||
                task.resolution?.choice == CloudConflictChoice.DUPLICATE_LOCAL
            if (useCloud) {
                val chosen = task.chosenRemote ?: throw UserFacingIOException(R.string.error_cloud_version_missing)
                if (!chosen.revision.deleted) incoming[task.playlistId] =
                    CloudSnapshotCodec.decode(api.download(chosen.fileId), chosen.revision)
            }
        }

        var uploaded = 0
        var downloaded = 0
        var adopted = 0
        var deletionCount = 0
        val checkpoints = journal.checkpoints.toMutableMap()
        val pendingMergeAcks = mutableMapOf<String, CloudCheckpoint>()

        // Append-only revisions. A returned success never removes any Drive file.
        works.forEach { task ->
            val choice = task.resolution?.choice
            val keepLocal = choice == CloudConflictChoice.KEEP_LOCAL
            val keepDeleted = choice == CloudConflictChoice.KEEP_DELETED
            val mergeRemote = task.heads.size > 1 && task.resolution != null &&
                !keepLocal && !keepDeleted
            if (task.action == CloudSyncAction.UPLOAD || keepLocal || keepDeleted ||
                mergeRemote) {
                val playlist = if (task.action == CloudSyncAction.UPLOAD || keepLocal)
                    task.localPlaylist ?: throw UserFacingIOException(R.string.error_local_playlist_missing)
                else if (keepDeleted) null else incoming[task.playlistId]
                val digest = playlist?.let(CloudPlaylistDigest::of)
                    ?: task.heads.firstOrNull()?.playlistDigest
                    ?: throw UserFacingIOException(R.string.error_revision_to_delete_missing)
                val revision = CloudRevision(
                    task.playlistId, UUID.randomUUID().toString(),
                    task.heads.map { it.revisionId }, digest, deleted = keepDeleted ||
                        (mergeRemote && task.chosenRemote?.revision?.deleted == true),
                )
                val body = if (revision.deleted)
                    CloudSnapshotCodec.encodeDeleted(revision)
                else CloudSnapshotCodec.encode(
                    revision, playlist ?: throw UserFacingIOException(R.string.error_playlist_missing))
                api.upload(CloudSnapshotCodec.name(revision.revisionId),
                    CloudSnapshotCodec.metadata(revision).toString(), body)
                uploaded++
                val ack = CloudCheckpoint(revision.revisionId, revision.playlistDigest, revision.deleted)
                if (mergeRemote) {
                    // Commit the local replacement atomically before acknowledging merge.
                    pendingMergeAcks[task.playlistId] = ack
                } else {
                    checkpoints[task.playlistId] = ack
                    journalStore.save(CloudJournal(journal.binding, checkpoints))
                }
            }
        }

        val merged = initial.toMutableList()
        val deletions = state.deleted.associateBy { it.playlistId }.toMutableMap()
        var saveLocal = false
        works.forEach { task ->
            val head = task.chosenRemote?.revision
            val chosenDelete = head?.deleted == true && (
                task.resolution?.choice == CloudConflictChoice.USE_REMOTE ||
                task.resolution?.choice == CloudConflictChoice.DUPLICATE_LOCAL)
            if (task.playlistId in incoming || chosenDelete) {
                if (task.resolution?.choice == CloudConflictChoice.DUPLICATE_LOCAL) {
                    val original = task.localPlaylist ?: throw UserFacingIOException(R.string.error_local_copy_missing)
                    merged.add(original.copy(playlistId = UUID.randomUUID().toString(),
                        name = (original.name.take(135) + localCopySuffix).take(160),
                        updatedAt = Instant.now().toString()))
                }
                merged.removeAll { it.playlistId == task.playlistId }
                if (chosenDelete) {
                    deletions[task.playlistId] = DeletedPlaylist(task.playlistId,
                        task.localPlaylist?.name ?: task.localDeletion?.name ?: "Playlist",
                        Instant.now().toString())
                    deletionCount++
                } else {
                    merged.add(incoming.getValue(task.playlistId))
                    deletions.remove(task.playlistId)
                }
                downloaded++
                saveLocal = true
                if (!checkpoints.containsKey(task.playlistId) || task.heads.size <= 1) {
                    val chosen = head ?: userFacingError(R.string.error_cloud_version_missing)
                    checkpoints[task.playlistId] =
                        CloudCheckpoint(chosen.revisionId, chosen.playlistDigest, chosen.deleted)
                }
            } else if (task.action == CloudSyncAction.ADOPT) {
                val chosen = head ?: userFacingError(R.string.error_cloud_revision_missing)
                checkpoints[task.playlistId] =
                    CloudCheckpoint(chosen.revisionId, chosen.playlistDigest, chosen.deleted)
                adopted++
            } else if (task.action == CloudSyncAction.ADOPT_TOMBSTONE) {
                val chosen = head ?: userFacingError(R.string.error_cloud_tombstone_missing)
                if (task.playlistId !in deletions) {
                    deletions[task.playlistId] = DeletedPlaylist(
                        task.playlistId, deletedPlaylistName, Instant.now().toString())
                    saveLocal = true
                }
                checkpoints[task.playlistId] =
                    CloudCheckpoint(chosen.revisionId, chosen.playlistDigest, chosen.deleted)
                adopted++
            }
        }
        if (saveLocal) local.saveState(PlaylistLocalState(merged, deletions.values.toList()))
        checkpoints.putAll(pendingMergeAcks)
        journalStore.save(CloudJournal(journal.binding, checkpoints))
        return CloudSyncOutcome(merged, uploaded = uploaded,
            downloaded = downloaded, adopted = adopted, deleted = deletionCount)
    }
}
