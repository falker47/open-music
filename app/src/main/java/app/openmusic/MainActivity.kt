package app.openmusic

import android.content.ComponentName
import android.net.Uri
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Bundle
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.openmusic.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.UUID

private val Muted = MusicPalette.muted

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { OpenMusicTheme { OpenMusicApp() } }
    }
}

@Composable
private fun OpenMusicApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val storage = remember { PlaylistStorage(context.applicationContext) }
    val kindStorage = remember { ManualAudioStorage(context.applicationContext) }
    val cloudCoordinator = remember { CloudSyncCoordinator(context.applicationContext) }
    val cloudJournal = remember { CloudJournalStorage(context.applicationContext) }
    val artworkCache = remember { LocalArtworkCache() }
    val hashCache = remember { MediaHashCache(context.applicationContext) }
    val playlistWriteMutex = remember { Mutex() }
    val kindWriteMutex = remember { Mutex() }
    // The playback engine lives in PlaybackService; this UI only holds a controller.
    var player by remember { mutableStateOf<MediaController?>(null) }
    var audioFiles by remember { mutableStateOf(emptyList<AudioFile>()) }
    var localCopies by remember { mutableStateOf(emptyList<LocalCopy>()) }
    var manualKinds by remember { mutableStateOf(emptyMap<String, ManualAudioOverride>()) }
    var latestAnalysis by remember { mutableStateOf("") }
    var resolvedMatches by remember { mutableStateOf(emptyMap<String, List<MatchResult>>()) }
    var verificationComplete by remember { mutableStateOf(false) }
    var verifying by remember { mutableStateOf(false) }
    var unreadableCount by remember { mutableIntStateOf(0) }
    var didScan by remember { mutableStateOf(false) }
    var scanGeneration by remember { mutableIntStateOf(0) }
    var analysisJob by remember { mutableStateOf<Job?>(null) }
    var onlyMusic by rememberSaveable { mutableStateOf(true) }
    var playlists by remember { mutableStateOf(emptyList<PortablePlaylist>()) }
    var deletedIds by remember { mutableStateOf(emptySet<String>()) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    // Keep both lists' scroll positions while a different screen is composed.
    val libraryScrollState = rememberLazyListState()
    val playlistScrollState = rememberLazyListState()
    var search by remember { mutableStateOf("") }
    var pickerPlaylistId by remember { mutableStateOf<String?>(null) }
    var pickerQuery by remember { mutableStateOf("") }
    var pickerSelectedUris by remember { mutableStateOf(emptySet<String>()) }
    var pickerBaseline by remember { mutableStateOf(emptyMap<String, Set<String>>()) }
    var pickerBaseUpdatedAt by remember { mutableStateOf<String?>(null) }
    var pickerSaving by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf("") }
    var localLoaded by remember { mutableStateOf(false) }
    var cloudState by remember {
        mutableStateOf(runCatching { cloudJournal.load() }.getOrDefault(CloudJournal()))
    }
    val cloudLinked = cloudState.binding != null
    var cloudSyncError by remember { mutableStateOf<String?>(null) }
    var showCloudMenu by remember { mutableStateOf(false) }
    var cloudChoices by remember { mutableStateOf(emptyMap<String, CloudResolution>()) }
    var cloudConflicts by remember { mutableStateOf(emptyList<CloudConflict>()) }
    var showCloudDisconnect by remember { mutableStateOf(false) }
    var createDialog by remember { mutableStateOf(false) }
    var deleteConfirmId by remember { mutableStateOf<String?>(null) }
    var renameDialogId by remember { mutableStateOf<String?>(null) }
    var proposedRename by remember { mutableStateOf("") }
    var showQueuePicker by remember { mutableStateOf(false) }
    var queuePickSource by remember { mutableIntStateOf(0) }
    var queuePickPlaylistId by remember { mutableStateOf<String?>(null) }
    var queuePickSearch by remember { mutableStateOf("") }
    var pendingAdd by remember { mutableStateOf<AudioFile?>(null) }
    var pendingHash by remember { mutableStateOf<String?>(null) }
    var pendingHashError by remember { mutableStateOf<String?>(null) }
    var pendingHashRetry by remember { mutableIntStateOf(0) }
    var proposedName by remember { mutableStateOf("") }
    var exportPending by remember { mutableStateOf<PortablePlaylist?>(null) }
    var nowTitle by remember { mutableStateOf("") }
    var nowArtist by remember { mutableStateOf("") }
    var nowAlbum by remember { mutableStateOf("") }
    var playing by remember { mutableStateOf(false) }
    var shuffleEnabled by remember { mutableStateOf(false) }
    var queueMode by remember { mutableStateOf(PlaybackQueueCommands.LIBRARY) }
    var repeatOneEnabled by remember { mutableStateOf(false) }
    var queueEntries by remember { mutableStateOf(emptyList<MusicQueueEntry>()) }
    var currentQueueIndex by remember { mutableIntStateOf(-1) }
    var showQueue by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var currentUri by remember { mutableStateOf<Uri?>(null) }
    var embeddedLyrics by remember { mutableStateOf<ParsedLyrics?>(null) }
    var showNowPlaying by rememberSaveable { mutableStateOf(false) }
    val currentSelectedId = PlaylistSelection.resolveId(playlists, selectedId)
    val selected = playlists.firstOrNull { it.playlistId == currentSelectedId }
    val matches = resolvedMatches[currentSelectedId].orEmpty()
    val byEntryId = matches.associateBy { it.entryId }
    val mediaByUri = audioFiles.associateBy { it.uri }

    fun notifyUser(message: String) {
        scope.launch { snackbar.showSnackbar(message) }
    }

    val audioBackup = rememberAudioBackupActions(
        audioFiles, manualKinds, scanGeneration, cloudLinked,
    ) {
        message -> notifyUser(message)
    }

    fun persist(updated: List<PortablePlaylist>): Boolean {
        return try {
            storage.save(updated)
            playlists = updated
            deletedIds = storage.loadState().deleted.map { it.playlistId }.toSet()
            true
        } catch (failure: Exception) {
            notifyUser(context.getString(R.string.playlist_save_failed, context.userMessage(failure)))
            false
        }
    }

    suspend fun refreshMatches(
        collection: List<PortablePlaylist>, copies: List<LocalCopy>,
    ) {
        // Matching thousands of entries must never happen during Compose recomposition.
        val results = withContext(Dispatchers.Default) {
            PlaylistMatcher.resolveAll(collection, copies)
        }
        resolvedMatches = results
    }

    suspend fun reconcile(
        found: List<AudioFile>,
        reason: String = "scan",
        indexingMs: Long = 0L,
    ) {
        verifying = true
        verificationComplete = false
        unreadableCount = 0
        resolvedMatches = emptyMap()
        val fresh = ArrayList<LocalCopy>(found.size)
        val hints = ReconcilePriority.hints(playlists)
        // Metadata only schedules candidates first. It cannot force a match.
        // Remaining audio is always included if any playlist match is unresolved.
        val ordered = found.sortedByDescending {
            ReconcilePriority.score(it.asCopy().identity, hints)
        }
        var unreadable = 0
        var reused = 0
        var recomputed = 0
        var checked = 0
        var digestWallMs = 0L
        var matchingWallMs = 0L
        var exactCoverage = false
        val started = android.os.SystemClock.elapsedRealtime()
        try {
            for (batch in ordered.chunked(24)) {
                val hashStarted = android.os.SystemClock.elapsedRealtime()
                // Bound memory and structured child lifetimes to one small batch.
                // MediaHashCache limits physical content readers to two.
                val results = coroutineScope {
                    batch.map { audio ->
                        async(Dispatchers.IO) {
                            val result = try {
                                hashCache.digest(audio)
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (_: Exception) {
                                null
                            }
                            audio to result
                        }
                    }.awaitAll()
                }
                digestWallMs += android.os.SystemClock.elapsedRealtime() - hashStarted
                for ((audio, digest) in results) {
                    if (digest?.reused == true) reused++
                    else if (digest != null) recomputed++ else unreadable++
                    fresh.add(audio.asCopy(digest?.hash))
                }
                checked += batch.size
                localCopies = fresh.toList()
                val matchingStarted = android.os.SystemClock.elapsedRealtime()
                refreshMatches(playlists, localCopies)
                matchingWallMs += android.os.SystemClock.elapsedRealtime() - matchingStarted
                busy = context.getString(R.string.sha_verify_progress,
                    checked, ordered.size, reused)

                // VERIFIED EXACT needs only one identical byte-for-byte copy.
                // If every entry in every playlist has one, no unexamined file can
                // turn it into a MISSING/REVIEW/AMBIGUOUS. Stop early safely.
                if (ReconcileCompleteness.allExact(playlists, resolvedMatches)) {
                    exactCoverage = true
                    break
                }
            }
            // Also update an empty inventory so MISSING is final when covered.
            if (ordered.isEmpty()) {
                localCopies = emptyList()
                refreshMatches(playlists, localCopies)
            }
            unreadableCount = unreadable
            val scannedAll = checked == found.size
            verificationComplete = exactCoverage || (scannedAll && unreadable == 0)
            val elapsed = android.os.SystemClock.elapsedRealtime() - started
            latestAnalysis = reason + ": " + (elapsed + indexingMs) +
                " ms · " + recomputed + " hashes recomputed · " + reused +
                " from cache / " + checked + " checked of " + found.size +
                if (exactCoverage && !scannedAll) " · all playlists already EXACT" else ""
            latestAnalysis += "\nLibrary " + indexingMs + " ms · SHA " +
                digestWallMs + " ms · matching " + matchingWallMs + " ms"
            val current = playlists.firstOrNull { it.playlistId == selectedId }
            val matched = current?.let { resolvedMatches[it.playlistId].orEmpty() }
                ?.count { it.status == MatchStatus.EXACT } ?: 0
            if (current != null) {
                notifyUser(context.getString(R.string.sha_verify_summary,
                    matched, current.tracks.size, unreadable))
            } else if (unreadable > 0) {
                notifyUser(context.resources.getQuantityString(
                    R.plurals.analysis_unreadable, unreadable, unreadable))
            }
        } finally {
            // Persist a partial safe cache even on explicit cancellation.
            try { withContext(NonCancellable) { hashCache.flush() } }
            catch (_: Exception) {
                notifyUser(context.getString(R.string.sha_cache_not_saved))
            }
            verifying = false
        }
    }

    fun scan() {
        if (busy.isNotEmpty()) return
        busy = context.getString(R.string.scan_busy)
        analysisJob = scope.launch {
            try {
                val indexingStarted = android.os.SystemClock.elapsedRealtime()
                val found = withContext(Dispatchers.IO) { MediaLibrary.scan(context) }
                val indexingMs = android.os.SystemClock.elapsedRealtime() - indexingStarted
                // Retain unchanged MediaStore identities across scans and app restarts.
                hashCache.prepareForScan(found)
                kindWriteMutex.withLock {
                    val retained = AudioClassification.retain(manualKinds, found.map { it.stamp() })
                    if (retained != manualKinds) {
                        withContext(Dispatchers.IO) { kindStorage.save(retained) }
                        manualKinds = retained
                    }
                }
                audioFiles = found
                didScan = true
                localCopies = found.map { it.asCopy() }
                resolvedMatches = emptyMap()
                verificationComplete = false
                unreadableCount = 0
                if (playlists.any { it.tracks.isNotEmpty() }) {
                    reconcile(found, indexingMs = indexingMs)
                } else {
                    verificationComplete = true
                    hashCache.flush()
                    latestAnalysis = "Library: " + indexingMs + " ms · " +
                        found.size + " audio (no playlist to verify)"
                    notifyUser(context.resources.getQuantityString(
                        R.plurals.scan_indexed, found.size, found.size))
                }
                scanGeneration++ // only a successfully completed scan triggers opted-in backup
            } catch (cancel: CancellationException) {
                // Cancellation leaves entries unverified, never falsely missing.
                throw cancel
            } catch (failure: Exception) {
                notifyUser(context.getString(R.string.scan_failed, context.userMessage(failure)))
            } finally {
                busy = ""
            }
        }
    }

    // Explicit sync: local edits stay durable offline and are never auto-uploaded.
    fun runCloudSync(grant: String) {
        if (busy.isNotEmpty() || !localLoaded) return
        cloudSyncError = null
        busy = context.getString(R.string.drive_syncing)
        scope.launch {
            try {
                playlistWriteMutex.withLock {
                    val result = withContext(Dispatchers.IO) {
                        cloudCoordinator.sync(grant, cloudChoices,
                            context.getString(R.string.cloud_local_copy_suffix),
                            context.getString(R.string.cloud_deleted_playlist_name))
                    }
                    cloudState = withContext(Dispatchers.IO) { cloudJournal.load() }
                    deletedIds = withContext(Dispatchers.IO) {
                        storage.loadState().deleted.map { it.playlistId }.toSet()
                    }
                    if (result.conflicts.isNotEmpty()) {
                        cloudConflicts = result.conflicts
                        notifyUser(context.getString(R.string.drive_conflict_choose))
                    } else {
                        playlists = result.playlists
                        if (selectedId == null || result.playlists.none { it.playlistId == selectedId })
                            selectedId = result.playlists.firstOrNull()?.playlistId
                        cloudChoices = emptyMap()
                        cloudConflicts = emptyList()
                        if (result.downloaded > 0 && audioFiles.isNotEmpty()) {
                            reconcile(audioFiles, "cloud sync")
                        } else {
                            refreshMatches(playlists, localCopies)
                        }
                        val pending = CloudLocalSyncInspector.inspect(
                            result.playlists, cloudState.checkpoints)
                        notifyUser(when {
                            pending.pendingCount > 0 -> context.getString(
                                R.string.drive_updated_pending, pending.pendingCount)
                            result.uploaded == 0 && result.downloaded == 0 ->
                                context.getString(R.string.drive_no_changes)
                            else -> context.getString(R.string.drive_sync_result,
                                result.uploaded, result.downloaded, result.deleted)
                        })
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                cloudChoices = emptyMap()
                cloudConflicts = emptyList()
                cloudSyncError = context.getString(R.string.drive_sync_failed_retry)
                notifyUser(context.getString(R.string.drive_error,
                    context.userMessage(failure, R.string.drive_sync_failed)))
            } finally {
                // A partial upload can have advanced the durable journal.
                // Always refresh its status without assuming sync succeeded.
                cloudState = runCatching {
                    withContext(Dispatchers.IO) { cloudJournal.load() }
                }.getOrDefault(cloudState)
                busy = ""
            }
        }
    }

    val requestDriveAccess = rememberDriveAccess(
        onAuthorized = { token -> runCloudSync(token) },
        onError = { error ->
            cloudSyncError = context.getString(R.string.drive_unavailable_retry)
            notifyUser(error)
        },
    )
    val revokeDriveAccess = rememberDriveRevocation(
        onRevoked = {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { cloudCoordinator.disconnect() }
                    audioBackup.onDisableAutoBackup()
                    cloudState = withContext(Dispatchers.IO) { cloudJournal.load() }
                    cloudSyncError = null
                    cloudChoices = emptyMap()
                    cloudConflicts = emptyList()
                    notifyUser(context.getString(R.string.drive_disconnected))
                } catch (failure: Exception) {
                    notifyUser(context.getString(R.string.drive_local_disconnect_failed,
                        context.userMessage(failure)))
                }
            }
        },
        onError = { error -> notifyUser(error) },
    )
    fun resolveCloud(choice: CloudResolution) {
        val conflict = cloudConflicts.firstOrNull() ?: return
        cloudChoices = cloudChoices + (conflict.playlistId to choice)
        cloudConflicts = cloudConflicts.drop(1)
        if (cloudConflicts.isEmpty()) requestDriveAccess()
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) scan() else notifyUser(context.getString(R.string.permission_audio_denied))
    }

    fun requestScan() {
        if (MediaLibrary.hasPermission(context)) scan()
        else permissionLauncher.launch(MediaLibrary.permission())
    }

    fun playQueue(
        queue: List<AudioFile>, index: Int,
        source: String = PlaybackQueueCommands.LIBRARY,
    ) {
        if (queue.isEmpty() || index !in queue.indices) return
        val controller = player
        if (controller == null) {
            notifyUser(context.getString(R.string.player_connecting_retry))
            return
        }
        val items = queue.map { file ->
            MediaItem.Builder()
                .setMediaId(UUID.randomUUID().toString())
                .setUri(Uri.parse(file.uri))
                .setMediaMetadata(MediaMetadata.Builder()
                    .setTitle(file.title)
                    .setArtist(file.artist)
                    .setAlbumTitle(file.album)
                    .build())
                .build()
        }
        controller.setMediaItems(items, index, 0L)
        controller.sendCustomCommand(
            PlaybackQueueCommands.command(PlaybackQueueCommands.SET_MODE),
            PlaybackQueueCommands.modeArgs(source),
        )
        controller.prepare()
        controller.play()
    }

    fun appendToQueue(file: AudioFile) {
        val controller = player ?: run {
            notifyUser(context.getString(R.string.player_connecting))
            return
        }
        val item = MediaItem.Builder()
            .setMediaId(UUID.randomUUID().toString())
            .setUri(Uri.parse(file.uri))
            .setMediaMetadata(MediaMetadata.Builder()
                .setTitle(file.title)
                .setArtist(file.artist)
                .setAlbumTitle(file.album)
                .build())
            .build()
        if (controller.mediaItemCount == 0) {
            controller.setMediaItem(item)
            controller.prepare()
            controller.play()
        } else {
            controller.addMediaItem(item)
        }
        controller.sendCustomCommand(
            PlaybackQueueCommands.command(PlaybackQueueCommands.SET_MODE),
            PlaybackQueueCommands.modeArgs(PlaybackQueueCommands.CUSTOM),
        )
        notifyUser(context.getString(R.string.queue_added, file.title))
    }

    fun addToPlaylist(file: AudioFile, listId: String) {
        if (busy.isNotEmpty()) return
        busy = context.getString(R.string.sha_verify_track)
        scope.launch {
            playlistWriteMutex.withLock {
                try {
                    val hash = hashCache.sha256(file)
                    hashCache.flush()
                    val list = playlists.firstOrNull { it.playlistId == listId }
                        ?: userFacingError(R.string.error_playlist_not_found)
                    val identity = file.asCopy(hash).identity
                    localCopies = VerifiedCopies.upsert(localCopies, file.asCopy(hash))
                    // The final read/modify/write is serialized, even on repeated taps.
                    val next = PlaylistRouting.addIfAbsent(
                        list,
                        PlaylistEntry(UUID.randomUUID().toString(), identity),
                        Instant.now().toString(),
                    )
                    if (next == null) {
                        selectedId = listId
                        notifyUser(context.getString(R.string.playlist_already_contains, list.name))
                    } else if (persist(playlists.map {
                            if (it.playlistId == listId) next else it
                        })) {
                        refreshMatches(playlists, localCopies)
                        selectedId = listId
                        notifyUser(context.getString(
                            if (cloudLinked) R.string.playlist_track_added_sync
                            else R.string.playlist_track_added, list.name))
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (failure: Exception) {
                    notifyUser(context.getString(R.string.playlist_add_failed, context.userMessage(failure)))
                } finally {
                    busy = ""
                }
            }
        }
    }


    fun openPicker(listId: String) {
        if (busy.isNotEmpty() || !localLoaded) return
        val target = playlists.firstOrNull { it.playlistId == listId } ?: return
        val present = audioFiles.map { it.uri }.toSet()
        // Only EXACT identities have a verified membership. Missing and ambiguous
        // imported entries remain untouched, whether or not visible in the editor.
        val verified = PlaylistContentEditor.baseline(
            resolvedMatches[listId].orEmpty(), present,
        )
        pickerPlaylistId = listId
        pickerBaseUpdatedAt = target.updatedAt
        pickerBaseline = verified
        pickerQuery = ""
        pickerSelectedUris = verified.keys
    }

    fun closePicker() {
        if (pickerSaving) return
        pickerPlaylistId = null
        pickerQuery = ""
        pickerSelectedUris = emptySet()
        pickerBaseline = emptyMap()
        pickerBaseUpdatedAt = null
    }

    fun confirmPicker() {
        val listId = pickerPlaylistId ?: return
        if (pickerSaving || busy.isNotEmpty()) return
        val pending = PlaylistContentEditor.pending(pickerBaseline, pickerSelectedUris)
        if (!pending.hasChanges) return
        val savedVersion = pickerBaseUpdatedAt
        // MediaStore order determines append order, regardless of search/filter order.
        val songs = audioFiles.filter { it.uri in pending.addedUris }
        if (songs.size != pending.addedUris.size) {
            notifyUser(context.getString(R.string.playlist_catalog_changed))
            return
        }
        pickerSaving = true
        busy = context.getString(R.string.playlist_saving)
        scope.launch {
            try {
                // Hash all additions before entering the atomic write. Failure here
                // cannot accidentally commit the requested removals.
                val verified = songs.map { file -> file to hashCache.sha256(file) }
                hashCache.flush()
                playlistWriteMutex.withLock {
                    val current = playlists.firstOrNull { it.playlistId == listId }
                        ?: userFacingError(R.string.error_playlist_not_found)
                    if (current.updatedAt != savedVersion) {
                        userFacingError(R.string.error_playlist_changed_while_editing)
                    }
                    val entries = verified.map { (file, hash) ->
                        PlaylistEntry(UUID.randomUUID().toString(), file.asCopy(hash).identity)
                    }
                    val result = PlaylistContentEditor.apply(
                        current, pending.removedEntryIds, entries, Instant.now().toString(),
                    )
                    val saved = result.playlist == current || persist(playlists.map {
                        if (it.playlistId == listId) result.playlist else it
                    })
                    if (saved) {
                        if (result.added > 0) {
                            verified.forEach { (file, hash) ->
                                localCopies = VerifiedCopies.upsert(localCopies, file.asCopy(hash))
                            }
                        }
                        if (result.added > 0 || result.removed > 0) {
                            refreshMatches(playlists, localCopies)
                        }
                        selectedId = listId
                        tab = 1
                        pickerPlaylistId = null
                        pickerSelectedUris = emptySet()
                        pickerBaseline = emptyMap()
                        pickerBaseUpdatedAt = null
                        pickerQuery = ""
                        notifyUser(context.getString(
                            if (cloudLinked && result.playlist != current)
                                R.string.playlist_edit_saved_sync
                            else R.string.playlist_edit_saved,
                            result.added, result.removed, current.name))
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                notifyUser(context.getString(R.string.playlist_changes_not_saved,
                    context.userMessage(failure)))
            } finally {
                pickerSaving = false
                busy = ""
            }
        }
    }


    fun requestAddToPlaylist(file: AudioFile) {
        if (busy.isNotEmpty()) return
        when (PlaylistRouting.decide(playlists)) {
            PlaylistDestination.CreateFirst ->
                notifyUser(context.getString(R.string.playlist_create_first))
            // Even a single destination now shows the preventive verified membership.
            else -> pendingAdd = file
        }
    }

    fun setMusicClassification(file: AudioFile, music: Boolean) {
        scope.launch {
            val item = file.stamp()
            val applied = ManualAudioOverride(item, music)
            var previous: ManualAudioOverride? = null
            val saved = kindWriteMutex.withLock {
                if (audioFiles.none { it.stamp() == item }) return@withLock false
                if (AudioClassification.isMusic(file.isMusic, item, manualKinds) == music)
                    return@withLock false
                previous = manualKinds[file.uri]
                val updated = AudioClassification.set(manualKinds, item, music)
                try {
                    withContext(Dispatchers.IO) { kindStorage.save(updated) }
                    manualKinds = updated
                    true
                } catch (failure: Exception) {
                    notifyUser(context.getString(R.string.classification_not_saved,
                        context.userMessage(failure)))
                    false
                }
            }
            if (!saved) return@launch

            val message = context.getString(
                if (music) R.string.classification_added_to_music
                else R.string.classification_moved_to_other_audio, file.title)
            if (snackbar.showSnackbar(
                    message, actionLabel = context.getString(R.string.undo),
                    withDismissAction = true,
                    duration = SnackbarDuration.Short,
                ) == SnackbarResult.ActionPerformed) {
                kindWriteMutex.withLock {
                    if (audioFiles.none { it.stamp() == item }) {
                        notifyUser(context.getString(R.string.classification_file_changed))
                        return@withLock
                    }
                    val restored = AudioClassification.undoIfCurrent(
                        manualKinds, item, applied, previous,
                    ) ?: return@withLock
                    try {
                        withContext(Dispatchers.IO) { kindStorage.save(restored) }
                        manualKinds = restored
                        notifyUser(context.getString(R.string.classification_restored, file.title))
                    } catch (failure: Exception) {
                        notifyUser(context.getString(R.string.undo_not_saved,
                            context.userMessage(failure)))
                    }
                }
            }
        }
    }

    fun relink() {
        if (busy.isNotEmpty()) return
        if (selected == null) { notifyUser(context.getString(R.string.playlist_select)); return }
        // Manual retry re-scans all audio, but only changed/uncached bytes are rehashed.
        requestScan()
    }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = context.getString(R.string.playlist_importing)
        analysisJob = scope.launch {
            var needsScan = false
            try {
                val imported = withContext(Dispatchers.IO) {
                    val stream = context.contentResolver.openInputStream(uri)
                        ?: userFacingError(R.string.error_document_unreadable)
                    val bytes = stream.use { input ->
                        val output = ByteArrayOutputStream()
                        val buffer = ByteArray(16 * 1024)
                        var count: Int
                        while (input.read(buffer).also { count = it } != -1) {
                            output.write(buffer, 0, count)
                            requireUserFacing(output.size() <= 2_000_000, R.string.error_file_too_large)
                        }
                        output.toByteArray()
                    }
                    PortableJson.decode(bytes.toString(Charsets.UTF_8))
                }
                if (playlists.any { it.playlistId == imported.playlistId }) {
                    notifyUser(context.getString(R.string.playlist_import_duplicate_id))
                } else if (persist(playlists + imported)) {
                    selectedId = imported.playlistId
                    tab = 1
                    if (didScan) {
                        // Automatic local reconciliation, no second user action needed.
                        reconcile(audioFiles, "import")
                        notifyUser(context.getString(R.string.playlist_imported_reconciled, imported.name))
                    } else {
                        needsScan = true
                        notifyUser(context.getString(R.string.playlist_imported_scanning, imported.name))
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                notifyUser(context.getString(R.string.playlist_import_failed, context.userMessage(failure)))
            } finally {
                busy = ""
                if (needsScan) requestScan()
            }
        }
    }

    val exporter = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val chosen = exportPending
        exportPending = null
        if (uri == null || chosen == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = context.getString(R.string.playlist_exporting)
            try {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri, "w")?.use {
                        it.write(PortableJson.encode(chosen).toByteArray(Charsets.UTF_8))
                    } ?: userFacingError(R.string.error_document_not_writable)
                }
                notifyUser(context.getString(R.string.playlist_exported))
            } catch (failure: Exception) {
                notifyUser(context.getString(R.string.playlist_export_failed, context.userMessage(failure)))
            } finally {
                busy = ""
            }
        }
    }

    fun createPlaylist() {
        val name = proposedName.trim()
        if (name.isBlank() || name.length > 160) { notifyUser(context.getString(R.string.playlist_name_invalid)); return }
        val now = Instant.now().toString()
        val list = PortablePlaylist(UUID.randomUUID().toString(), name, now, now, emptyList())
        if (persist(playlists + list)) selectedId = list.playlistId
        proposedName = ""
        createDialog = false
        tab = 1
    }

    fun deletePlaylist(id: String) {
        if (busy.isNotEmpty() || !localLoaded) return
        scope.launch {
            playlistWriteMutex.withLock {
                val victim = playlists.firstOrNull { it.playlistId == id }
                    ?: return@withLock
                try {
                    val state = withContext(Dispatchers.IO) { storage.deletePlaylist(id) }
                    val remaining = state.playlists
                    deletedIds = state.deleted.map { it.playlistId }.toSet()
                    playlists = remaining
                    if (selectedId == id) selectedId = remaining.firstOrNull()?.playlistId
                    refreshMatches(remaining, localCopies)
                    notifyUser(context.getString(
                        if (cloudLinked) R.string.playlist_deleted_sync
                        else R.string.playlist_deleted, victim.name))
                } catch (failure: Exception) {
                    notifyUser(context.getString(R.string.playlist_delete_failed,
                        context.userMessage(failure)))
                }
            }
        }
    }

    fun renamePlaylist(id: String, proposed: String) {
        if (busy.isNotEmpty() || !localLoaded) return
        scope.launch {
            playlistWriteMutex.withLock {
                try {
                    val current = playlists.firstOrNull { it.playlistId == id }
                        ?: userFacingError(R.string.error_playlist_not_found)
                    val renamed = PlaylistNameEditor.rename(
                        current, playlists, proposed, Instant.now().toString(),
                    )
                    if (renamed == current || persist(playlists.map {
                            if (it.playlistId == id) renamed else it
                        })) {
                        renameDialogId = null
                        proposedRename = ""
                        notifyUser(context.getString(when {
                            renamed == current -> R.string.playlist_name_unchanged
                            cloudLinked -> R.string.playlist_renamed_sync
                            else -> R.string.playlist_renamed
                        }))
                    }
                } catch (failure: Exception) {
                    notifyUser(context.getString(R.string.playlist_rename_failed,
                        context.userMessage(failure)))
                }
            }
        }
    }


    LaunchedEffect(Unit) {
        try {
            val state = withContext(Dispatchers.IO) { storage.loadState() }
            playlists = state.playlists
            deletedIds = state.deleted.map { it.playlistId }.toSet()
            manualKinds = withContext(Dispatchers.IO) { kindStorage.load() }
            selectedId = PlaylistSelection.resolveId(playlists, selectedId)
            localLoaded = true
        } catch (failure: Exception) {
            notifyUser(context.getString(R.string.local_storage_unreadable, context.userMessage(failure)))
        }
        if (MediaLibrary.hasPermission(context)) scan()
    }

    LaunchedEffect(pendingAdd?.uri, pendingHashRetry) {
        val file = pendingAdd
        pendingHash = null
        pendingHashError = null
        if (file != null) {
            try {
                val hash = hashCache.sha256(file)
                pendingHash = hash
                hashCache.flush()
                localCopies = VerifiedCopies.upsert(localCopies, file.asCopy(hash))
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                pendingHashError = context.userMessage(failure, R.string.file_unreadable)
            }
        }
    }

    // Connect asynchronously. Releasing the UI controller must not release service playback.
    DisposableEffect(context) {
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token)
            .setListener(object : MediaController.Listener {
                override fun onExtrasChanged(controller: MediaController, extras: Bundle) {
                    queueMode = extras.getString(PlaybackQueueCommands.MODE_KEY)
                        ?: PlaybackQueueCommands.LIBRARY
                    shuffleEnabled = queueMode == PlaybackQueueCommands.SHUFFLE
                }
            }).buildAsync()
        var disposed = false
        future.addListener({
            if (!disposed) {
                try {
                    player = future.get()
                    queueMode = player?.sessionExtras
                        ?.getString(PlaybackQueueCommands.MODE_KEY)
                        ?: PlaybackQueueCommands.LIBRARY
                    shuffleEnabled = queueMode == PlaybackQueueCommands.SHUFFLE
                } catch (failure: Exception) {
                    scope.launch {
                        snackbar.showSnackbar(context.getString(R.string.player_unavailable,
                            context.userMessage(failure, R.string.player_connection_error)))
                    }
                }
            }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            disposed = true
            player = null
            MediaController.releaseFuture(future)
        }
    }

    DisposableEffect(player) {
        val active = player
        if (active == null) {
            onDispose { }
        } else {
            fun updateNowPlaying() {
                // Read the same effective metadata the MediaSession publishes to Android.
                val metadata = active.mediaMetadata
                nowTitle = metadata.title?.toString().orEmpty()
                nowArtist = metadata.artist?.toString().orEmpty()
                nowAlbum = metadata.albumTitle?.toString().orEmpty()
                currentUri = active.currentMediaItem?.localConfiguration?.uri
                playing = active.isPlaying
                queueMode = active.sessionExtras.getString(PlaybackQueueCommands.MODE_KEY)
                    ?: PlaybackQueueCommands.LIBRARY
                shuffleEnabled = queueMode == PlaybackQueueCommands.SHUFFLE
                repeatOneEnabled = active.repeatMode == Player.REPEAT_MODE_ONE
                currentQueueIndex = if (active.mediaItemCount > 0)
                    active.currentMediaItemIndex else -1
                queueEntries = (0 until active.mediaItemCount).map { index ->
                    val item = active.getMediaItemAt(index)
                    MusicQueueEntry(
                        index = index,
                        mediaId = item.mediaId,
                        title = item.mediaMetadata.title?.toString()
                            ?.takeIf { it.isNotBlank() }
                            ?: context.getString(R.string.queue_track_fallback, index + 1),
                        artist = item.mediaMetadata.artist?.toString().orEmpty(),
                        uri = item.localConfiguration?.uri?.toString(),
                    )
                }
                // Reflect seek/skip and Activity reconnection immediately, rather than
                // leaving the progress bar on its prior track until the 750 ms tick.
                position = active.currentPosition.coerceAtLeast(0L)
                duration = active.duration.coerceAtLeast(0L)
            }
            val listener = object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) {
                    updateNowPlaying()
                }
            }
            active.addListener(listener)
            // An activity recreated while audio continues must show the existing session.
            updateNowPlaying()
            onDispose { active.removeListener(listener) }
        }
    }

    LaunchedEffect(player) {
        val active = player
        if (active != null) {
            while (true) {
                position = active.currentPosition.coerceAtLeast(0L)
                duration = active.duration.coerceAtLeast(0L)
                delay(750)
            }
        } else {
            position = 0L
            duration = 0L
        }
    }


    // Local-only metadata read. A track switch cancels the previous read.
    // No lyrics API, file writes, Google Drive, or background network requests.
    LaunchedEffect(currentUri) {
        val uri = currentUri
        embeddedLyrics = null
        if (uri != null && uri.scheme == "content") {
            embeddedLyrics = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use {
                        EmbeddedLyricsReader.read(it)
                    }
                }.getOrNull()
            }
        }
    }

    // Deletion is available only from the active playlist tab.
    deleteConfirmId?.let { id ->
        val target = playlists.firstOrNull { it.playlistId == id }
        AlertDialog(
            onDismissRequest = { deleteConfirmId = null },
            title = { Text(stringResource(R.string.playlist_delete_title,
                target?.name ?: stringResource(R.string.playlist_generic))) },
            text = {
                Text(stringResource(if (cloudLinked) R.string.playlist_delete_message_cloud
                    else R.string.playlist_delete_message))
            },
            confirmButton = {
                TextButton(
                    onClick = { deleteConfirmId = null; deletePlaylist(id) },
                    enabled = target != null && busy.isEmpty(),
                ) { Text(stringResource(R.string.playlist_delete_confirm), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirmId = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    renameDialogId?.let { id ->
        val target = playlists.firstOrNull { it.playlistId == id }
        if (target != null) {
            val validationError = runCatching {
                PlaylistNameEditor.rename(target, playlists,
                    proposedRename, target.updatedAt)
            }.exceptionOrNull()?.let { context.userMessage(it) }
            AlertDialog(
                onDismissRequest = { renameDialogId = null; proposedRename = "" },
                title = { Text(stringResource(R.string.playlist_rename_title)) },
                text = {
                    Column {
                        Text(stringResource(R.string.playlist_current_name, target.name),
                            color = MusicPalette.muted,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = proposedRename,
                            onValueChange = { proposedRename = it },
                            label = { Text(stringResource(R.string.playlist_new_name)) },
                            singleLine = true,
                            isError = validationError != null,
                            supportingText = {
                                if (validationError != null)
                                    Text(validationError, color = MaterialTheme.colorScheme.error)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = { renamePlaylist(id, proposedRename) },
                        enabled = validationError == null && busy.isEmpty(),
                    ) { Text(stringResource(R.string.save)) }
                },
                dismissButton = {
                    TextButton(onClick = {
                        renameDialogId = null
                        proposedRename = ""
                    }) { Text(stringResource(R.string.cancel)) }
                },
            )
        }
    }

    if (createDialog) {
        AlertDialog(
            onDismissRequest = { createDialog = false },
            title = { Text(stringResource(R.string.playlist_new_title)) },
            text = {
                OutlinedTextField(
                    value = proposedName,
                    onValueChange = { proposedName = it },
                    label = { Text(stringResource(R.string.playlist_name_label)) },
                    placeholder = { Text(stringResource(R.string.playlist_name_example)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = { createPlaylist() }, enabled = proposedName.trim().isNotEmpty()) {
                    Text(stringResource(R.string.create))
                }
            },
            dismissButton = { TextButton(onClick = { createDialog = false }) { Text(stringResource(R.string.cancel)) } },
            shape = RoundedCornerShape(26.dp),
        )
    }

    pendingAdd?.let { file ->
        AlertDialog(
            onDismissRequest = { pendingAdd = null },
            title = { Text(stringResource(R.string.playlist_choose_title)) },
            text = {
                Column(Modifier.heightIn(max = 370.dp).verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.playlist_add_track_to, file.title),
                        color = Muted, style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(10.dp))
                    when {
                        pendingHashError != null -> {
                            Text(stringResource(R.string.sha_verify_failed, pendingHashError.orEmpty()),
                                color = MusicPalette.warning, style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { pendingHashRetry++ }) { Text(stringResource(R.string.sha_verify_retry)) }
                        }
                        pendingHash == null -> {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.sha_verify_running), color = Muted)
                            }
                        }
                    }
                    playlists.forEach { list ->
                        val alreadyPresent = PlaylistRouting.containsVerifiedHash(list, pendingHash)
                        Surface(
                            onClick = {
                                pendingAdd = null
                                addToPlaylist(file, list.playlistId)
                            },
                            enabled = pendingHash != null && !alreadyPresent && busy.isEmpty(),
                            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                            color = MusicPalette.elevated,
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Row(
                                Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(list.name, style = MaterialTheme.typography.titleMedium,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        when {
                                            alreadyPresent ->
                                                stringResource(R.string.playlist_already_present)
                                            pendingHash == null -> stringResource(R.string.sha_checking)
                                            else -> pluralStringResource(R.plurals.playlist_choose_add,
                                                list.tracks.size, list.tracks.size)
                                        },
                                        color = if (alreadyPresent) MusicPalette.primary else Muted,
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                if (alreadyPresent) {
                                    Icon(androidx.compose.material.icons.Icons.Rounded.CheckCircle,
                                        contentDescription = stringResource(R.string.playlist_already_present),
                                        tint = MusicPalette.primary)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { pendingAdd = null }) { Text(stringResource(R.string.cancel)) } },
            shape = RoundedCornerShape(26.dp),
        )
    }

    if (cloudConflicts.isNotEmpty()) {
        CloudConflictDialog(
            conflict = cloudConflicts.first(),
            onResolve = { resolveCloud(it) },
            onCancel = {
                cloudConflicts = emptyList()
                cloudChoices = emptyMap()
                cloudSyncError = context.getString(R.string.drive_conflict_unresolved)
            },
        )
    }
    if (showCloudDisconnect) {
        AlertDialog(
            onDismissRequest = { showCloudDisconnect = false },
            title = { Text(stringResource(R.string.drive_disconnect_title)) },
            text = {
                Text(stringResource(R.string.drive_disconnect_message))
            },
            confirmButton = {
                TextButton(onClick = {
                    showCloudDisconnect = false
                    revokeDriveAccess()
                }) { Text(stringResource(R.string.drive_disconnect_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { showCloudDisconnect = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    BackHandler(enabled = showNowPlaying && !showQueue) { showNowPlaying = false }
    BackHandler(enabled = pickerPlaylistId != null && !pickerSaving) { closePicker() }
    if (showQueuePicker) {
        val candidatePlaylist = queuePickPlaylistId
            ?: selectedId ?: playlists.firstOrNull()?.playlistId
        val resolved = resolvedMatches[candidatePlaylist].orEmpty()
        val candidates = if (queuePickSource == 0) audioFiles else resolved.mapNotNull {
            it.localUri?.let(mediaByUri::get)
        }
        val candidatesFiltered = candidates.filter {
            AudioSearch.matches(it.title, it.artist, queuePickSearch)
        }
        AlertDialog(
            onDismissRequest = { showQueuePicker = false },
            title = { Text(stringResource(R.string.queue_picker_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Row {
                        FilterChip(
                            selected = queuePickSource == 0,
                            onClick = { queuePickSource = 0 },
                            label = { Text(stringResource(R.string.nav_library)) },
                        )
                        Spacer(Modifier.width(8.dp))
                        FilterChip(
                            selected = queuePickSource == 1,
                            enabled = playlists.isNotEmpty(),
                            onClick = { queuePickSource = 1 },
                            label = { Text(stringResource(R.string.nav_playlists)) },
                        )
                    }
                    if (queuePickSource == 1) {
                        Row(Modifier.horizontalScroll(rememberScrollState())) {
                            playlists.forEach { list ->
                                FilterChip(
                                    selected = list.playlistId == candidatePlaylist,
                                    onClick = { queuePickPlaylistId = list.playlistId },
                                    label = { Text(list.name, maxLines = 1) },
                                    modifier = Modifier.padding(end = 6.dp),
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = queuePickSearch,
                        onValueChange = { queuePickSearch = it },
                        singleLine = true,
                        label = { Text(stringResource(R.string.queue_picker_search)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (candidatesFiltered.isEmpty()) {
                        Text(stringResource(R.string.queue_picker_empty),
                            style = MaterialTheme.typography.bodySmall, color = Muted)
                    } else LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        items(candidatesFiltered.size) { index ->
                            val file = candidatesFiltered[index]
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 52.dp)
                                    .clickable { appendToQueue(file) }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(file.title, maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.titleMedium)
                                    Text(file.artist.orEmpty(), maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        color = Muted, style = MaterialTheme.typography.bodySmall)
                                }
                                Icon(Icons.Rounded.Add,
                                    contentDescription = stringResource(R.string.queue_picker_insert))
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showQueuePicker = false }) {
                    Text(stringResource(R.string.done))
                }
            },
        )
    }
    if (showAbout) AboutDialog(onDismiss = { showAbout = false })
    if (showQueue) {
        MusicQueueSheet(
            entries = queueEntries,
            currentIndex = currentQueueIndex,
            queueMode = queueMode,
            repeatOneEnabled = repeatOneEnabled,
            cache = artworkCache,
            onDismiss = { showQueue = false },
            onAdd = { showQueuePicker = true },
            onSelect = { index ->
                val active = player
                val selectedEntry = queueEntries.getOrNull(index)
                if (active != null && selectedEntry != null &&
                    PlaybackUiLogic.canSelectQueue(index, active.mediaItemCount) &&
                    active.getMediaItemAt(index).mediaId == selectedEntry.mediaId
                ) {
                    active.seekTo(index, 0L)
                }
            },
            onMove = { from, to ->
                val active = player
                if (active != null &&
                    PlaybackQueuePlan.canMoveUpcoming(
                        from, to, active.currentMediaItemIndex, active.mediaItemCount)
                ) {
                    active.moveMediaItem(from, to)
                    active.sendCustomCommand(
                        PlaybackQueueCommands.command(PlaybackQueueCommands.SET_MODE),
                        PlaybackQueueCommands.modeArgs(PlaybackQueueCommands.CUSTOM),
                    )
                }
            },
            onRemove = { index ->
                val active = player
                if (active != null &&
                    PlaybackQueuePlan.canEditUpcoming(
                        index, active.currentMediaItemIndex, active.mediaItemCount)
                ) {
                    active.removeMediaItem(index)
                    active.sendCustomCommand(
                        PlaybackQueueCommands.command(PlaybackQueueCommands.SET_MODE),
                        PlaybackQueueCommands.modeArgs(PlaybackQueueCommands.CUSTOM),
                    )
                }
            },
        )
    }
    val musicCount = remember(audioFiles, manualKinds) {
        audioFiles.count { AudioClassification.isMusic(it.isMusic, it.stamp(), manualKinds) }
    }
    // Already verified playlist entries remain editable even when classified as
    // Altri audio; ordinary new candidates still come from the Music category.
    val editorCatalog = remember(audioFiles, manualKinds, pickerBaseline) {
        audioFiles.filter {
            AudioClassification.isMusic(it.isMusic, it.stamp(), manualKinds) ||
                it.uri in pickerBaseline
        }
    }
    val visibleAudio = remember(audioFiles, manualKinds, onlyMusic) {
        audioFiles.filter {
            AudioClassification.isMusic(it.isMusic, it.stamp(), manualKinds) == onlyMusic
        }
    }
    val filtered = remember(visibleAudio, search) {
        visibleAudio.filter { AudioSearch.matches(it.title, it.artist, search) }
    }
    val localSyncStatus = remember(playlists, cloudState) {
        CloudLocalSyncInspector.inspect(playlists, cloudState.checkpoints)
    }
    // Read before the lazy list: its builder is not composable.
    val untitledTrack = stringResource(R.string.track_untitled)
    val driveStatus = DriveUiStatusResolver.resolve(
        localLoaded = localLoaded,
        hasConflict = cloudConflicts.isNotEmpty(),
        syncError = cloudSyncError,
        linked = cloudLinked,
        missingLocal = localSyncStatus.missingCount > 0,
        deletionPending = deletedIds.any { cloudState.checkpoints[it]?.deleted == false },
        pendingChanges = localSyncStatus.pendingCount > 0,
    )
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = MusicPalette.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        bottomBar = {
            if (!showNowPlaying && pickerPlaylistId == null) {
                Column(
                    Modifier.fillMaxWidth().background(MusicPalette.background)
                        .navigationBarsPadding(),
                ) {
                    if (nowTitle.isNotEmpty()) {
                        MusicMiniPlayer(
                            title = nowTitle, artist = nowArtist, uri = currentUri?.toString(),
                            cache = artworkCache, playing = playing,
                            positionMs = position, durationMs = duration,
                            onOpen = { showNowPlaying = true },
                            onSeek = { millis -> player?.seekTo(millis) },
                            onPrevious = {
                                player?.let { if (it.hasPreviousMediaItem()) it.seekToPreviousMediaItem() }
                            },
                            onPlayPause = { player?.let { if (it.isPlaying) it.pause() else it.play() } },
                            onNext = { player?.let { if (it.hasNextMediaItem()) it.seekToNextMediaItem() } },
                        )
                    }
                    MusicBottomNavigation(tab = tab, onTab = { tab = it })
                }
            }
        },
    ) { insets ->
        val destination = when {
            pickerPlaylistId != null -> "editor:" + pickerPlaylistId
            showNowPlaying && nowTitle.isNotEmpty() -> "player"
            tab == 0 -> "library"
            else -> "playlists"
        }
        // Navigation-only transition. MediaController and playback state remain
        // above this subtree; list positions are remembered independently.
        AnimatedContent(
            targetState = destination,
            modifier = Modifier.fillMaxSize(),
            transitionSpec = {
                (fadeIn(animationSpec = tween(180)) +
                    slideInHorizontally(animationSpec = tween(180)) { width -> width / 16 })
                    .togetherWith(fadeOut(animationSpec = tween(140)))
            },
            label = "screenTransition",
        ) { screen ->
        if (screen.startsWith("editor:")) {
            val target = playlists.firstOrNull { it.playlistId == screen.removePrefix("editor:") }
            if (target != null) {
                val pending = PlaylistContentEditor.pending(pickerBaseline, pickerSelectedUris)
                MusicPlaylistAddPicker(
                    playlistName = target.name, candidates = editorCatalog,
                    selectedUris = pickerSelectedUris, baselineUris = pickerBaseline.keys,
                    additions = pending.addedUris.size, removals = pending.removalCount,
                    query = pickerQuery,
                    saving = pickerSaving, onQuery = { pickerQuery = it },
                    onToggle = { pickerSelectedUris = PlaylistBulkAdd.toggle(pickerSelectedUris, it) },
                    onCancel = { closePicker() }, onConfirm = { confirmPicker() },
                    modifier = Modifier.padding(insets),
                )
            }
        } else if (screen == "player") {
            MusicNowPlaying(
                modifier = Modifier.fillMaxSize().padding(insets),
                title = nowTitle, artist = nowArtist, album = nowAlbum,
                uri = currentUri?.toString(),
                cache = artworkCache, playing = playing,
                embeddedLyrics = embeddedLyrics,
                positionMs = position, durationMs = duration,
                shuffleEnabled = shuffleEnabled, repeatOneEnabled = repeatOneEnabled,
                queueSize = queueEntries.size,
                onClose = { showQueue = false; showNowPlaying = false },
                onSeek = { millis -> player?.seekTo(millis) },
                onPrevious = {
                    player?.let { if (it.hasPreviousMediaItem()) it.seekToPreviousMediaItem() }
                },
                onPlayPause = { player?.let { if (it.isPlaying) it.pause() else it.play() } },
                onNext = { player?.let { if (it.hasNextMediaItem()) it.seekToNextMediaItem() } },
                onToggleShuffle = {
                    player?.sendCustomCommand(
                        PlaybackQueueCommands.command(PlaybackQueueCommands.TOGGLE_SHUFFLE),
                        Bundle.EMPTY,
                    )
                },
                onToggleRepeatOne = {
                    player?.let { active ->
                        val enabled = PlaybackUiLogic.toggleRepeatOne(
                            active.repeatMode == Player.REPEAT_MODE_ONE)
                        active.repeatMode = if (enabled)
                            Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                    }
                },
                onOpenQueue = { showQueue = true },
            )
        } else {
            Column(
                Modifier.fillMaxSize().padding(insets).padding(horizontal = 18.dp),
            ) {
                if (screen == "library") MusicHeader(
                    enabled = busy.isEmpty(),
                    onScan = { requestScan() },
                    onQueue = { showQueue = true },
                    onAbout = { showAbout = true },
                ) else MusicPlaylistHeader(
                    enabled = busy.isEmpty() && localLoaded && !audioBackup.busy,
                    cloudLinked = cloudLinked,
                    driveStatus = driveStatus,
                    showCloudMenu = showCloudMenu,
                    onDrive = { requestDriveAccess() },
                    onShowCloudMenu = { showCloudMenu = true },
                    onDismissCloudMenu = { showCloudMenu = false },
                    onBackupAudio = audioBackup.onSelectForBackup,
                    onBackupLibrary = audioBackup.onBackupLibrary,
                    onRestoreAudio = audioBackup.onBrowseRestores,
                    autoAudioBackupEnabled = audioBackup.autoBackupEnabled,
                    onDisableAutoAudioBackup = audioBackup.onDisableAutoBackup,
                    onDisconnect = {
                        showCloudMenu = false
                        showCloudDisconnect = true
                    },
                )
                if (busy.isNotEmpty()) MusicBusyIndicator(
                    busy, onCancel = if (verifying) ({ analysisJob?.cancel() }) else null,
                )
                if (screen == "library") {
                    MusicLibraryCategoryTabs(
                        onlyMusic = onlyMusic,
                        musicCount = musicCount,
                        otherCount = audioFiles.size - musicCount,
                        onSelect = { onlyMusic = it },
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = search, onValueChange = { search = it },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        textStyle = MaterialTheme.typography.bodyMedium,
                        placeholder = {
                            Text(stringResource(R.string.library_search_placeholder),
                                style = MaterialTheme.typography.bodyMedium)
                        },
                        leadingIcon = {
                            Icon(androidx.compose.material.icons.Icons.Rounded.Search,
                                contentDescription = null)
                        },
                        trailingIcon = {
                            if (search.isNotEmpty()) {
                                IconButton(onClick = { search = "" }) {
                                    Icon(androidx.compose.material.icons.Icons.Rounded.Close,
                                        contentDescription = stringResource(R.string.clear_search))
                                }
                            }
                        },
                        shape = RoundedCornerShape(15.dp), singleLine = true,
                    )
                    Spacer(Modifier.height(12.dp))
                    if (filtered.isEmpty()) {
                        MusicEmptyState(
                            title = stringResource(
                                if (search.isNotBlank()) R.string.library_no_results_title
                                else R.string.library_empty_title),
                            description = stringResource(
                                if (search.isNotBlank()) R.string.library_no_results_description
                                else if (onlyMusic && audioFiles.isNotEmpty())
                                    R.string.library_no_music_description
                                else R.string.library_empty_description),
                            icon = androidx.compose.material.icons.Icons.Rounded.LibraryMusic,
                            buttonLabel = stringResource(
                                if (search.isNotBlank()) R.string.clear_search
                                else R.string.scan_device),
                            onAction = { if (search.isNotBlank()) search = "" else requestScan() },
                        )
                    } else {
                        LazyColumn(
                            state = libraryScrollState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 18.dp),
                        ) {
                            itemsIndexed(filtered, key = { _, file -> file.uri }) { index, file ->
                                MusicTrackRow(
                                    file = file, cache = artworkCache,
                                    onPlay = { playQueue(filtered, index) },
                                    onAdd = { requestAddToPlaylist(file) },
                                    onQueue = { appendToQueue(file) },
                                    inMusic = AudioClassification.isMusic(
                                        file.isMusic, file.stamp(), manualKinds,
                                    ),
                                    onToggleMusic = {
                                        setMusicClassification(
                                            file, !AudioClassification.isMusic(
                                                file.isMusic, file.stamp(), manualKinds,
                                            ),
                                        )
                                    },
                                )
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        state = playlistScrollState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {

                        if (playlists.isNotEmpty()) {
                            item {
                                MusicPlaylistNavigation(
                                    playlists = playlists, selectedId = currentSelectedId,
                                    busy = busy.isNotEmpty(),
                                    availableCount = matches.count { it.status == MatchStatus.EXACT },
                                    analyzing = verifying,
                                    needsVerification = !verificationComplete && !verifying,
                                    onSelect = { selectedId = it },
                                    onAddTracks = {
                                        selected?.let { openPicker(it.playlistId) }
                                    },
                                    onCreate = { createDialog = true },
                                    onImport = {
                                        importer.launch(arrayOf("application/json", "text/plain"))
                                    },
                                    onRelink = { relink() },
                                    onExport = {
                                        selected?.let {
                                            exportPending = it
                                            exporter.launch(
                                                it.name.replace(Regex("[^a-zA-Z0-9_-]"), "_") +
                                                    ".json",
                                            )
                                        }
                                    },
                                    onRename = {
                                        selected?.let {
                                            renameDialogId = it.playlistId
                                            proposedRename = it.name
                                        }
                                    },
                                    onDelete = { deleteConfirmId = selected?.playlistId },
                                )
                            }
                        }
                        if (selected == null) {
                            item {
                                MusicEmptyState(
                                    title = stringResource(R.string.playlist_first_title),
                                    description = stringResource(R.string.playlist_first_description),
                                    icon = androidx.compose.material.icons.Icons.Rounded.PlaylistPlay,
                                    buttonLabel = stringResource(R.string.playlist_create),
                                    onAction = { createDialog = true },
                                    secondaryButtonLabel = stringResource(R.string.playlist_import),
                                    onSecondaryAction = {
                                        importer.launch(arrayOf("application/json", "text/plain"))
                                    },
                                )
                            }
                        } else {
                            val missingTitles = if (verificationComplete) selected.tracks.filter {
                                byEntryId[it.entryId]?.status == MatchStatus.MISSING
                            }.map {
                                it.identity.metadata.title ?: it.identity.filenameHint ?: untitledTrack
                            } else emptyList()
                            // Availability now lives in the active playlist header.
                            // Preserve this secondary panel only for actionable exceptions.
                            if (!verifying && PlaylistUiPresentation.needsExceptionSummary(
                                    unreadableCount, missingTitles.size,
                                )
                            ) {
                                item {
                                    MusicPlaylistSummary(
                                        trackCount = selected.tracks.size,
                                        analyzing = verifying,
                                        unreadableCount = unreadableCount,
                                        missingTitles = missingTitles,
                                    )
                                }
                            }
                            if (selected.tracks.isEmpty()) {
                                item {
                                    MusicEmptyState(
                                        title = stringResource(R.string.playlist_empty_title),
                                        description = stringResource(R.string.playlist_empty_description),
                                        icon = androidx.compose.material.icons.Icons.Rounded.MusicNote,
                                        onCardClick = if (busy.isEmpty())
                                            ({ openPicker(selected.playlistId) }) else null,
                                    )
                                }
                            } else {
                                items(selected.tracks, key = { it.entryId }) { entry ->
                                    val resolution = byEntryId[entry.entryId]
                                    val playable = resolution?.localUri?.let(mediaByUri::get)
                                    val title = entry.identity.metadata.title
                                        ?: entry.identity.filenameHint ?: stringResource(R.string.track_generic)
                                    MusicPlaylistTrackRow(
                                        title = title, artist = entry.identity.metadata.artist,
                                        durationMs = playable?.durationMs
                                            ?: entry.identity.metadata.durationMs,
                                        status = resolution?.status, playable = playable,
                                        analyzing = verifying,
                                        verificationComplete = verificationComplete,
                                        cache = artworkCache,
                                        onPlay = {
                                            if (playable != null) {
                                                val queue = matches.mapNotNull {
                                                    it.localUri?.let(mediaByUri::get)
                                                }
                                                val index = queue.indexOfFirst { it.uri == playable.uri }
                                                if (index >= 0) playQueue(
                                                    queue, index, PlaybackQueueCommands.PLAYLIST)
                                            }
                                        },
                                        onQueue = {
                                            if (playable != null) appendToQueue(playable)
                                        },
                                        onRemove = {
                                            if (busy.isEmpty()) scope.launch {
                                                playlistWriteMutex.withLock {
                                                    val current = playlists.firstOrNull {
                                                        it.playlistId == selected.playlistId
                                                    } ?: return@withLock
                                                    val updated = current.copy(
                                                        updatedAt = Instant.now().toString(),
                                                        tracks = current.tracks.filterNot {
                                                            it.entryId == entry.entryId
                                                        },
                                                    )
                                                    if (persist(playlists.map {
                                                            if (it.playlistId == current.playlistId)
                                                                updated else it
                                                        })) refreshMatches(playlists, localCopies)
                                                }
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        }
    }

}
