package com.lycoris.noboundrift.data.backup

import android.content.Context
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.work.WorkManager
import com.lycoris.noboundrift.BuildConfig
import com.lycoris.noboundrift.data.local.NoBoundRiftDatabase
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/** Summary of a backup file, read from its `manifest.json`. */
data class BackupInfo(
    val createdAt: Long,
    val appVersion: String,
    val dbVersion: Int,
    val includesDownloads: Boolean,
)

/**
 * Manual backup / restore of everything the app stores, to a single `.zip` the user places
 * anywhere through the system file picker (so it survives uninstalling the app):
 *
 * ```
 * manifest.json                      format, app + DB version, filesDir, includesDownloads
 * database/noboundrift.db (+ -wal)   Room DB: library, reading progress, download records
 * prefs.json                         every SharedPreferences value, with its type
 * files/downloads/…                  optional: downloaded chapter files
 * ```
 *
 * Restore replaces the DB, prefs and (if present in the backup) the downloads, then the caller
 * must restart the process ([restore] closes the Room database, so the running app can no
 * longer use it).
 */
@Singleton
class BackupManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: NoBoundRiftDatabase,
    private val prefs: SharedPreferences,
) {
    companion object {
        private const val FORMAT = 1
        private const val DB_NAME = "noboundrift.db"
        private const val MANIFEST = "manifest.json"
        private const val PREFS = "prefs.json"
        private const val DB_DIR = "database/"
        private const val FILES_PREFIX = "files/"
        private const val DOWNLOADS_DIR = "downloads"
    }

    private val downloadsDir get() = File(context.filesDir, DOWNLOADS_DIR)

    /** Total size in bytes of downloaded chapter files (shown next to the "include" switch). */
    suspend fun downloadsSizeBytes(): Long = withContext(Dispatchers.IO) {
        downloadsDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    // ── Export ────────────────────────────────────────────────────────────────

    suspend fun export(target: Uri, includeDownloads: Boolean) = withContext(Dispatchers.IO) {
        val out = context.contentResolver.openOutputStream(target, "wt")
            ?: error("Could not open the backup file for writing")
        out.use { writeZip(it, includeDownloads) }
    }

    private fun writeZip(output: OutputStream, includeDownloads: Boolean) {
        ZipOutputStream(output.buffered()).use { zip ->
            // Images are already compressed; fast compression keeps big backups quick.
            zip.setLevel(Deflater.BEST_SPEED)

            val manifest = JSONObject()
                .put("format", FORMAT)
                .put("createdAt", System.currentTimeMillis())
                .put("appVersion", BuildConfig.VERSION_NAME)
                .put("dbVersion", database.openHelper.readableDatabase.version)
                .put("filesDir", context.filesDir.absolutePath)
                .put("includesDownloads", includeDownloads)
            zip.putText(MANIFEST, manifest.toString(2))
            zip.putText(PREFS, prefsToJson().toString(2))
            writeDatabase(zip)
            if (includeDownloads && downloadsDir.exists()) {
                downloadsDir.walkTopDown().filter { it.isFile && !it.name.endsWith(".tmp") }.forEach { file ->
                    val relative = file.relativeTo(context.filesDir).invariantSeparatorsPath
                    zip.putNextEntry(ZipEntry(FILES_PREFIX + relative))
                    file.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        }
    }

    /**
     * Copies the SQLite file consistently: flush the WAL into the main file, then copy the files
     * while holding a write transaction so no other writer (e.g. a download worker) can commit
     * or checkpoint mid-copy. Any WAL left over is copied too, so nothing committed is lost.
     */
    private fun writeDatabase(zip: ZipOutputStream) {
        val db = database.openHelper.writableDatabase
        db.query("PRAGMA wal_checkpoint(FULL)").use { it.moveToFirst() }
        val dbFile = context.getDatabasePath(DB_NAME)
        val walFile = File(dbFile.path + "-wal")
        database.runInTransaction {
            zip.putNextEntry(ZipEntry(DB_DIR + DB_NAME))
            dbFile.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
            if (walFile.exists() && walFile.length() > 0) {
                zip.putNextEntry(ZipEntry(DB_DIR + walFile.name))
                walFile.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    private fun prefsToJson(): JSONObject {
        val json = JSONObject()
        prefs.all.forEach { (key, value) ->
            val entry = when (value) {
                is String -> JSONObject().put("t", "s").put("v", value)
                is Boolean -> JSONObject().put("t", "b").put("v", value)
                is Int -> JSONObject().put("t", "i").put("v", value)
                is Long -> JSONObject().put("t", "l").put("v", value)
                is Float -> JSONObject().put("t", "f").put("v", value.toDouble())
                is Set<*> -> JSONObject().put("t", "ss").put("v", JSONArray(value.map { it.toString() }))
                else -> null
            }
            if (entry != null) json.put(key, entry)
        }
        return json
    }

    private fun ZipOutputStream.putText(name: String, text: String) {
        putNextEntry(ZipEntry(name))
        write(text.toByteArray(Charsets.UTF_8))
        closeEntry()
    }

    // ── Inspect ───────────────────────────────────────────────────────────────

    /** Reads only the manifest, to show what a backup contains before restoring it. */
    suspend fun inspect(source: Uri): BackupInfo = withContext(Dispatchers.IO) {
        openZip(source).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name == MANIFEST) return@withContext parseManifest(zip.readBytes().decodeToString())
            }
        }
        error("Not a NoBoundRift backup (manifest.json missing)")
    }

    private fun parseManifest(text: String): BackupInfo {
        val json = JSONObject(text)
        val format = json.optInt("format", -1)
        if (format != FORMAT) error("Unsupported backup format ($format)")
        return BackupInfo(
            createdAt = json.optLong("createdAt"),
            appVersion = json.optString("appVersion"),
            dbVersion = json.optInt("dbVersion"),
            includesDownloads = json.optBoolean("includesDownloads"),
        )
    }

    // ── Restore ───────────────────────────────────────────────────────────────

    /**
     * Restores [source]. Everything is first unpacked into a staging folder and validated; the
     * current data is only touched once that succeeded. Afterwards the Room database is closed:
     * the caller **must restart the app**.
     */
    suspend fun restore(source: Uri) = withContext(Dispatchers.IO) {
        val staging = File(context.filesDir, "restore_staging").apply { deleteRecursively(); mkdirs() }
        try {
            unpack(source, staging)

            val manifestFile = File(staging, MANIFEST)
            if (!manifestFile.exists()) error("Not a NoBoundRift backup (manifest.json missing)")
            val manifestJson = JSONObject(manifestFile.readText())
            parseManifest(manifestJson.toString())
            val stagedDb = File(staging, DB_DIR + DB_NAME)
            if (!stagedDb.exists()) error("Backup has no database")

            // A backup from a newer app version would hit Room's destructive fallback and be
            // wiped on open — refuse instead.
            val currentVersion = database.openHelper.readableDatabase.version
            val backupVersion = SQLiteDatabase.openDatabase(stagedDb.path, null, SQLiteDatabase.OPEN_READONLY)
                .use { it.version }
            if (backupVersion > currentVersion) {
                error("This backup comes from a newer app version — update the app first")
            }

            // Point of no return: stop downloads, close Room, swap the data in.
            WorkManager.getInstance(context).cancelAllWork()
            database.close()

            val dbFile = context.getDatabasePath(DB_NAME)
            listOf("", "-wal", "-shm", "-journal").forEach { File(dbFile.path + it).delete() }
            stagedDb.copyTo(dbFile, overwrite = true)
            File(staging, DB_DIR + DB_NAME + "-wal").takeIf { it.exists() }
                ?.copyTo(File(dbFile.path + "-wal"), overwrite = true)

            restorePrefs(JSONObject(File(staging, PREFS).takeIf { it.exists() }?.readText() ?: "{}"))

            val stagedDownloads = File(staging, FILES_PREFIX + DOWNLOADS_DIR)
            if (manifestJson.optBoolean("includesDownloads") && stagedDownloads.exists()) {
                downloadsDir.deleteRecursively()
                if (!stagedDownloads.renameTo(downloadsDir)) {
                    stagedDownloads.copyRecursively(downloadsDir, overwrite = true)
                }
            }

            fixDownloadRecords(dbFile, oldFilesDir = manifestJson.optString("filesDir"))
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun unpack(source: Uri, staging: File) {
        val root = staging.canonicalPath + File.separator
        openZip(source).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                val target = File(staging, entry.name)
                // Zip-slip guard: never write outside the staging folder.
                if (!target.canonicalPath.startsWith(root)) error("Invalid backup entry: ${entry.name}")
                target.parentFile?.mkdirs()
                target.outputStream().use { zip.copyTo(it) }
            }
        }
    }

    private fun openZip(source: Uri): ZipInputStream {
        val input: InputStream = context.contentResolver.openInputStream(source)
            ?: error("Could not open the backup file")
        return ZipInputStream(input.buffered())
    }

    private fun restorePrefs(json: JSONObject) {
        val editor = prefs.edit().clear()
        json.keys().forEach { key ->
            val entry = json.optJSONObject(key) ?: return@forEach
            when (entry.optString("t")) {
                "s" -> editor.putString(key, entry.optString("v"))
                "b" -> editor.putBoolean(key, entry.optBoolean("v"))
                "i" -> editor.putInt(key, entry.optInt("v"))
                "l" -> editor.putLong(key, entry.optLong("v"))
                "f" -> editor.putFloat(key, entry.optDouble("v").toFloat())
                "ss" -> {
                    val arr = entry.optJSONArray("v") ?: JSONArray()
                    editor.putStringSet(key, (0 until arr.length()).map { arr.getString(it) }.toSet())
                }
            }
        }
        editor.commit() // synchronous: the process is restarted right after
    }

    /**
     * Download rows store absolute folder paths. Re-root them if the app's files folder moved,
     * drop "completed" rows whose files are not on disk (backup without downloads), and turn
     * interrupted ones into FAILED so they can be retried.
     */
    private fun fixDownloadRecords(dbFile: File, oldFilesDir: String) {
        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            val newFilesDir = context.filesDir.absolutePath
            if (oldFilesDir.isNotBlank() && oldFilesDir != newFilesDir) {
                db.execSQL(
                    "UPDATE downloads SET localDir = ? || substr(localDir, ?) WHERE localDir LIKE ? || '%'",
                    arrayOf(newFilesDir, oldFilesDir.length + 1, oldFilesDir),
                )
            }
            db.execSQL("UPDATE downloads SET status = 'FAILED' WHERE status IN ('QUEUED', 'DOWNLOADING')")
            val missing = mutableListOf<String>()
            db.rawQuery("SELECT chapterUrl, localDir FROM downloads WHERE status = 'COMPLETED'", null).use { c ->
                while (c.moveToNext()) {
                    val dir = File(c.getString(1))
                    if (!dir.isDirectory || dir.listFiles().isNullOrEmpty()) missing += c.getString(0)
                }
            }
            missing.forEach { db.execSQL("DELETE FROM downloads WHERE chapterUrl = ?", arrayOf(it)) }
        }
    }
}
