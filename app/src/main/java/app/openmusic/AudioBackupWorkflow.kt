package app.openmusic

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import app.openmusic.core.AudioBackupDisposition
import app.openmusic.core.AudioBackupFile
import app.openmusic.core.AudioBackupFilename
import app.openmusic.core.AudioBackupManifest
import app.openmusic.core.AudioBackupPlanner
import app.openmusic.core.AudioFingerprint
import app.openmusic.core.AudioFingerprintReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Manual, user-driven backup/restore. Never starts on app launch or normal
 * playlist metadata synchronization. Only SAF-selected audio is transferred.
 */
internal class AudioBackupWorkflow(
    private val context: Context,
    private val gateway: DriveAudioBackupGateway,
) {
    data class BackupSummary(val uploaded: Int, val deduplicated: Int, val account: String)
    data class RestoreSummary(val downloaded: Int, val alreadyPresent: Int)
    private val preferences = context.getSharedPreferences(
        "open-music-audio-backup-v1", Context.MODE_PRIVATE)

    private fun validateNetwork(allowMetered: Boolean) {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE)
            as ConnectivityManager
        val active = manager.activeNetwork ?: throw UserFacingIOException(R.string.error_connection_unavailable)
        val caps = manager.getNetworkCapabilities(active)
            ?: throw UserFacingIOException(R.string.error_connection_unavailable)
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))
            throw UserFacingIOException(R.string.error_no_internet)
        if (manager.isActiveNetworkMetered && !allowMetered)
            throw UserFacingIOException(R.string.error_metered_needs_consent)
    }

    /** Never silently rebind a previous folder to another Google account. */
    private fun folder(create: Boolean, automatic: Boolean = false): Pair<String, String>? {
        val account = gateway.accountMarker()
        val previousAccount = preferences.getString("accountMarker", null)
        val previousFolder = preferences.getString("folderId", null)
        // A second device has no local folder ID, but must discover the existing
        // app-created folder without accidentally creating an empty backup.
        val folderId = AudioBackupConsent(context.noBackupFilesDir).resolveFolder(
            account, previousAccount, previousFolder, automatic,
        ) { saved ->
            if (create) gateway.findOrCreateFolder(saved) else gateway.findExistingFolder(saved)
        } ?: return null
        if (!preferences.edit()
                .putString("accountMarker", account)
                .putString("folderId", folderId)
                .commit()) throw UserFacingIOException(R.string.error_backup_identity_not_saved)
        return folderId to account
    }

    /** Read a snapshot of remote file inventory, with no user audio download. */
    suspend fun available(): List<AudioBackupFile> = withContext(Dispatchers.IO) {
        validateNetwork(allowMetered = true) // listing only, no private media bytes
        val (folderId, account) = folder(create = false) ?: return@withContext emptyList()
        val files = gateway.listBackedUpFiles(folderId)
        AudioBackupPlanner.requireValid(
            AudioBackupManifest(1, folderId, account, files), folderId, account)
        files
    }

    private fun name(uri: Uri): String {
        val cursor = context.contentResolver.query(
            uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?: throw UserFacingIOException(R.string.error_audio_name_unavailable)
        cursor.use {
            if (!it.moveToFirst()) throw UserFacingIOException(R.string.error_audio_file_unavailable)
            val index = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index < 0) throw UserFacingIOException(R.string.error_audio_name_missing)
            return AudioBackupFilename.sanitize(it.getString(index) ?: "")
        }
    }

    private fun inspect(uri: Uri): AudioBackupFile {
        requireUserFacing(uri.scheme == "content", R.string.error_select_with_android_picker)
        val mime = context.contentResolver.getType(uri).orEmpty()
        requireUserFacing(mime.startsWith("audio/"), R.string.error_select_music_file)
        val stream = context.contentResolver.openInputStream(uri)
            ?: throw UserFacingIOException(R.string.error_audio_unreadable)
        val fingerprint = AudioFingerprintReader.inspect(stream)
        requireUserFacing(fingerprint.sizeBytes > 0, R.string.error_audio_empty)
        return AudioBackupFile(
            name = name(uri),
            sha256 = fingerprint.sha256,
            sizeBytes = fingerprint.sizeBytes,
            mimeType = mime,
        )
    }

    private fun readRange(uri: Uri, offset: Long, count: Int): ByteArray {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw UserFacingIOException(R.string.error_original_file_unavailable)
        return input.use { stream ->
            var skipped = 0L
            while (skipped < offset) {
                val value = stream.skip(offset - skipped)
                if (value > 0) skipped += value
                else {
                    if (stream.read() < 0) throw UserFacingIOException(R.string.error_audio_changed_during_upload)
                    skipped++
                }
            }
            val buffer = ByteArray(count)
            var done = 0
            while (done < count) {
                val n = stream.read(buffer, done, count - done)
                if (n < 0) throw UserFacingIOException(R.string.error_audio_truncated_during_upload)
                if (n > 0) done += n
            }
            buffer
        }
    }

    private suspend fun upload(uri: Uri, file: AudioBackupFile, folderId: String): String =
        gateway.upload(folderId, file) { offset, count -> readRange(uri, offset, count) }

    /** Explicitly selected files retain the original 40-file safety limit. */
    suspend fun backupSelected(
        selected: List<Uri>,
        allowMetered: Boolean,
        onProgress: (completed: Int, total: Int) -> Unit,
    ): BackupSummary = backupFiles(selected, allowMetered, 40, false, onProgress)

    /** Music-library transfer is a separate, explicitly confirmed operation. */
    suspend fun backupLibrary(
        localMusic: List<Uri>,
        allowMetered: Boolean,
        automatic: Boolean,
        onProgress: (completed: Int, total: Int) -> Unit,
    ): BackupSummary = backupFiles(localMusic, allowMetered, 5000, automatic, onProgress)

    private suspend fun backupFiles(
        selected: List<Uri>,
        allowMetered: Boolean,
        maxFiles: Int,
        automatic: Boolean,
        onProgress: (completed: Int, total: Int) -> Unit,
    ): BackupSummary = withContext(Dispatchers.IO) {
        val uris = selected.distinct()
        if (uris.size !in 1..maxFiles)
            throw UserFacingArgumentException(R.string.error_backup_file_limit, listOf(maxFiles))
        validateNetwork(allowMetered)
        val (folderId, account) = folder(create = true, automatic = automatic)
            ?: throw UserFacingIOException(R.string.error_backup_folder_unavailable)
        val remote = gateway.listBackedUpFiles(folderId)
        val local = uris.map { uri ->
            currentCoroutineContext().ensureActive()
            inspect(uri)
        }
        val plans = AudioBackupPlanner.planUpload(
            local, AudioBackupManifest(1, folderId, account, remote))
        var added = 0
        var skipped = 0
        plans.forEachIndexed { index, item ->
            currentCoroutineContext().ensureActive()
            when (item.disposition) {
                AudioBackupDisposition.REMOTE_EXISTS,
                AudioBackupDisposition.REUSE_LOCAL_CONTENT -> skipped++
                AudioBackupDisposition.UPLOAD,
                AudioBackupDisposition.RENAME_ON_UPLOAD -> {
                    val payload = item.file.copy(name = item.proposedRemoteName)
                    upload(uris[index], payload, folderId)
                    added++
                }
            }
            withContext(Dispatchers.Main) { onProgress(index + 1, plans.size) }
        }
        BackupSummary(added, skipped, account)
    }

    /**
     * The remote ID must exist in our current listed inventory. Then download
     * and verify in disposable cache before a SAF destination is created.
     */
    suspend fun stageRestore(file: AudioBackupFile): File = withContext(Dispatchers.IO) {
        validateNetwork(allowMetered = true) // user explicitly selected this file
        val (folderId, account) = folder(create = false)
            ?: throw UserFacingIOException(R.string.error_no_drive_backup_configured)
        val inventory = gateway.listBackedUpFiles(folderId)
        AudioBackupPlanner.requireValid(
            AudioBackupManifest(1, folderId, account, inventory), folderId, account)
        requireUserFacing(inventory.any { it.remoteFileId == file.remoteFileId &&
            it.sha256 == file.sha256 && it.sizeBytes == file.sizeBytes }, R.string.error_remote_file_changed)
        val temp = gateway.stageVerifiedDownload(context, file)
        try {
            currentCoroutineContext().ensureActive()
            temp
        } catch (cancel: CancellationException) {
            temp.delete()
            throw cancel
        }
    }

    /** Both callers pass a new document returned by ACTION_CREATE_DOCUMENT or createFile. */
    suspend fun restoreToDocument(
        file: AudioBackupFile, verifiedTemp: File, destination: Uri,
    ): Unit = withContext(Dispatchers.IO) {
        require(destination.scheme == "content")
        try {
            if (!AudioBackupPlanner.verifyDownloaded(file, verifiedTemp.inputStream()))
                throw UserFacingIOException(R.string.error_temporary_backup_corrupt)
            val target = context.contentResolver.openOutputStream(destination, "w")
                ?: throw UserFacingIOException(R.string.error_destination_not_writable)
            target.use { output -> verifiedTemp.inputStream().use { it.copyTo(output) } }
            val check = context.contentResolver.openInputStream(destination)
                ?: throw UserFacingIOException(R.string.error_restore_not_verifiable)
            if (!AudioBackupPlanner.verifyDownloaded(file, check))
                throw UserFacingIOException(R.string.error_restore_sha_mismatch)
        } finally { verifiedTemp.delete() }
    }
    /**
     * Restore all selected Drive records into a user-chosen SAF directory.
     * Existing user documents are never overwritten or deleted. Every new
     * document is verified before it can be counted as restored.
     */
    suspend fun restoreLibrary(
        selected: List<AudioBackupFile>,
        destinationTree: Uri,
        allowMetered: Boolean,
        onProgress: (completed: Int, total: Int) -> Unit,
    ): RestoreSummary = withContext(Dispatchers.IO) {
        requireUserFacing(selected.isNotEmpty() && selected.size <= 5000, R.string.error_restore_limit)
        requireUserFacing(destinationTree.scheme == "content", R.string.error_choose_folder_with_android)
        validateNetwork(allowMetered)
        val (folderId, account) = folder(create = false)
            ?: throw UserFacingIOException(R.string.error_no_drive_backup)
        val remote = gateway.listBackedUpFiles(folderId)
        AudioBackupPlanner.requireValid(
            AudioBackupManifest(1, folderId, account, remote), folderId, account)
        val byId = remote.associateBy { it.remoteFileId }
        selected.forEach { file ->
            val current = byId[file.remoteFileId]
            requireUserFacing(current != null && current.sha256 == file.sha256 &&
                current.sizeBytes == file.sizeBytes && current.name == file.name, R.string.error_drive_content_changed)
        }
        val target = DocumentFile.fromTreeUri(context, destinationTree)
            ?: throw UserFacingIOException(R.string.error_destination_folder_inaccessible)
        requireUserFacing(target.isDirectory && target.canWrite(), R.string.error_selected_folder_not_writable)
        val existing = target.listFiles()
        val takenNames = existing.mapNotNull { it.name }.toMutableSet()
        val knownUris = existing.mapTo(mutableSetOf()) { it.uri }
        val unique = selected.distinctBy { it.fingerprint }
        val wantedSizes = unique.mapTo(mutableSetOf()) { it.sizeBytes }
        val existingContent = mutableSetOf<AudioFingerprint>()
        for (document in existing) {
            currentCoroutineContext().ensureActive()
            if (!document.isFile) continue
            val size = document.length()
            // Some providers return zero when the size is unknown. Verify actual bytes.
            if (size > 0 && size !in wantedSizes) continue
            try {
                context.contentResolver.openInputStream(document.uri)?.let {
                    existingContent.add(AudioFingerprintReader.inspect(it))
                }
            } catch (_: IOException) {
                // Keep the unreadable document's name reserved.
            } catch (_: SecurityException) {
                // The directory grant may exclude an individual child.
            }
        }
        var restored = 0
        var skipped = 0
        unique.forEachIndexed { index, file ->
            currentCoroutineContext().ensureActive()
            val name = AudioBackupPlanner.restoreNameIfMissing(file, takenNames, existingContent)
            if (name == null) {
                skipped++
            } else {
                // Stage BEFORE creating a document, so a network failure leaves
                // the user's destination untouched.
                val temporary = gateway.stageVerifiedDownload(context, file)
                var created: DocumentFile? = null
                try {
                    currentCoroutineContext().ensureActive()
                    val newDoc = target.createFile(file.mimeType, name)
                        ?: throw UserFacingIOException(R.string.error_restore_create_failed, listOf(name))
                    if (!knownUris.add(newDoc.uri))
                        throw UserFacingIOException(R.string.error_provider_returned_existing)
                    created = newDoc
                    restoreToDocument(file, temporary, newDoc.uri)
                    val actualName = newDoc.name ?: name
                    takenNames.add(actualName)
                    existingContent.add(file.fingerprint)
                    restored++
                } catch (failure: Exception) {
                    created?.delete() // only the new, incomplete document
                    throw failure
                } finally {
                    temporary.delete()
                }
            }
            withContext(Dispatchers.Main) { onProgress(index + 1, unique.size) }
        }
        RestoreSummary(restored, skipped)
    }

}
