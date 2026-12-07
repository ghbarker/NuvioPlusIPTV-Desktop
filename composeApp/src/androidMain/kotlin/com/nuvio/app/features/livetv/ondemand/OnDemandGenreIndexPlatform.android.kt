package com.nuvio.app.features.livetv.ondemand

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import android.util.AtomicFile
import com.nuvio.app.features.addons.AddonHttpClientProvider
import com.nuvio.app.features.livetv.model.LiveTvClock
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import okhttp3.Call

internal actual object OnDemandGenreIndexPlatform {
    private var worker: OnDemandGenreIndexAndroid? = null
    fun initialize(context: Context) { if (worker == null) worker = OnDemandGenreIndexAndroid(context.applicationContext) }
    actual val available: Boolean get() = worker != null
    actual suspend fun ensure(scope: OnDemandTidyScope, current: () -> Boolean): Boolean = worker?.ensure(scope, current) ?: false
}

internal class OnDemandGenreIndexAndroid(
    context: Context,
    database: () -> SQLiteDatabase = OnDemandStore::genreIndexDb,
    calls: () -> Call.Factory = AddonHttpClientProvider::get,
    clock: () -> Long = LiveTvClock::nowMs,
) {
    private val worker = OnDemandGenreIndexWorker(context.filesDir, AndroidGenreCache, database, calls, clock)

    suspend fun ensure(scope: OnDemandTidyScope, current: () -> Boolean): Boolean = worker.ensure(scope, current)
}

private object AndroidGenreCache : OnDemandGenreCache {
    override fun openMetadata(file: File) = AtomicFile(file).openRead()

    override fun deleteMetadata(file: File) = AtomicFile(file).delete()

    override fun writeMetadata(file: File, receipt: ByteArray, current: () -> Boolean) {
        if (!current()) return
        val metadata = AtomicFile(file)
        var output: FileOutputStream? = null
        try {
            output = metadata.startWrite()
            output.write(receipt)
            output.fd.sync()
            if (!current()) return
            metadata.finishWrite(output)
            output = null
        } finally {
            output?.let(metadata::failWrite)
        }
    }

    override fun replace(from: File, to: File) {
        if (Build.VERSION.SDK_INT < 26 || System.getProperty("java.vm.name").orEmpty().equals("Dalvik", true)) {
            android.system.Os.rename(from.absolutePath, to.absolutePath)
        } else {
            OnDemandGenreCacheNio.replace(from, to)
        }
    }
}

@androidx.annotation.RequiresApi(26)
private object OnDemandGenreCacheNio {
    fun replace(from: File, to: File) {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }
}
