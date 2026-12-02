package app.openmusic

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.openmusic.core.AudioBackupFile
import app.openmusic.core.AudioClassification
import app.openmusic.core.ManualAudioOverride
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Contextual actions only: no new home screen or automatic background upload. */
internal data class AudioBackupActions(
    val onSelectForBackup: () -> Unit,
    val onBackupLibrary: () -> Unit,
    val onBrowseRestores: () -> Unit,
    val onDisableAutoBackup: () -> Unit,
    val autoBackupEnabled: Boolean,
    val busy: Boolean,
)

private enum class BackupCommand {
    NONE, UPLOAD, UPLOAD_LIBRARY, AUTO_UPLOAD, LIST_REMOTE, STAGE_RESTORE, RESTORE_LIBRARY
}

private fun librarySignature(items: List<AudioFile>): String {
    val fields = items.sortedBy { it.uri }.joinToString("\u0000") { item ->
        item.uri + ":" + item.sizeBytes + ":" + item.modifiedSeconds
    }
    return MessageDigest.getInstance("SHA-256")
        .digest(fields.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
}

@Composable
internal fun rememberAudioBackupActions(
    audioFiles: List<AudioFile>,
    manualKinds: Map<String, ManualAudioOverride>,
    scanGeneration: Int,
    cloudLinked: Boolean,
    onMessage: (String) -> Unit,
): AudioBackupActions {
    val context = LocalContext.current
    val latestMessage by rememberUpdatedState(onMessage)
    val scope = rememberCoroutineScope()
    val preferences = remember(context) {
        context.getSharedPreferences("open-music-audio-library-sync-v1", 0)
    }
    val libraryMusic = remember(audioFiles, manualKinds) {
        audioFiles.filter { file ->
            AudioClassification.isMusic(file.isMusic, file.stamp(), manualKinds)
        }.distinctBy { it.uri }
    }
    val libraryHash = remember(libraryMusic) { librarySignature(libraryMusic) }
    // noBackupFilesDir does not migrate to a new device with Android Auto Backup:
    // an old SharedPreferences toggle alone is NOT consent to upload that device's audio.
    val consent = remember(context) { AudioBackupConsent(context.noBackupFilesDir) }
    var autoEnabled by remember(consent) { mutableStateOf(consent.account() != null) }
    var consentGeneration by remember { mutableIntStateOf(0) }
    var requestedConsentGeneration by remember { mutableIntStateOf(0) }
    var wasCloudLinked by remember { mutableStateOf(cloudLinked) }
    var offerDriveRestore by remember { mutableStateOf(false) }
    var enableAutoAfterUpload by remember { mutableStateOf(false) }
    var libraryMode by remember { mutableStateOf(false) }
    var restoreAllTree by remember { mutableStateOf<Uri?>(null) }
    var confirmRestoreAll by remember { mutableStateOf(false) }
    var savedLibraryHash by remember { mutableStateOf("") }
    var lastAutoAttempt by remember { mutableIntStateOf(-1) }

    var selectedUris by remember { mutableStateOf(emptyList<Uri>()) }
    var allowMetered by remember { mutableStateOf(false) }
    var confirmUpload by remember { mutableStateOf(false) }
    var showRemote by remember { mutableStateOf(false) }
    var remoteFiles by remember { mutableStateOf(emptyList<AudioBackupFile>()) }
    var selectedRemote by remember { mutableStateOf<AudioBackupFile?>(null) }
    var stagedTemp by remember { mutableStateOf<java.io.File?>(null) }
    var action by remember { mutableStateOf(BackupCommand.NONE) }
    var busy by remember { mutableStateOf(false) }
    var authorizing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf("") }
    var pendingJob by remember { mutableStateOf<Job?>(null) }
    var runningAutomatic by remember { mutableStateOf(false) }

    val treePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            restoreAllTree = uri
            allowMetered = false
            confirmRestoreAll = true
        }
    }

    val destinationPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { destination ->
        val temporary = stagedTemp
        val selected = selectedRemote
        stagedTemp = null
        selectedRemote = null
        if (destination == null || temporary == null || selected == null) {
            temporary?.delete()
        } else {
            pendingJob = scope.launch {
                busy = true
                progress = context.getString(R.string.restore_saving_track)
                try {
                    AudioBackupWorkflow(context, DriveAudioBackupGateway(""))
                        .restoreToDocument(selected, temporary, destination)
                    latestMessage(context.getString(R.string.restore_track_done))
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    latestMessage(context.getString(R.string.restore_failed,
                        context.userMessage(error)))
                } finally {
                    busy = false
                    pendingJob = null
                    temporary.delete()
                }
            }
        }
    }

    val authorization = rememberAudioBackupDriveAccess(
        onAuthorized = { token ->
            val requested = action
            val generation = requestedConsentGeneration
            action = BackupCommand.NONE
            authorizing = false
            if (requested != BackupCommand.NONE && !busy) {
                pendingJob = scope.launch {
                    busy = true
                    runningAutomatic = requested == BackupCommand.AUTO_UPLOAD
                    try {
                        val flow = AudioBackupWorkflow(context, DriveAudioBackupGateway(token))
                        when (requested) {
                            BackupCommand.UPLOAD, BackupCommand.UPLOAD_LIBRARY,
                            BackupCommand.AUTO_UPLOAD -> {
                                progress = context.getString(
                                    if (requested == BackupCommand.UPLOAD)
                                        R.string.backup_preparing_selection
                                    else R.string.backup_preparing_library)
                                val summary = if (requested == BackupCommand.UPLOAD)
                                    flow.backupSelected(selectedUris, allowMetered) {
                                        done, total -> progress =
                                            context.getString(R.string.backup_progress_files, done, total)
                                    }
                                else flow.backupLibrary(selectedUris, allowMetered, runningAutomatic) {
                                    done, total -> progress =
                                        context.getString(R.string.backup_progress_library, done, total)
                                }
                                if (requested != BackupCommand.UPLOAD) {
                                    if (requested == BackupCommand.UPLOAD_LIBRARY &&
                                        generation == consentGeneration) {
                                        if (enableAutoAfterUpload) consent.grant(summary.account)
                                        else consent.revoke()
                                        autoEnabled = consent.account() != null
                                    }
                                    preferences.edit()
                                        .putString("lastSuccessfulLibraryHash", savedLibraryHash)
                                        .apply()
                                }
                                latestMessage(context.getString(R.string.backup_done,
                                    summary.uploaded, summary.deduplicated))
                                selectedUris = emptyList()
                                libraryMode = false
                            }
                            BackupCommand.LIST_REMOTE -> {
                                progress = context.getString(R.string.backup_reading_remote)
                                val items = flow.available()
                                if (items.isEmpty()) latestMessage(context.getString(R.string.backup_remote_empty))
                                else {
                                    remoteFiles = items.sortedBy { it.name.lowercase() }
                                    showRemote = true
                                }
                            }
                            BackupCommand.STAGE_RESTORE -> {
                                val file = selectedRemote
                                    ?: userFacingError(R.string.error_no_track_selected)
                                progress = context.getString(R.string.restore_downloading_track)
                                val temporary = flow.stageRestore(file)
                                stagedTemp = temporary
                                destinationPicker.launch(file.name)
                            }
                            BackupCommand.RESTORE_LIBRARY -> {
                                val directory = restoreAllTree
                                    ?: userFacingError(R.string.error_no_folder_selected)
                                progress = context.getString(R.string.restore_library_running)
                                val summary = flow.restoreLibrary(remoteFiles, directory, allowMetered) {
                                    done, total ->
                                    progress = context.getString(R.string.restore_progress_library, done, total)
                                }
                                latestMessage(context.getString(R.string.restore_library_done,
                                    summary.downloaded, summary.alreadyPresent))
                                restoreAllTree = null
                            }
                            BackupCommand.NONE -> Unit
                        }
                    } catch (cancel: CancellationException) {
                        latestMessage(context.getString(R.string.transfer_interrupted))
                        throw cancel
                    } catch (error: BackupAccountMismatch) {
                        consentGeneration++
                        try {
                            consent.revoke()
                            autoEnabled = false
                            latestMessage(context.userMessage(error))
                        } catch (revokeError: java.io.IOException) {
                            latestMessage(context.getString(R.string.messages_joined,
                                context.userMessage(error), context.userMessage(revokeError)))
                        }
                    } catch (error: Exception) {
                        latestMessage(context.getString(R.string.backup_failed,
                            context.userMessage(error, R.string.operation_failed)))
                    } finally {
                        busy = false
                        runningAutomatic = false
                        pendingJob = null
                    }
                }
            }
        },
        onError = {
            error ->
            action = BackupCommand.NONE
            authorizing = false
            latestMessage(error)
        },
    )

    fun start(command: BackupCommand) {
        if (busy || authorizing) return
        authorizing = true
        action = command
        requestedConsentGeneration = consentGeneration
        authorization()
    }

    // Ask once immediately after playlist Drive changes from unlinked to linked.
    // This is only a local offer; audio Drive OAuth/download need a separate
    // affirmative choice. It does not run on every app startup.
    LaunchedEffect(cloudLinked) {
        if (!wasCloudLinked && cloudLinked) offerDriveRestore = true
        wasCloudLinked = cloudLinked
    }

    // Consent is persisted; after a future successful MediaStore scan an
    // opted-in user can upload new or modified tracks while the app is open.
    // Network remains Wi-Fi/unmetered only, without storing OAuth tokens.
    LaunchedEffect(scanGeneration, autoEnabled, cloudLinked) {
        if (scanGeneration > 0 && autoEnabled && cloudLinked &&
            lastAutoAttempt != scanGeneration &&
            libraryMusic.size in 1..5000 &&
            preferences.getString("lastSuccessfulLibraryHash", null) != libraryHash &&
            !busy && !authorizing) {
            lastAutoAttempt = scanGeneration
            selectedUris = libraryMusic.map { Uri.parse(it.uri) }
            savedLibraryHash = libraryHash
            allowMetered = false
            libraryMode = true
            start(BackupCommand.AUTO_UPLOAD)
        }
    }

    val selector = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.size > 40) latestMessage(context.getString(R.string.backup_select_max))
        else if (uris.isNotEmpty()) {
            selectedUris = uris
            libraryMode = false
            allowMetered = false
            confirmUpload = true
        }
    }

    if (offerDriveRestore) {
        AlertDialog(
            onDismissRequest = { offerDriveRestore = false },
            title = { Text(stringResource(R.string.restore_offer_title)) },
            text = {
                Text(stringResource(R.string.restore_offer_message))
            },
            confirmButton = {
                TextButton(onClick = {
                    offerDriveRestore = false
                    start(BackupCommand.LIST_REMOTE)
                }) { Text(stringResource(R.string.restore_offer_search)) }
            },
            dismissButton = {
                TextButton(onClick = { offerDriveRestore = false }) {
                    Text(stringResource(R.string.not_now))
                }
            },
        )
    }

    if (confirmUpload) {
        AlertDialog(
            onDismissRequest = {
                confirmUpload = false
                selectedUris = emptyList()
                libraryMode = false
            },
            title = { Text(stringResource(if (libraryMode) R.string.backup_library_title
                else R.string.backup_files_title)) },
            text = {
                Column {
                    Text(pluralStringResource(
                        if (libraryMode) R.plurals.backup_confirm_library
                        else R.plurals.backup_confirm_selected,
                        selectedUris.size, selectedUris.size))
                    if (libraryMode) {
                        Spacer(Modifier.height(8.dp))
                        Row {
                            Checkbox(checked = enableAutoAfterUpload,
                                onCheckedChange = { enableAutoAfterUpload = it })
                            Text(stringResource(R.string.backup_auto_option), modifier = Modifier
                                .clickable { enableAutoAfterUpload = !enableAutoAfterUpload }
                                .padding(top = 12.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row {
                        Checkbox(
                            checked = allowMetered,
                            onCheckedChange = { allowMetered = it },
                        )
                        Text(
                            stringResource(R.string.backup_allow_metered),
                            modifier = Modifier.clickable { allowMetered = !allowMetered }
                                .padding(top = 12.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmUpload = false
                    if (libraryMode) {
                        savedLibraryHash = libraryHash
                        start(BackupCommand.UPLOAD_LIBRARY)
                    } else start(BackupCommand.UPLOAD)
                }) { Text(stringResource(R.string.backup_upload)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    confirmUpload = false
                    selectedUris = emptyList()
                    libraryMode = false
                }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    if (showRemote) {
        AlertDialog(
            onDismissRequest = { showRemote = false },
            title = { Text(stringResource(R.string.restore_one_title)) },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 310.dp)) {
                    items(remoteFiles, key = { it.remoteFileId.orEmpty() }) { file ->
                        Text(
                            file.name,
                            modifier = Modifier.fillMaxWidth()
                                .clickable {
                                    showRemote = false
                                    selectedRemote = file
                                    start(BackupCommand.STAGE_RESTORE)
                                }
                                .padding(vertical = 14.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showRemote = false
                    treePicker.launch(null)
                }) { Text(stringResource(R.string.restore_all)) }
            },
            dismissButton = {
                TextButton(onClick = { showRemote = false }) { Text(stringResource(R.string.close)) }
            },
        )
    }

    if (confirmRestoreAll) {
        AlertDialog(
            onDismissRequest = { confirmRestoreAll = false; restoreAllTree = null },
            title = { Text(stringResource(R.string.restore_all_title)) },
            text = {
                Column {
                    Text(pluralStringResource(R.plurals.restore_all_confirm,
                        remoteFiles.size, remoteFiles.size))
                    Spacer(Modifier.height(12.dp))
                    Row {
                        Checkbox(checked = allowMetered, onCheckedChange = { allowMetered = it })
                        Text(stringResource(R.string.restore_allow_metered),
                            modifier = Modifier.clickable { allowMetered = !allowMetered }
                                .padding(top = 12.dp))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmRestoreAll = false
                    start(BackupCommand.RESTORE_LIBRARY)
                }) { Text(stringResource(R.string.restore_download_all)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmRestoreAll = false; restoreAllTree = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    if (busy) {
        AlertDialog(
            onDismissRequest = { },
            title = { Text(stringResource(R.string.transfer_title)) },
            text = {
                Column {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Spacer(Modifier.height(10.dp))
                    Text(progress)
                }
            },
            confirmButton = {
                TextButton(onClick = { pendingJob?.cancel() }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    return AudioBackupActions(
        onSelectForBackup = {
            if (!busy && !authorizing) selector.launch(arrayOf("audio/*"))
        },
        onBackupLibrary = {
            if (!busy && !authorizing) {
                if (libraryMusic.isEmpty()) latestMessage(context.getString(R.string.backup_scan_first))
                else if (libraryMusic.size > 5000)
                    latestMessage(context.getString(R.string.backup_library_limit))
                else {
                    selectedUris = libraryMusic.map { Uri.parse(it.uri) }
                    savedLibraryHash = libraryHash
                    libraryMode = true
                    enableAutoAfterUpload = autoEnabled
                    allowMetered = false
                    confirmUpload = true
                }
            }
        },
        onBrowseRestores = {
            if (!busy && !authorizing) start(BackupCommand.LIST_REMOTE)
        },
        onDisableAutoBackup = {
            consentGeneration++
            if (action == BackupCommand.AUTO_UPLOAD) action = BackupCommand.NONE
            if (runningAutomatic) pendingJob?.cancel()
            try {
                consent.revoke()
                autoEnabled = false
                latestMessage(context.getString(R.string.backup_auto_disabled))
            } catch (error: java.io.IOException) {
                latestMessage(context.userMessage(error))
            }
        },
        autoBackupEnabled = autoEnabled,
        busy = busy || authorizing,
    )
}
