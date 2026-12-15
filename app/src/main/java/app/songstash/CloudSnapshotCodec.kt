package app.songstash

import app.songstash.core.CloudPlaylistDigest
import app.songstash.core.CloudRevision
import app.songstash.core.PortablePlaylist
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Portable JSON v1 is nested unchanged; cloud-only revision metadata remains separate. */
internal object CloudSnapshotCodec {
    // "om-sync-v1" predates the rename (#30): kept so revisions already in appData stay readable.
    const val BINDING_NAME = "om-sync-v1-binding.json"
    const val PREFIX = "om-sync-v1-"

    fun name(revisionId: String): String = "$PREFIX$revisionId.json"

    fun metadata(revision: CloudRevision): JSONObject = JSONObject()
        .put("schema", 1)
        .put("playlistId", revision.playlistId)
        .put("revisionId", revision.revisionId)
        .put("parents", JSONArray(revision.parents))
        .put("digest", revision.playlistDigest)
        .put("deleted", revision.deleted)

    fun parse(file: DriveAppDataGateway.FileMeta): CloudRevision {
        requireUserFacing(file.name.startsWith(PREFIX) && file.name != BINDING_NAME, R.string.error_cloud_document_unknown)
        requireUserFacing(file.description != null && file.description.length <= 4096, R.string.error_cloud_metadata_missing)
        val json = JSONObject(file.description)
        requireUserFacing(json.optInt("schema") == 1, R.string.error_cloud_version_unsupported)
        val playlistId = json.getString("playlistId")
        val revisionId = json.getString("revisionId")
        val digest = json.getString("digest")
        requireUserFacing(playlistId.isNotBlank() && playlistId.length <= 250, R.string.error_cloud_playlist_id_invalid)
        requireUserFacing(revisionId == UUID.fromString(revisionId).toString() &&
            file.name == name(revisionId), R.string.error_cloud_revision_invalid)
        requireUserFacing(Regex("[a-f0-9]{64}").matches(digest), R.string.error_cloud_digest_invalid)
        val array = json.getJSONArray("parents")
        requireUserFacing(array.length() <= 20, R.string.error_cloud_history_too_complex)
        val parents = List(array.length()) { array.getString(it) }
        requireUserFacing(parents.all { p -> p == UUID.fromString(p).toString() }, R.string.error_cloud_history_invalid)
        return CloudRevision(playlistId, revisionId, parents, digest,
            json.optBoolean("deleted", false))
    }

    fun encode(revision: CloudRevision, playlist: PortablePlaylist): String {
        requireUserFacing(!revision.deleted && revision.playlistId == playlist.playlistId &&
            revision.playlistDigest == CloudPlaylistDigest.of(playlist), R.string.error_local_snapshot_inconsistent)
        return JSONObject().put("schema", 1)
            .put("revision", metadata(revision))
            .put("playlist", PortableJson.toObject(playlist))
            .toString()
    }

    /** A deletion is revision metadata only: no audio or playlist snapshot is removed remotely. */
    fun encodeDeleted(revision: CloudRevision): String {
        requireUserFacing(revision.deleted, R.string.error_cloud_deletion_invalid)
        return JSONObject().put("schema", 1).put("revision", metadata(revision)).toString()
    }

    fun decode(content: String, expected: CloudRevision): PortablePlaylist {
        requireUserFacing(content.toByteArray(Charsets.UTF_8).size <= 2_000_000, R.string.error_cloud_playlist_too_large)
        val json = JSONObject(content)
        requireUserFacing(json.optInt("schema") == 1, R.string.error_cloud_snapshot_unsupported)
        val info = json.getJSONObject("revision")
        val actual = parse(DriveAppDataGateway.FileMeta(
            "_", name(expected.revisionId), info.toString(),
        ))
        requireUserFacing(actual == expected && !actual.deleted, R.string.error_cloud_snapshot_altered)
        val playlist = PortableJson.fromObject(json.getJSONObject("playlist"))
        requireUserFacing(playlist.playlistId == expected.playlistId &&
            CloudPlaylistDigest.of(playlist) == expected.playlistDigest, R.string.error_cloud_playlist_sha_mismatch)
        return playlist
    }

    fun binding(id: String): String = JSONObject()
        .put("schema", 1).put("binding", id).toString()

    fun decodeBinding(body: String): String {
        val json = JSONObject(body)
        requireUserFacing(json.optInt("schema") == 1, R.string.error_cloud_account_incompatible)
        val id = json.getString("binding")
        requireUserFacing(id == UUID.fromString(id).toString(), R.string.error_cloud_identity_invalid)
        return id
    }
}
