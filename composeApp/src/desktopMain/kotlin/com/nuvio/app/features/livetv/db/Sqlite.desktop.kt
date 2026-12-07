package com.nuvio.app.features.livetv.db

import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.SQLException
import java.util.concurrent.locks.ReentrantLock
import kotlinx.coroutines.CancellationException

internal data class StoreContext(val databases: Path) {
    val applicationContext: StoreContext get() = this
}

internal typealias SQLiteException = SQLException

internal class ContentValues {
    val values = linkedMapOf<String, Any?>()
    fun put(key: String, value: Any?) { values[key] = value }
    fun putNull(key: String) { values[key] = null }
}

internal class CancellationSignal {
    private val lock = Any()
    private var cancelled = false
    private var statement: PreparedStatement? = null

    fun cancel() {
        synchronized(lock) {
            cancelled = true
            runCatching { statement?.cancel() }
        }
    }

    fun attach(next: PreparedStatement) = synchronized(lock) {
        if (cancelled) throw CancellationException("Database query cancelled")
        statement = next
    }

    fun detach(ended: PreparedStatement) = synchronized(lock) {
        if (statement === ended) statement = null
    }
}

internal abstract class SQLiteOpenHelper(
    context: StoreContext, name: String, unusedFactory: Any?, private val version: Int,
) {
    private val path = context.databases.resolve(name)
    private var wal = false
    val writableDatabase: SQLiteDatabase by lazy {
        Files.createDirectories(path.parent)
        val db = SQLiteDatabase(path)
        if (wal) db.execSQL("PRAGMA journal_mode = WAL")
        db.beginTransaction()
        try {
            val old = db.rawQuery("PRAGMA user_version", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
            if (old == 0) onCreate(db)
            else if (old < version) onUpgrade(db, old, version)
            else if (old > version) error("Database is from a newer Nuvio + IPTV build")
            db.execSQL("PRAGMA user_version = $version")
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        db
    }
    val readableDatabase: SQLiteDatabase get() = writableDatabase
    fun setWriteAheadLoggingEnabled(enabled: Boolean) { wal = enabled }
    abstract fun onCreate(db: SQLiteDatabase)
    abstract fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int)
}

internal class SQLiteDatabase(private val path: Path) {
    private class Transaction(val connection: Connection) {
        var committed = false
    }
    private val writing = ReentrantLock()
    private val transaction = ThreadLocal<Transaction>()

    private fun open(): Connection {
        val connection = DriverManager.getConnection("jdbc:sqlite:${path.toAbsolutePath()}")
        try {
            connection.createStatement().use { it.execute("PRAGMA busy_timeout=5000") }
            return connection
        } catch (error: Throwable) {
            connection.close()
            throw error
        }
    }

    fun beginTransaction() {
        check(transaction.get() == null) { "Database transaction is already active" }
        writing.lock()
        try {
            val connection = open()
            try {
                connection.autoCommit = false
                transaction.set(Transaction(connection))
            } catch (error: Throwable) {
                connection.close()
                throw error
            }
        } catch (error: Throwable) {
            writing.unlock()
            throw error
        }
    }
    fun beginTransactionNonExclusive() = beginTransaction()
    fun setTransactionSuccessful() { checkNotNull(transaction.get()).committed = true }
    fun endTransaction() {
        val state = checkNotNull(transaction.get())
        transaction.remove()
        try {
            state.connection.use { if (state.committed) it.commit() else it.rollback() }
        } finally {
            writing.unlock()
        }
    }

    fun rawQuery(sql: String, arguments: Array<out Any?>?, cancellation: CancellationSignal? = null): Cursor {
        val state = transaction.get()
        val connection = state?.connection ?: open()
        try {
            val statement = connection.prepareStatement(sql)
            try {
                arguments?.forEachIndexed { index, value -> statement.setObject(index + 1, value) }
                cancellation?.attach(statement)
                return Cursor(statement.executeQuery(), statement, if (state == null) connection else null) {
                    cancellation?.detach(statement)
                }
            } catch (error: Throwable) {
                cancellation?.detach(statement)
                statement.close()
                throw error
            }
        } catch (error: Throwable) {
            if (state == null) connection.close()
            throw error
        }
    }

    private fun <T> withConnection(work: (Connection) -> T): T {
        val state = transaction.get()
        return if (state != null) work(state.connection) else open().use(work)
    }

    fun execSQL(sql: String, args: Array<out Any?> = emptyArray()) {
        withConnection { connection ->
            connection.prepareStatement(sql).use { statement ->
                args.forEachIndexed { index, value -> statement.setObject(index + 1, value) }
                statement.execute()
            }
        }
    }

    fun delete(table: String, where: String?, args: Array<String>?): Int =
        update("DELETE FROM $table" + (where?.let { " WHERE $it" } ?: ""), args.orEmpty().asList())

    fun insertWithOnConflict(table: String, nullColumnHack: String?, values: ContentValues, algorithm: Int): Long {
        val mode = when (algorithm) {
            CONFLICT_REPLACE -> "OR REPLACE"
            CONFLICT_IGNORE -> "OR IGNORE"
            else -> error("Unsupported SQLite conflict mode")
        }
        val columns = values.values.keys.joinToString(",")
        val placeholders = values.values.keys.joinToString(",") { "?" }
        return if (update("INSERT $mode INTO $table ($columns) VALUES ($placeholders)", values.values.values.toList()) == 0) -1 else 1
    }

    fun compileStatement(sql: String): SqlStatement = SqlStatement(this, sql)

    internal fun update(sql: String, args: List<Any?>): Int = withConnection { connection ->
        connection.prepareStatement(sql).use { statement ->
            args.forEachIndexed { index, value -> statement.setObject(index + 1, value) }
            statement.executeUpdate()
        }
    }

    internal class SqlStatement(private val db: SQLiteDatabase, private val sql: String) : AutoCloseable {
        private val bindings = mutableMapOf<Int, Any?>()
        fun clearBindings() = bindings.clear()
        fun bindString(index: Int, value: String) { bindings[index] = value }
        fun bindLong(index: Int, value: Long) { bindings[index] = value }
        fun bindNull(index: Int) { bindings[index] = null }
        private fun arguments(): List<Any?> = (1..(bindings.keys.maxOrNull() ?: 0)).map(bindings::get)
        fun executeInsert(): Long = if (db.update(sql, arguments()) == 0) -1 else 1
        fun executeUpdateDelete(): Int = db.update(sql, arguments())
        fun simpleQueryForLong(): Long =
            db.rawQuery(sql, arguments().toTypedArray()).use { check(it.moveToFirst()); it.getLong(0) }

        override fun close() = bindings.clear()
    }

    companion object {
        const val CONFLICT_IGNORE = 4
        const val CONFLICT_REPLACE = 5
    }
}
