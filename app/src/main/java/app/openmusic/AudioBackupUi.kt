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
import androidx.compose.ui.unit.dp
import app.openmusic.core.AudioBackupFile
import app.openmusic.core.AudioBackupPlanner
import app.openmusic.core.AudioClassification
import app.openmusic.core.AudioFingerprint
import app.openmusic.core.AudioRestorePlan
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

/**
 * Content already on the phone, anywhere in the scanned library. Only files whose
 * size matches a Drive file are hashed, reusing the shared SHA-256 cache.
 */
private suspend fun localLibraryContent(
    audioFiles: List<AudioFile>,
    remote: List<AudioBackupFile>,
    hashCache: MediaHashCache,
): Set<AudioFingerprint> {
    val wantedSizes = remote.mapTo(HashSet()) { it.sizeBytes }
    val content = HashSet<AudioFingerprint>()
    audioFiles.distinctBy { it.uri }.filter { it.sizeBytes in wantedSizes }.forEach { file ->
        try {
            content.add(AudioFingerprint(hashCache.sha256(file), file.sizeBytes))
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // Unreadable here: treat as missing, so the user can still download it.
        }
    }
    hashCache.flush()
    return content
}

@Composable
internal fun rememberAudioBackupActions(
    audioFiles: List<AudioFile>,
    manualKinds: Map<String, ManualAudioOverride>,
    scanGeneration: Int,
    cloudLinked: Boolean,
    hashCache: MediaHashCache,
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
    var restorePlan by remember { mutableStateOf(AudioRestorePlan(emptyList(), emptyList())) }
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
                progress = "Verifica e salvataggio del brano"
                try {
                    AudioBackupWorkflow(context, DriveAudioBackupGateway(""))
                        .restoreToDocument(selected, temporary, destination)
                    latestMessage("Brano ripristinato. Scansiona la libreria per ricollegare le playlist.")
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    latestMessage("Ripristino non riuscito: " +
                        (error.localizedMessage ?: "errore"))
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
                                progress = if (requested == BackupCommand.UPLOAD)
                                    "Preparazione backup selezionato"
                                    else "Preparazione libreria musicale"
                                val summary = if (requested == BackupCommand.UPLOAD)
                                    flow.backupSelected(selectedUris, allowMetered) {
                                        done, total -> progress = "Backup audio: " + done + "/" + total
                                    }
                                else flow.backupLibrary(selectedUris, allowMetered, runningAutomatic) {
                                    done, total -> progress = "Backup libreria: " + done + "/" + total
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
                                latestMessage("Backup: " + summary.uploaded +
                                    " caricati, " + summary.deduplicated + " già presenti")
                                selectedUris = emptyList()
                                libraryMode = false
                            }
                            BackupCommand.LIST_REMOTE -> {
                                progress = "Lettura backup audio da Drive"
                                val items = flow.available()
                                if (items.isEmpty()) latestMessage("Nessun audio salvato su Drive")
                                else {
                                    progress = "Confronto con la musica del telefono"
                                    val sorted = items.sortedBy { it.name.lowercase() }
                                    restorePlan = AudioBackupPlanner.planLibraryRestore(
                                        sorted, localLibraryContent(audioFiles, sorted, hashCache))
                                    remoteFiles = sorted
                                    showRemote = true
                                }
                            }
                            BackupCommand.STAGE_RESTORE -> {
                                val file = selectedRemote
                                    ?: throw IllegalStateException("Brano non selezionato")
                                progress = "Download e verifica del brano"
                                val temporary = flow.stageRestore(file)
                                stagedTemp = temporary
                                destinationPicker.launch(file.name)
                            }
                            BackupCommand.RESTORE_LIBRARY -> {
                                val directory = restoreAllTree
                                    ?: throw IllegalStateException("Cartella non selezionata")
                                progress = "Ripristino della libreria musicale"
                                val missing = restorePlan.toDownload
                                val summary = flow.restoreLibrary(missing, directory, allowMetered) {
                                    done, total ->
                                    progress = "Ripristino libreria: " + done + "/" + total
                                }
                                latestMessage("Ripristino: " + summary.downloaded +
                                    " scaricati, " +
                                    (summary.alreadyPresent + restorePlan.alreadyOnDevice.size) +
                                    " già presenti. Scansiona la musica per ricollegare le playlist.")
                                restoreAllTree = null
                            }
                            BackupCommand.NONE -> Unit
                        }
                    } catch (cancel: CancellationException) {
                        latestMessage("Trasferimento interrotto: i file già caricati restano su Drive")
                        throw cancel
                    } catch (error: BackupAccountMismatch) {
                        consentGeneration++
                        try {
                            consent.revoke()
                            autoEnabled = false
                            latestMessage(error.message.orEmpty())
                        } catch (revokeError: java.io.IOException) {
                            latestMessage(error.message + ". " + revokeError.message)
                        }
                    } catch (error: Exception) {
                        latestMessage("Backup audio: " +
                            (error.localizedMessage ?: "operazione non riuscita"))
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
        if (uris.size > 40) latestMessage("Seleziona al massimo 40 file per backup")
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
            title = { Text("Scaricare la musica da Google Drive?") },
            text = {
                Text("Hai collegato Google Drive per le playlist. " +
                    "Vuoi cercare il backup della tua musica per scaricarlo " +
                    "anche su questo dispositivo? Nessun file sarà scaricato " +
                    "senza una seconda conferma.")
            },
            confirmButton = {
                TextButton(onClick = {
                    offerDriveRestore = false
                    start(BackupCommand.LIST_REMOTE)
                }) { Text("Cerca musica") }
            },
            dismissButton = {
                TextButton(onClick = { offerDriveRestore = false }) {
                    Text("Non ora")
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
            title = { Text(if (libraryMode) "Backup dell'intera libreria" else
                "Backup audio su Google Drive") },
            text = {
                Column {
                    Text("Caricare " + selectedUris.size +
                        " file musicali " + (if (libraryMode) "della libreria"
                            else "selezionati") + " nella cartella Drive visibile Open Music Audio Backup? " +
                        "I file già presenti con lo stesso SHA-256 non verranno duplicati. " +
                        "I file utilizzano lo spazio del tuo Google Drive.")
                    if (libraryMode) {
                        Spacer(Modifier.height(8.dp))
                        Row {
                            Checkbox(checked = enableAutoAfterUpload,
                                onCheckedChange = { enableAutoAfterUpload = it })
                            Text("Carica automaticamente i nuovi brani quando apri o scansioni " +
                                "l'app (solo Wi-Fi)", modifier = Modifier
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
                            "Consenti dati mobili o altre reti a consumo",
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
                }) { Text("Carica file") }
            },
            dismissButton = {
                TextButton(onClick = {
                    confirmUpload = false
                    selectedUris = emptyList()
                    libraryMode = false
                }) { Text("Annulla") }
            },
        )
    }

    if (showRemote) {
        val missingCount = restorePlan.toDownload.size
        val onPhone = restorePlan.alreadyOnDevice.mapTo(HashSet()) { it.fingerprint }
        AlertDialog(
            onDismissRequest = { showRemote = false },
            title = { Text("Musica su Google Drive") },
            text = {
                Column {
                    Text(
                        (missingCount + onPhone.size).toString() + " brani su Drive: " +
                            onPhone.size + " già nel telefono, " + missingCount + " da scaricare. " +
                            "Tocca un brano per scaricarlo da solo.",
                    )
                    Spacer(Modifier.height(8.dp))
                    LazyColumn(modifier = Modifier.heightIn(max = 310.dp)) {
                        items(remoteFiles, key = { it.remoteFileId.orEmpty() }) { file ->
                            Text(
                                file.name + if (file.fingerprint in onPhone) " · già nel telefono" else "",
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
                }
            },
            confirmButton = {
                TextButton(
                    enabled = missingCount > 0,
                    onClick = {
                        showRemote = false
                        treePicker.launch(null)
                    },
                ) { Text(if (missingCount > 0) "Scarica i " + missingCount + " mancanti"
                    else "Niente da scaricare") }
            },
            dismissButton = {
                TextButton(onClick = { showRemote = false }) { Text("Chiudi") }
            },
        )
    }

    if (confirmRestoreAll) {
        AlertDialog(
            onDismissRequest = { confirmRestoreAll = false; restoreAllTree = null },
            title = { Text("Scarica i brani mancanti") },
            text = {
                Column {
                    Text("Scaricare " + restorePlan.toDownload.size +
                        " brani che mancano sul telefono nella cartella Android selezionata? " +
                        "I brani già presenti vengono saltati e nessun file viene sovrascritto. " +
                        "Il download usa spazio locale e traffico dati.")
                    Spacer(Modifier.height(12.dp))
                    Row {
                        Checkbox(checked = allowMetered, onCheckedChange = { allowMetered = it })
                        Text("Consenti anche reti mobili/a consumo",
                            modifier = Modifier.clickable { allowMetered = !allowMetered }
                                .padding(top = 12.dp))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmRestoreAll = false
                    start(BackupCommand.RESTORE_LIBRARY)
                }) { Text("Scarica") }
            },
            dismissButton = {
                TextButton(onClick = { confirmRestoreAll = false; restoreAllTree = null }) {
                    Text("Annulla")
                }
            },
        )
    }

    if (busy) {
        AlertDialog(
            onDismissRequest = { },
            title = { Text("Trasferimento audio") },
            text = {
                Column {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Spacer(Modifier.height(10.dp))
                    Text(progress)
                }
            },
            confirmButton = {
                TextButton(onClick = { pendingJob?.cancel() }) { Text("Annulla") }
            },
        )
    }

    return AudioBackupActions(
        onSelectForBackup = {
            if (!busy && !authorizing) selector.launch(arrayOf("audio/*"))
        },
        onBackupLibrary = {
            if (!busy && !authorizing) {
                if (libraryMusic.isEmpty()) latestMessage("Scansiona prima la libreria Musica")
                else if (libraryMusic.size > 5000)
                    latestMessage("Backup intera libreria limitato a 5000 brani per volta")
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
                latestMessage("Caricamento automatico dei nuovi brani disattivato")
            } catch (error: java.io.IOException) {
                latestMessage(error.message.orEmpty())
            }
        },
        autoBackupEnabled = autoEnabled,
        busy = busy || authorizing,
    )
}
