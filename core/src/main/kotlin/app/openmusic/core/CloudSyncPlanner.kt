package app.openmusic.core

import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/** Portable, deterministic digest. It never includes device paths, MediaStore URIs or tokens. */
object CloudPlaylistDigest {
    fun of(playlist: PortablePlaylist): String {
        val md = MessageDigest.getInstance("SHA-256")
        fun field(text: String?) {
            if (text == null) {
                md.update(byteArrayOf(0))
            } else {
                md.update(byteArrayOf(1))
                val bytes = text.toByteArray(StandardCharsets.UTF_8)
                md.update(ByteBuffer.allocate(4).putInt(bytes.size).array())
                md.update(bytes)
            }
        }
        field(playlist.playlistId)
        field(playlist.name)
        field(playlist.createdAt)
        field(playlist.updatedAt)
        md.update(ByteBuffer.allocate(4).putInt(playlist.tracks.size).array())
        playlist.tracks.forEach { entry ->
            field(entry.entryId)
            field(entry.identity.sha256)
            field(entry.identity.filenameHint)
            field(entry.identity.metadata.artist)
            field(entry.identity.metadata.title)
            field(entry.identity.metadata.album)
            field(entry.identity.metadata.durationMs?.toString())
            field(entry.identity.metadata.source)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}

data class CloudRevision(
    val playlistId: String,
    val revisionId: String,
    val parents: List<String>,
    val playlistDigest: String,
    val deleted: Boolean = false,
)

data class CloudCheckpoint(
    val revisionId: String, val playlistDigest: String, val deleted: Boolean = false,
)

enum class CloudSyncAction { NONE, UPLOAD, DOWNLOAD, ADOPT, ADOPT_TOMBSTONE, CONFLICT }

/** Why a playlist needs the user's choice. The app shows it translated. */
enum class CloudConflictReason {
    IDENTITY_MISMATCH, INVALID_HISTORY, CONCURRENT_EDITS, MISSING_REVISIONS,
    CHECKPOINT_MISMATCH, DELETED_ON_DRIVE, DELETED_ON_PHONE, MISSING_REMOTE_HISTORY,
    LOCAL_MISSING,
}

/** Separate forks are never silently merged or discarded. */
data class CloudSyncDecision(
    val action: CloudSyncAction,
    val heads: List<CloudRevision>,
    val reason: CloudConflictReason? = null,
) {
    val head: CloudRevision? get() = heads.singleOrNull()
}

object CloudSyncPlanner {
    /** Every revision is append-only; a missing parent/duplicate ID is a conflict. */
    fun heads(revisions: List<CloudRevision>): List<CloudRevision>? {
        if (revisions.isEmpty()) return emptyList()
        val ids = revisions.map { it.revisionId }
        if (ids.size != ids.toSet().size) return null
        val byId = revisions.associateBy { it.revisionId }
        if (revisions.any { item ->
                item.revisionId.isBlank() || item.parents.distinct().size != item.parents.size ||
                    item.parents.any { parent -> parent == item.revisionId || parent !in byId } ||
                    item.parents.any { byId.getValue(it).playlistId != item.playlistId }
            }) return null
        // Every revision must be reachable from a valid root. Counting only
        // visible heads is insufficient: a disconnected cycle could otherwise
        // be silently ignored while a valid head still exists.
        val dependents = HashMap<String, MutableList<String>>()
        val remainingParents = HashMap<String, Int>()
        revisions.forEach { revision ->
            remainingParents[revision.revisionId] = revision.parents.size
            revision.parents.forEach { parent ->
                dependents.getOrPut(parent) { mutableListOf() }.add(revision.revisionId)
            }
        }
        val ready = java.util.ArrayDeque<String>()
        remainingParents.forEach { (id, count) -> if (count == 0) ready.addLast(id) }
        var visited = 0
        while (ready.isNotEmpty()) {
            val parentId = ready.removeFirst()
            visited++
            dependents[parentId].orEmpty().forEach { childId ->
                val pending = remainingParents.getValue(childId) - 1
                remainingParents[childId] = pending
                if (pending == 0) ready.addLast(childId)
            }
        }
        if (visited != revisions.size) return null // cycle, even in a side branch
        val ancestors = dependents.keys
        val current = revisions.filterNot { it.revisionId in ancestors }
        return current.takeIf { it.isNotEmpty() }
    }

    fun decide(
        playlistId: String,
        localDigest: String?,
        checkpoint: CloudCheckpoint?,
        revisions: List<CloudRevision>,
        locallyDeleted: Boolean = false,
    ): CloudSyncDecision {
        if (revisions.any { it.playlistId != playlistId })
            return CloudSyncDecision(CloudSyncAction.CONFLICT, emptyList(), CloudConflictReason.IDENTITY_MISMATCH)
        val heads = heads(revisions)
            ?: return CloudSyncDecision(CloudSyncAction.CONFLICT, emptyList(), CloudConflictReason.INVALID_HISTORY)
        if (heads.size > 1)
            return CloudSyncDecision(CloudSyncAction.CONFLICT, heads, CloudConflictReason.CONCURRENT_EDITS)
        val remote = heads.singleOrNull()
        if (checkpoint != null) {
            val acknowledged = revisions.firstOrNull {
                it.revisionId == checkpoint.revisionId
            } ?: return CloudSyncDecision(
                CloudSyncAction.CONFLICT, heads, CloudConflictReason.MISSING_REVISIONS,
            )
            // A checkpoint is bound to BOTH revision and content. A remote
            // document with the same ID but different digest must never be
            // treated as an unchanged version, even when the head matches.
            if (acknowledged.playlistDigest != checkpoint.playlistDigest ||
                acknowledged.deleted != checkpoint.deleted ||
                (acknowledged.deleted && !locallyDeleted)
            ) return CloudSyncDecision(
                CloudSyncAction.CONFLICT, heads, CloudConflictReason.CHECKPOINT_MISMATCH,
            )
        }
        // A tombstone is an explicit, append-only revision; never resurrect a
        // deleted playlist on a clean install, and never delete a present local copy.
        if (remote?.deleted == true) {
            return if (localDigest == null)
                CloudSyncDecision(CloudSyncAction.ADOPT_TOMBSTONE, heads)
            else CloudSyncDecision(CloudSyncAction.CONFLICT, heads,
                CloudConflictReason.DELETED_ON_DRIVE)
        }
        // A local deletion must survive the next sync. The user decides whether
        // to restore the cloud snapshot or append a remote tombstone.
        if (locallyDeleted) {
            return if (remote == null && checkpoint == null)
                CloudSyncDecision(CloudSyncAction.NONE, heads)
            else CloudSyncDecision(CloudSyncAction.CONFLICT, heads,
                CloudConflictReason.DELETED_ON_PHONE)
        }
        if (checkpoint == null) {
            val action = when {
                localDigest == null && remote == null -> CloudSyncAction.NONE
                localDigest == null -> CloudSyncAction.DOWNLOAD
                remote == null -> CloudSyncAction.UPLOAD
                localDigest == remote.playlistDigest -> CloudSyncAction.ADOPT
                else -> CloudSyncAction.CONFLICT
            }
            return CloudSyncDecision(action, heads)
        }
        if (remote == null)
            return CloudSyncDecision(CloudSyncAction.CONFLICT, heads, CloudConflictReason.MISSING_REMOTE_HISTORY)
        if (localDigest == null)
            return CloudSyncDecision(CloudSyncAction.CONFLICT, heads, CloudConflictReason.LOCAL_MISSING)
        val localChanged = localDigest != checkpoint.playlistDigest
        val remoteChanged = remote.revisionId != checkpoint.revisionId
        val action = when {
            !remoteChanged && localChanged -> CloudSyncAction.UPLOAD
            remoteChanged && !localChanged -> CloudSyncAction.DOWNLOAD
            remoteChanged && localChanged -> if (localDigest == remote.playlistDigest)
                CloudSyncAction.ADOPT else CloudSyncAction.CONFLICT
            else -> CloudSyncAction.NONE
        }
        return CloudSyncDecision(action, heads)
    }
}
