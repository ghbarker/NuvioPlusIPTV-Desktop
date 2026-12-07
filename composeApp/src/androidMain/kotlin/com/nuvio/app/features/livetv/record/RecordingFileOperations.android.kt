package com.nuvio.app.features.livetv.record

import android.system.Os
import android.system.OsConstants
import java.io.File

private val androidVm get() = System.getProperty("java.vm.name").orEmpty().equals("Dalvik", true)

internal fun recordingFileProof(file: File): String = if (androidVm) {
        val stat = Os.lstat(file.absolutePath)
        check(OsConstants.S_ISREG(stat.st_mode) && !OsConstants.S_ISLNK(stat.st_mode)) { "Recording file is not regular" }
        "${stat.st_dev}:${stat.st_ino}:${stat.st_size}:${stat.st_mtime}:${stat.st_ctime}"
    } else JvmCommercialFiles.proof(file)

internal fun replaceRecordingFileAtomically(from: File, to: File) {
    if (androidVm) Os.rename(from.absolutePath, to.absolutePath) else JvmCommercialFiles.replace(from, to)
}

/** Host-only lazy object. Android uses lstat and POSIX rename on every supported API level. */
@android.annotation.SuppressLint("NewApi")
private object JvmCommercialFiles {
    fun proof(file: File): String {
        val attr = java.nio.file.Files.readAttributes(file.toPath(), java.nio.file.attribute.BasicFileAttributes::class.java,
            java.nio.file.LinkOption.NOFOLLOW_LINKS)
        check(attr.isRegularFile && !attr.isSymbolicLink)
        return "${attr.fileKey()}:${attr.size()}:${attr.lastModifiedTime()}:${attr.creationTime()}"
    }
    fun replace(from: File, to: File) {
        java.nio.file.Files.move(from.toPath(), to.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE,
            java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    }
}
