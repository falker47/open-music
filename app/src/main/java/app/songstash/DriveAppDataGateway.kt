package app.songstash

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

/** Google Drive appDataFolder only. Tokens are held in memory for one user-triggered sync. */
internal class DriveAppDataGateway(private val accessToken: String) {
    data class FileMeta(val id: String, val name: String, val description: String?)
    private val base = "https://www.googleapis.com/drive/v3/files"
    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun request(
        url: String, method: String = "GET", contentType: String? = null,
        payload: ByteArray? = null, limit: Int = 2_500_000,
    ): ByteArray {
        requireUserFacing(accessToken.isNotBlank(), R.string.error_drive_authorization_missing)
        requireUserFacing(url.startsWith("https://www.googleapis.com/"), R.string.error_drive_url_invalid)
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Authorization", "Bearer $accessToken")
            connection.setRequestProperty("Accept", "application/json")
            if (payload != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", contentType ?: "application/json")
                connection.setFixedLengthStreamingMode(payload.size)
                connection.outputStream.use { it.write(payload) }
            }
            val status = connection.responseCode
            if (status !in 200..299) {
                val retry = status == 429 || status >= 500
                throw UserFacingIOException(
                    if (retry) R.string.error_drive_http_retry else R.string.error_drive_http,
                    listOf(status))
            }
            val out = ByteArrayOutputStream()
            connection.inputStream.use { stream ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val bytes = stream.read(buffer)
                    if (bytes < 0) break
                    if (out.size() + bytes > limit)
                        throw UserFacingIOException(R.string.error_cloud_response_too_large)
                    out.write(buffer, 0, bytes)
                }
            }
            return out.toByteArray()
        } finally {
            connection.disconnect()
        }
    }

    /** Metadata-only listing is paginated; no audio data is read from Drive. */
    fun listFiles(): List<FileMeta> {
        val found = mutableListOf<FileMeta>()
        var pageToken: String? = null
        do {
            val args = listOf(
                "spaces=appDataFolder", "pageSize=1000",
                "q=" + encode("name contains '${CloudSnapshotCodec.PREFIX}' and trashed = false"),
                "fields=" + encode("nextPageToken,files(id,name,description)"),
            ) + listOfNotNull(pageToken?.let { "pageToken=" + encode(it) })
            val json = JSONObject(String(request("$base?" + args.joinToString("&")), Charsets.UTF_8))
            val records = json.optJSONArray("files")
                ?: throw UserFacingIOException(R.string.error_cloud_list_invalid)
            repeat(records.length()) { i ->
                val file = records.getJSONObject(i)
                found.add(FileMeta(
                    file.getString("id"), file.getString("name"),
                    file.optString("description").takeIf { it.isNotBlank() },
                ))
            }
            if (found.size > 10_000) throw UserFacingIOException(R.string.error_cloud_too_many_revisions)
            pageToken = json.optString("nextPageToken").takeIf { it.isNotBlank() }
        } while (pageToken != null)
        return found
    }

    fun download(id: String): String {
        requireUserFacing(id.isNotBlank() && id.length < 400, R.string.error_cloud_id_invalid)
        return String(request(base + "/" + encode(id) + "?alt=media"), Charsets.UTF_8)
    }

    /** Append-only multipart upload: remote history is never overwritten. */
    fun upload(name: String, description: String, body: String): String {
        requireUserFacing(name.startsWith(CloudSnapshotCodec.PREFIX) && name.endsWith(".json"), R.string.error_cloud_name_invalid)
        val metadata = JSONObject()
            .put("name", name)
            .put("description", description)
            .put("mimeType", "application/json")
            .put("parents", org.json.JSONArray().put("appDataFolder"))
        val boundary = "songstash-" + UUID.randomUUID().toString()
        val output = ByteArrayOutputStream()
        fun append(text: String) { output.write(text.toByteArray(Charsets.UTF_8)) }
        append("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n")
        append(metadata.toString())
        append("\r\n--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n")
        append(body)
        append("\r\n--$boundary--\r\n")
        if (output.size() > 2_500_000) throw UserFacingIOException(R.string.error_playlist_metadata_too_large)
        val reply = request(
            "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id",
            "POST", "multipart/related; boundary=$boundary", output.toByteArray(),
        )
        return JSONObject(String(reply, Charsets.UTF_8)).getString("id")
    }
}
