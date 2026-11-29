package app.openmusic.core

import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AudioBackupPlannerTest {
    @get:Rule val destination = TemporaryFolder()
    private fun sha(data: ByteArray) = MessageDigest.getInstance("SHA-256")
        .digest(data).joinToString("") { "%02x".format(it) }
    private fun file(name: String, data: String, id: String? = null): AudioBackupFile {
        val bytes = data.toByteArray()
        return AudioBackupFile(name, sha(bytes), bytes.size.toLong(), "audio/mpeg", id)
    }
    private fun manifest(vararg items: AudioBackupFile) = AudioBackupManifest(
        1, "folder-123", "account-abc", items.toList())

    private fun fingerprintOf(data: String): AudioFingerprint {
        val bytes = data.toByteArray()
        return AudioFingerprint(sha(bytes), bytes.size.toLong())
    }

    @Test fun libraryRestoreSkipsContentAlreadyOnThePhone() {
        val onPhone = file("a.mp3", "already here", "remote-a")
        val missing = file("b.mp3", "only on drive", "remote-b")
        val plan = AudioBackupPlanner.planLibraryRestore(
            listOf(onPhone, missing), setOf(fingerprintOf("already here")))
        assertEquals(listOf(missing), plan.toDownload)
        assertEquals(listOf(onPhone), plan.alreadyOnDevice)
    }

    @Test fun libraryRestoreMatchesContentNotFilename() {
        // Same name as a phone file but different bytes: still missing locally.
        val renamedOnPhone = file("Track 01.mp3", "song x", "remote-x")
        val sameNameOtherSong = file("song.mp3", "song y", "remote-y")
        val plan = AudioBackupPlanner.planLibraryRestore(
            listOf(renamedOnPhone, sameNameOtherSong), setOf(fingerprintOf("song x")))
        assertEquals(listOf(sameNameOtherSong), plan.toDownload)
        assertEquals(listOf(renamedOnPhone), plan.alreadyOnDevice)
    }

    @Test fun libraryRestoreDownloadsDuplicateDriveContentOnce() {
        val first = file("song.mp3", "same bytes", "remote-1")
        val copy = file("song (copy).mp3", "same bytes", "remote-2")
        val plan = AudioBackupPlanner.planLibraryRestore(listOf(first, copy), emptySet())
        assertEquals(listOf(first), plan.toDownload)
        assertTrue(plan.alreadyOnDevice.isEmpty())
    }

    @Test fun libraryRestoreRejectsUnsafeRemoteEntries() {
        val unsafe = AudioBackupFile("../evil.mp3", "a".repeat(64), 3, "audio/mpeg", "remote-z")
        assertThrows(IllegalArgumentException::class.java) {
            AudioBackupPlanner.planLibraryRestore(listOf(unsafe), emptySet())
        }
    }

    @Test fun identicalContentWithDifferentNamesDoesNotUploadAgain() {
        val remote = manifest(file("one.mp3", "same", "remote-one"))
        val decisions = AudioBackupPlanner.planUpload(listOf(file("two.mp3", "same")), remote)
        assertEquals(AudioBackupDisposition.REMOTE_EXISTS, decisions.single().disposition)
        assertEquals("remote-one", decisions.single().existingRemoteFileId)
    }

    @Test fun nameCollisionWithDifferentContentGetsDeterministicNewName() {
        val remote = manifest(file("song.mp3", "first", "remote-one"))
        val next = AudioBackupPlanner.planUpload(listOf(file("song.mp3", "second")), remote).single()
        assertEquals(AudioBackupDisposition.RENAME_ON_UPLOAD, next.disposition)
        assertTrue(next.proposedRemoteName.startsWith("song ("))
        assertTrue(next.proposedRemoteName.endsWith(".mp3"))
        assertEquals(AudioBackupPlanner.planUpload(listOf(file("song.mp3", "second")), remote)
            .single().proposedRemoteName, next.proposedRemoteName)
    }

    @Test fun localNameCollisionsGetDistinctDeterministicDriveNames() {
        val plan = AudioBackupPlanner.planUpload(
            listOf(file("same.mp3", "A"), file("same.mp3", "B")), manifest())
        assertEquals(AudioBackupDisposition.UPLOAD, plan[0].disposition)
        assertEquals(AudioBackupDisposition.RENAME_ON_UPLOAD, plan[1].disposition)
        assertNotEquals(plan[0].proposedRemoteName, plan[1].proposedRemoteName)
    }

    @Test fun localDuplicateHashIsOnlyPlannedOnce() {
        val remote = manifest()
        val plan = AudioBackupPlanner.planUpload(
            listOf(file("one.mp3", "abc"), file("two.mp3", "abc")), remote)
        assertEquals(AudioBackupDisposition.UPLOAD, plan[0].disposition)
        assertEquals(AudioBackupDisposition.REUSE_LOCAL_CONTENT, plan[1].disposition)
    }

    @Test fun staleSizeOnOneDriveEntryDoesNotHideAnotherExactMatch() {
        val good = file("earlier.mp3", "audio", "good-id")
        val stale = good.copy(name = "later.mp3", sizeBytes = 40, remoteFileId = "stale-id")
        val local = file("local.mp3", "audio")
        for (records in listOf(manifest(good, stale), manifest(stale, good))) {
            val plan = AudioBackupPlanner.planUpload(listOf(local), records).single()
            assertEquals(AudioBackupDisposition.REMOTE_EXISTS, plan.disposition)
            assertEquals("good-id", plan.existingRemoteFileId)
        }
        assertEquals(AudioBackupDisposition.UPLOAD,
            AudioBackupPlanner.planUpload(listOf(local), manifest(stale)).single().disposition)
    }

    @Test fun restoringTwicePreservesDifferentBytesAndReusesTheRenamedCopy() {
        val folder = destination.root
        val song = file("song.mp3", "new")
        val original = destination.newFile(song.name).apply { writeText("old") }
        fun nextName(): String? {
            val children = folder.listFiles()!!
            return AudioBackupPlanner.restoreNameIfMissing(song,
                children.map { it.name }.toSet(),
                children.filter { it.isFile }.map { AudioFingerprintReader.inspect(it.inputStream()) }.toSet())
        }
        val name = nextName()!!
        assertNotEquals(song.name, name)
        val restored = Files.createFile(folder.toPath().resolve(name)).toFile()
        restored.writeText("new")
        assertNull(nextName())
        assertEquals("old", original.readText())
        assertTrue(restored.renameTo(folder.resolve("user-renamed.mp3")))
        assertNull(nextName())
        assertEquals("new", folder.resolve("user-renamed.mp3").readText())
    }

    @Test fun interruptedUploadResumesWithAnExactOffset() {
        assertEquals(700L, AudioBackupPlanner.remainingBytes(1000, 300))
        assertEquals(0L, AudioBackupPlanner.remainingBytes(1000, 1000))
        assertThrows(IllegalArgumentException::class.java) {
            AudioBackupPlanner.remainingBytes(100, 101)
        }
        assertThrows(IllegalArgumentException::class.java) {
            AudioBackupPlanner.remainingBytes(100, -1)
        }
    }

    @Test fun incompleteOrCorruptDownloadsAreNeverVerified() {
        val entry = file("song.mp3", "correct audio", "id")
        assertTrue(AudioBackupPlanner.verifyDownloaded(entry,
            ByteArrayInputStream("correct audio".toByteArray())))
        assertFalse(AudioBackupPlanner.verifyDownloaded(entry,
            ByteArrayInputStream("wrong".toByteArray())))
        assertFalse(AudioBackupPlanner.verifyDownloaded(entry,
            ByteArrayInputStream("incorrect data".toByteArray())))
    }

    @Test fun incompatibleVersionAccountOrFolderRejectBeforeTransfers() {
        val valid = manifest(file("a.mp3", "valid", "remote-one"))
        AudioBackupPlanner.requireValid(valid, "folder-123", "account-abc")
        assertThrows(IllegalArgumentException::class.java) {
            AudioBackupPlanner.requireValid(valid.copy(version = 2), "folder-123", "account-abc")
        }
        assertThrows(IllegalArgumentException::class.java) {
            AudioBackupPlanner.requireValid(valid, "different", "account-abc")
        }
        assertThrows(IllegalArgumentException::class.java) {
            AudioBackupPlanner.requireValid(valid, "folder-123", "other-account")
        }
        assertThrows(IllegalArgumentException::class.java) {
            AudioBackupPlanner.requireValid(manifest(file("../leak", "x", "remote-x")),
                "folder-123", "account-abc")
        }
    }

    @Test fun duplicateRemoteIdCannotMasqueradeAsTwoFiles() {
        assertThrows(IllegalArgumentException::class.java) {
            AudioBackupPlanner.requireValid(
                manifest(file("one.mp3", "first", "same"), file("two.mp3", "second", "same")),
                "folder-123", "account-abc")
        }
    }

    @Test fun legacyCloudNameRestoresWithPlayableAudioExtension() {
        val song = file("song.flac", "same")
        val oldName = "song.flac (" + song.sha256.take(12) + ")"
        val restored = AudioBackupPlanner.safeRestoreName(song.copy(name = oldName), emptySet())
        assertEquals("song (" + song.sha256.take(12) + ").flac", restored)
    }

    @Test fun restoredNameKeepsAudioExtensionWhenItConflicts() {
        val entry = file("song.mp3", "different")
        assertEquals("song (" + entry.sha256.take(12) + ").mp3",
            AudioBackupPlanner.safeRestoreName(entry, setOf("song.mp3")))
    }

    @Test fun restoredNameDoesNotOverwriteAnExistingCollisionSuffix() {
        val entry = file("song.flac", "different")
        val first = "song (" + entry.sha256.take(12) + ").flac"
        assertEquals("song (" + entry.sha256.take(12) + ")-1.flac",
            AudioBackupPlanner.safeRestoreName(entry, setOf("song.flac", first)))
    }

    @Test fun restoredNamePreservesOriginalWhenUnusedAndBoundsLongNames() {
        val entry = file("song.mp3", "different")
        assertEquals("song.mp3", AudioBackupPlanner.safeRestoreName(entry, emptySet()))
        val longFile = entry.copy(name = "a".repeat(236) + ".mp3")
        val restored = AudioBackupPlanner.safeRestoreName(longFile, setOf(longFile.name))
        assertTrue(restored.length <= 240)
        assertTrue(restored.endsWith(".mp3"))
        assertNotEquals(longFile.name, restored)
    }
}
