package com.nuvio.app.features.livetv.ondemand

import com.nuvio.app.features.livetv.db.StoreContext
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

internal actual object OnDemandGenreIndexPlatform {
    @Volatile private var worker: OnDemandGenreIndexWorker? = null
    private val client by lazy {
        OkHttpClient.Builder().addInterceptor(com.nuvio.app.features.vpn.appWebVpn())
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followSslRedirects(false)
            .build()
    }

    fun initialize(context: StoreContext) {
        if (worker == null) {
            val filesDir = context.databases.toAbsolutePath().parent.toFile()
            worker = OnDemandGenreIndexWorker(filesDir, DesktopGenreCache, calls = { client })
        }
    }

    actual val available: Boolean get() = worker != null

    actual suspend fun ensure(scope: OnDemandTidyScope, current: () -> Boolean): Boolean =
        worker?.ensure(scope, current) ?: false
}

internal object DesktopGenreCache : OnDemandGenreCache {
    override fun openMetadata(file: File) = file.inputStream()

    override fun deleteMetadata(file: File) {
        Files.deleteIfExists(file.toPath())
    }

    override fun writeMetadata(file: File, receipt: ByteArray, current: () -> Boolean) {
        if (!current()) return
        val temporary = File.createTempFile("index-", ".tmp", file.parentFile)
        try {
            temporary.outputStream().use { stream ->
                stream.write(receipt)
                stream.fd.sync()
            }
            if (current()) replace(temporary, file)
        } finally {
            temporary.delete()
        }
    }

    override fun replace(from: File, to: File) {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }
}
