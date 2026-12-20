// Adapted from tacodong/NuvioPlusIPTV-Desktop and contributors (GPL-3.0).
// https://github.com/tacodong/NuvioPlusIPTV-Desktop/blob/a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9/composeApp/src/desktopTest/kotlin/com/nuvio/app/features/livetv/data/LiveTvFilesDesktopTest.kt
package com.nuvio.app.features.livetv.data

import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LiveTvFilesDesktopTest {
    private lateinit var root: Path
    private lateinit var epg: Path

    @BeforeTest
    fun setUp() {
        root = Files.createTempDirectory("livetv-files-test")
        epg = Files.createDirectories(root.resolve("livetv/epg"))
        LiveTvFiles.directoryForTests = root
    }

    @AfterTest
    fun tearDown() {
        LiveTvFiles.directoryForTests = null
        root.toFile().deleteRecursively()
    }

    @Test
    fun sweepsOnlyStaleRegularTempFilesOnFirstFolderUse() {
        val stale = age(Files.createFile(epg.resolve(".livetv-abandoned.tmp")))
        val fresh = Files.createFile(epg.resolve(".livetv-active.tmp"))
        val unrelated = age(Files.createFile(epg.resolve("unrelated.tmp")))
        val otherSuffix = age(Files.createFile(epg.resolve(".livetv-snapshot.gz")))
        val matchingDirectory = age(Files.createDirectory(epg.resolve(".livetv-directory.tmp")))
        // Creating a symlink on Windows can require Developer Mode or elevated privileges.
        val link = if (!System.getProperty("os.name").startsWith("Windows")) {
            Files.createSymbolicLink(epg.resolve(".livetv-link.tmp"), unrelated)
        } else null
        val playlistFolder = Files.createDirectory(epg.resolveSibling("playlists"))
        val otherFolderTemp = age(Files.createFile(playlistFolder.resolve(".livetv-abandoned.tmp")))

        assertTrue(".livetv-active.tmp" !in LiveTvFiles.list("epg"))

        assertFalse(Files.exists(stale))
        assertTrue(Files.exists(fresh))
        assertTrue(Files.exists(unrelated))
        assertTrue(Files.exists(otherSuffix))
        assertTrue(Files.isDirectory(matchingDirectory))
        if (link != null) assertTrue(Files.isSymbolicLink(link))
        assertTrue(Files.exists(otherFolderTemp))

        age(fresh)
        LiveTvFiles.list("epg")
        assertTrue(Files.exists(fresh))
        LiveTvFiles.list("playlists")
        assertFalse(Files.exists(otherFolderTemp))
    }

    @Test
    fun failedStreamingWriteLeavesNoTempFile() = runBlocking {
        val name = "guide.xml"
        LiveTvFiles.writeSmall("epg", name, "previous guide")
        assertFailsWith<IOException> {
            LiveTvFiles.writeTextStream("epg", name, publish = { it() }) { write ->
                write("partial guide")
                throw IOException("producer failed")
            }
        }

        assertEquals("previous guide", Files.readString(epg.resolve(name)))
        // Inspect the filesystem directly: LiveTvFiles.list hides temp files.
        Files.newDirectoryStream(epg).use { entries ->
            assertEquals(listOf(name), entries.map { it.fileName.toString() })
        }
    }

    private fun age(path: Path): Path = Files.setLastModifiedTime(
        path,
        FileTime.fromMillis(System.currentTimeMillis() - TimeUnit.HOURS.toMillis(2)),
    )
}
