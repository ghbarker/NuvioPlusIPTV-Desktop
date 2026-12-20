// Adapted from tacodong/NuvioPlusIPTV-Desktop and contributors (GPL-3.0).
// https://github.com/tacodong/NuvioPlusIPTV-Desktop/blob/a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9/composeApp/src/desktopTest/kotlin/com/nuvio/app/features/livetv/record/DesktopRecordingStorageTest.kt
package com.nuvio.app.features.livetv.record

import java.io.File
import java.nio.file.Files
import kotlin.test.*

class DesktopRecordingStorageTest {
    @Test fun ownsListsAndRemovesOnlyManagedDirectories() = withStorage { storage, base ->
        val root = storage.captureRoot("")
        val dir = File(root, "rec1")
        val info = File(dir, "info.json")
        val outside = File(base, "outside").apply { mkdir() }
        val marker = File(outside, "marker").apply { writeText("keep") }
        storage.writeText(info.path, "one")
        storage.replaceForTest(info, "one", "revised")
        assertFailsWith<IllegalStateException> { storage.replaceForTest(info, "one", "stale") }
        assertEquals("revised", storage.readText(info.path))
        assertEquals(7L, storage.fileSize(info.path))
        assertEquals(7L, storage.dirSize(dir.path))
        assertEquals(listOf(dir.path), storage.directories())
        assertTrue(storage.owns(dir.path, "rec1"))
        assertTrue(storage.sameRoot(dir.path, root.path))
        assertTrue(storage.free(dir.path) > 0)
        assertFalse(storage.owns(outside.path, outside.name))
        assertFailsWith<IllegalStateException> { storage.delete(outside.path) }
        runCatching { Files.createSymbolicLink(File(dir, "outside-link").toPath(), outside.toPath()) }
        storage.delete(dir.path)
        assertFalse(dir.exists())
        assertEquals("keep", marker.readText())
    }

    @Test fun movesVerifiedMediaAndKeepsSourceWhenCurrentChanges() = withStorage { storage, _ ->
        val root = storage.captureRoot("")
        val rec = LiveTvRecording(id = "rec1", channelKey = "one", channelName = "One", channelLogo = null, title = "Programme",
            startedAtMs = 1, stopAtMs = 2, dir = File(root, "rec1").path, status = RecordingStatus.DONE)
        storage.writeText("${rec.dir}/info.json", rec.toJson().toString())
        val recording = File(rec.dir, rec.fileName).apply { writeText("media") }
        var current = true
        assertFailsWith<IllegalStateException> {
            DesktopRecordingMove(storage).move(rec, "target", { current }, { _, _ -> current = false }, { error("Unexpected publish") })
        }
        assertTrue(recording.isFile)
        assertTrue(storage.target("target").listFiles().orEmpty().isEmpty())
        val progress = mutableListOf<Long>()
        val moved = DesktopRecordingMove(storage).move(rec, "target", { true }, { done, _ -> progress += done }, { true })
        assertTrue(moved.sourceRemoved)
        assertFalse(recording.exists())
        assertEquals("media", File(moved.destination, rec.fileName).readText())
        assertEquals(progress.last(), storage.dirSize(moved.destination))
    }

    @Test fun failedPublicationOrFullDriveLeavesOnlyTheOriginal() = withStorage { storage, _ ->
        val rec = sampleRecording(storage)
        val original = File(rec.dir, rec.fileName)
        var canWrite = false
        val move = DesktopRecordingMove(storage, freeBytes = { if (canWrite) Long.MAX_VALUE else 0 })
        assertFailsWith<IllegalStateException> {
            move.move(rec, "target", { true }, { _, _ -> fail("Should check space before copying") }, { false })
        }
        canWrite = true
        var asked = false
        assertFailsWith<IllegalStateException> {
            move.move(rec, "target", { true }, { _, _ -> }, { asked = true; false })
        }
        assertTrue(asked)
        assertTrue(storage.target("target").listFiles().orEmpty().isEmpty())
        assertEquals("media", original.readText())
    }

    @Test fun changingTheCopyAfterPublicationKeepsTheOriginalEvenWhenItsSizeMatches() = withStorage { storage, _ ->
        val rec = sampleRecording(storage)
        var deleteTried = false
        val result = DesktopRecordingMove(storage, deleteSource = { deleteTried = true; true })
            .move(rec, "target", { true }, { _, _ -> }) { path ->
                File(path, rec.fileName).writeText("XXXXX")
                true
            }
        assertFalse(deleteTried)
        assertFalse(result.sourceRemoved)
        assertTrue(result.restoreSource)
        assertEquals("media", File(rec.dir, rec.fileName).readText())
    }

    @Test fun verifiesMultipleChunksAndReportsMonotonicProgress() = withStorage { storage, _ ->
        val rec = sampleRecording(storage)
        val media = File(rec.dir, rec.fileName)
        val block = ByteArray(1024 * 1024)
        val expected = java.security.MessageDigest.getInstance("SHA-256")
        media.outputStream().use { out ->
            val random = java.util.Random(1)
            repeat(8) {
                random.nextBytes(block)
                expected.update(block)
                out.write(block)
            }
        }
        var progress = 0L
        var steps = 0
        val result = DesktopRecordingMove(storage).move(rec, "target", { true }, { done, total ->
            assertTrue(done in progress..total)
            progress = done
            steps++
        }, { true })
        assertTrue(steps > 1)
        assertTrue(result.sourceRemoved)
        assertTrue(storage.owns(result.destination, rec.id))
        val copy = File(result.destination, rec.fileName)
        val actual = java.security.MessageDigest.getInstance("SHA-256")
        copy.inputStream().use { input ->
            while (true) {
                val count = input.read(block)
                if (count < 0) break
                actual.update(block, 0, count)
            }
        }
        assertContentEquals(expected.digest(), actual.digest())
        assertTrue(progress >= copy.length())
    }

    private fun sampleRecording(storage: DesktopRecordingStorage): LiveTvRecording {
        val root = storage.captureRoot("")
        val rec = LiveTvRecording(id = "rec1", channelKey = "one", channelName = "One", channelLogo = null,
            title = "Programme", startedAtMs = 1, stopAtMs = 2, dir = File(root, "rec1").path, status = RecordingStatus.DONE)
        storage.writeText("${rec.dir}/info.json", rec.toJson().toString())
        File(rec.dir, rec.fileName).writeText("media")
        return rec
    }

    private fun DesktopRecordingStorage.replaceForTest(file: File, expected: String, text: String) = writeText(file.path, text, expected)

    private fun withStorage(test: (DesktopRecordingStorage, File) -> Unit) {
        val base = Files.createTempDirectory("recording-files-").toFile()
        try {
            File(base, "target").mkdir()
            val storage = DesktopRecordingStorage { listOf(
                RecordingStorageChoice("", "", File(base, "default").path, base.usableSpace),
                RecordingStorageChoice("target", "Target", File(base, "target").path, base.usableSpace),
            ) }
            test(storage, base)
        } finally { base.deleteRecursively() }
    }
}
