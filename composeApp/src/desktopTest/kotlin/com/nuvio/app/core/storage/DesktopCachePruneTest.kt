// Cache version cleanup adapted from NuvioMedia/NuvioDesktop contributors (GPL-3.0).
// https://github.com/NuvioMedia/NuvioDesktop/blob/5e5ed53cd98d492dc65bf5a92e371644eb7f1969/composeApp/src/desktopTest/kotlin/com/nuvio/app/core/storage/DesktopCachePruneTest.kt
package com.nuvio.app.core.storage

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopCachePruneTest {
    @Test
    fun removesOnlyObsoleteVersionDirectories() = withTempRoot { root ->
        val current = Files.createDirectories(root.resolve("bbbbbbbbbbbbbbbbbbbbbbbb"))
        val userFiles = Files.createDirectories(root.resolve("user-data"))
        val previous = Files.createDirectories(root.resolve("aaaaaaaaaaaaaaaaaaaaaaaa"))
        Files.writeString(previous.resolve("libplayer_bridge.dll"), "stale payload")

        pruneVersionDirectories(root, current)

        assertTrue(Files.isDirectory(current))
        assertFalse(Files.exists(previous))
        assertTrue(Files.isDirectory(userFiles))
    }

    @Test
    fun leavesFilesInsideTheNamespaceAlone() = withTempRoot { root ->
        val current = Files.createDirectories(root.resolve("bbbbbbbbbbbbbbbbbbbbbbbb"))
        val stray = Files.writeString(root.resolve("notes.txt"), "keep")

        pruneVersionDirectories(root, current)

        assertTrue(Files.isDirectory(current))
        assertTrue(Files.exists(stray))
    }

    @Test
    fun doesNothingWhenTheNamespaceDoesNotExist() = withTempRoot { root ->
        val missing = root.resolve("missing")

        pruneVersionDirectories(missing, missing.resolve("bbbbbbbbbbbbbbbbbbbbbbbb"))

        assertFalse(Files.exists(missing))
    }

    @Test
    fun ignoresAVersionDirectoryOutsideTheNamespace() = withTempRoot { root ->
        val namespace = Files.createDirectories(root.resolve("namespace"))
        val installed = Files.createDirectories(namespace.resolve("installed-version"))
        val outside = Files.createDirectories(root.resolve("outside"))

        pruneVersionDirectories(namespace, outside)

        assertTrue(Files.isDirectory(installed))
    }

    private fun withTempRoot(block: (Path) -> Unit) {
        val root = Files.createTempDirectory("nuvio-cache-prune-test")
        try {
            block(root)
        } finally {
            root.toFile().deleteRecursively()
        }
    }
}
