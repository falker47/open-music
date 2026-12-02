package app.openmusic

import android.content.Context
import android.util.AtomicFile
import app.openmusic.core.CloudCheckpoint
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** The journal contains only non-secret revision metadata, never access tokens or audio. */
internal data class CloudJournal(
    val binding: String? = null,
    val checkpoints: Map<String, CloudCheckpoint> = emptyMap(),
)

internal class CloudJournalStorage(context: Context) {
    private val file = AtomicFile(File(context.filesDir, "open-music-cloud-journal.json"))

    fun load(): CloudJournal {
        if (!file.baseFile.exists()) return CloudJournal()
        val root = JSONObject(file.openRead().bufferedReader(Charsets.UTF_8).use { it.readText() })
        requireUserFacing(root.optInt("schema") == 1, R.string.error_cloud_journal_incompatible)
        val items = root.optJSONArray("checkpoints") ?: JSONArray()
        requireUserFacing(items.length() <= 10_000, R.string.error_cloud_journal_too_large)
        val points = mutableMapOf<String, CloudCheckpoint>()
        repeat(items.length()) { i ->
            val point = items.getJSONObject(i)
            val id = point.getString("playlistId")
            requireUserFacing(id.isNotBlank() && !points.containsKey(id), R.string.error_cloud_journal_invalid)
            points[id] = CloudCheckpoint(point.getString("revisionId"),
                point.getString("digest"), point.optBoolean("deleted", false))
        }
        return CloudJournal(if (root.isNull("binding")) null else root.optString("binding").takeIf { it.isNotBlank() }, points)
    }

    fun save(journal: CloudJournal) {
        val items = JSONArray()
        journal.checkpoints.forEach { (playlistId, point) ->
            items.put(JSONObject().put("playlistId", playlistId)
                .put("revisionId", point.revisionId).put("digest", point.playlistDigest)
                .put("deleted", point.deleted))
        }
        val bytes = JSONObject().put("schema", 1)
            .put("binding", journal.binding ?: JSONObject.NULL)
            .put("checkpoints", items).toString().toByteArray(Charsets.UTF_8)
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (failure: Exception) {
            file.failWrite(stream)
            throw failure
        }
    }

    /** Forget the account binding only on explicit disconnect; local playlists remain. */
    fun disconnect() = save(CloudJournal())
}
