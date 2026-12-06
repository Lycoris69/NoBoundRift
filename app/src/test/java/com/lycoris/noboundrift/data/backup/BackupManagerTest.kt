package com.lycoris.noboundrift.data.backup

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.lycoris.noboundrift.data.local.NoBoundRiftDatabase
import com.lycoris.noboundrift.data.local.entity.ChapterEntity
import com.lycoris.noboundrift.data.local.entity.DownloadEntity
import com.lycoris.noboundrift.data.local.entity.DownloadStatus
import com.lycoris.noboundrift.data.local.entity.MangaEntity
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * End-to-end tests for [BackupManager] on Robolectric: a real SQLite file through Room, real
 * SharedPreferences and real files under filesDir, exported to / restored from real .zip files.
 *
 * Plain [Application] avoids booting the Hilt app class.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BackupManagerTest {

    private lateinit var context: Context
    private lateinit var prefs: SharedPreferences
    private lateinit var db: NoBoundRiftDatabase
    private lateinit var manager: BackupManager
    private lateinit var backupFile: File

    private val downloadsDir get() = File(context.filesDir, "downloads")

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        prefs = context.getSharedPreferences("noboundrift_prefs", Context.MODE_PRIVATE)
        db = openDb()
        manager = BackupManager(context, db, prefs)
        backupFile = File(context.cacheDir, "backup.zip")
    }

    @After
    fun tearDown() {
        runCatching { db.close() }
        context.deleteDatabase("noboundrift.db")
        downloadsDir.deleteRecursively()
        prefs.edit().clear().commit()
    }

    private fun openDb(): NoBoundRiftDatabase =
        Room.databaseBuilder(context, NoBoundRiftDatabase::class.java, "noboundrift.db")
            .addMigrations(
                NoBoundRiftDatabase.MIGRATION_4_5,
                NoBoundRiftDatabase.MIGRATION_5_6,
                NoBoundRiftDatabase.MIGRATION_6_7,
            )
            .allowMainThreadQueries()
            .build()

    /** After a restore the manager's DB is closed (the app restarts) — reopen to inspect. */
    private fun reopen(): NoBoundRiftDatabase = openDb().also { db = it }

    // ── Fixtures ──────────────────────────────────────────────────────────────

    private val manga1 = MangaEntity(
        id = "m1", title = "Solo Leveling", coverUrl = "https://x/c1.jpg", sourceId = 5L,
        url = "https://x/m1", addedAt = 1000L, latestChapterAt = 2000L,
        latestChapterUrl = "https://x/m1/c2", sortOrder = 3L, rating = 4,
        sourceUrls = """{"5":"https://x/m1"}""",
    )
    private val novel = MangaEntity(
        id = "fwn_shadow", title = "Shadow Monarch", coverUrl = "https://y/c.jpg", sourceId = 10L,
        url = "https://y/novel/shadow", addedAt = 3000L, sortOrder = 7L,
    )
    private val progress = listOf(
        ChapterEntity("https://x/m1/c1", "m1", "Chapter 1", 1f, read = true, lastReadAt = 10L),
        ChapterEntity("https://y/novel/shadow/chapter-1", "fwn_shadow", "Chapter 1", 1f, read = false, lastReadAt = 20L),
    )

    private fun download(url: String, mangaId: String, status: DownloadStatus, dir: File) = DownloadEntity(
        chapterUrl = url, mangaId = mangaId, mangaUrl = "https://x/$mangaId", sourceId = 5L,
        mangaTitle = "T", mangaCoverUrl = "", chapterTitle = "Ch", chapterNumber = 1f,
        status = status, totalPages = 2, downloadedPages = 2, localDir = dir.absolutePath, queuedAt = 1L,
    )

    private val imageDir get() = File(downloadsDir, "aa/1.0_img")
    private val novelDir get() = File(downloadsDir, "bb/1.0_txt")
    private val partialDir get() = File(downloadsDir, "aa/2.0_part")

    private fun seed() = runBlocking {
        db.mangaDao().insert(manga1)
        db.mangaDao().insert(novel)
        progress.forEach { db.chapterDao().insertOrReplace(it) }

        imageDir.mkdirs()
        File(imageDir, "0.jpg").writeBytes(ByteArray(2048) { it.toByte() })
        File(imageDir, "1.jpg").writeBytes(ByteArray(10) { 7 })
        novelDir.mkdirs()
        File(novelDir, "content.txt").writeText("# Chapter 1\nFirst paragraph.\nSecond.")
        partialDir.mkdirs()
        File(partialDir, "0.jpg").writeBytes(byteArrayOf(1, 2, 3))

        db.downloadDao().insert(download("https://x/m1/c1", "m1", DownloadStatus.COMPLETED, imageDir))
        db.downloadDao().insert(download("https://y/novel/shadow/chapter-1", "fwn_shadow", DownloadStatus.COMPLETED, novelDir))
        db.downloadDao().insert(download("https://x/m1/c2", "m1", DownloadStatus.DOWNLOADING, partialDir))

        prefs.edit()
            .putString("app_theme", "AMOLED")
            .putBoolean("keep_screen_on", true)
            .putInt("novel_font_size", 22)
            .putLong("selected_source_id", 10L)
            .putFloat("some_float", 1.5f)
            .putStringSet("some_set", setOf("a", "b"))
            .commit()
    }

    /** Simulates "reinstalled app": empty DB, default prefs, no download files. */
    private fun wipeEverything() = runBlocking {
        db.clearAllTables()
        prefs.edit().clear().putString("app_theme", "LIGHT").putBoolean("junk_key", true).commit()
        downloadsDir.deleteRecursively()
    }

    private fun export(includeDownloads: Boolean) = runBlocking {
        manager.export(Uri.fromFile(backupFile), includeDownloads)
    }

    private fun restore(file: File = backupFile) = runBlocking { manager.restore(Uri.fromFile(file)) }

    private fun expectFailure(block: () -> Unit): Throwable {
        try {
            block()
        } catch (t: Throwable) {
            return t
        }
        fail("Expected the restore to fail")
        throw AssertionError()
    }

    // ── Round trips ───────────────────────────────────────────────────────────

    @Test
    fun roundTrip_withoutDownloads_restoresLibraryProgressAndPrefs() {
        seed()
        val prefsBefore = prefs.all.toMap()
        export(includeDownloads = false)

        wipeEverything()
        restore()

        val restored = reopen()
        runBlocking {
            assertEquals(manga1, restored.mangaDao().getById("m1"))
            assertEquals(novel, restored.mangaDao().getById("fwn_shadow"))
            assertEquals(
                listOf("https://x/m1/c1"),
                restored.chapterDao().getReadUrls(progress.map { it.chapterUrl }),
            )
        }
        // Exact prefs equality: every type survives, and keys absent from the backup are gone.
        assertEquals(prefsBefore, prefs.all.toMap())
        assertFalse(prefs.contains("junk_key"))
    }

    @Test
    fun roundTrip_withoutDownloads_dropsCompletedRowsWhoseFilesAreGone() {
        seed()
        export(includeDownloads = false)
        wipeEverything()
        restore()

        val restored = reopen()
        runBlocking {
            // Files were not in the backup and are gone: "Downloaded" rows would lie → removed.
            assertNull(restored.downloadDao().getByChapterUrl("https://x/m1/c1"))
            assertNull(restored.downloadDao().getByChapterUrl("https://y/novel/shadow/chapter-1"))
        }
    }

    @Test
    fun roundTrip_withDownloads_restoresFilesByteForByte() {
        seed()
        val imageBytes = File(imageDir, "0.jpg").readBytes()
        val novelText = File(novelDir, "content.txt").readText()
        export(includeDownloads = true)

        wipeEverything()
        restore()

        assertTrue(File(imageDir, "0.jpg").readBytes().contentEquals(imageBytes))
        assertEquals(novelText, File(novelDir, "content.txt").readText())
        val restored = reopen()
        runBlocking {
            assertEquals(DownloadStatus.COMPLETED, restored.downloadDao().getByChapterUrl("https://x/m1/c1")?.status)
            assertEquals(
                DownloadStatus.COMPLETED,
                restored.downloadDao().getByChapterUrl("https://y/novel/shadow/chapter-1")?.status,
            )
        }
    }

    @Test
    fun restore_turnsInterruptedDownloadsIntoFailedSoTheyCanBeRetried() {
        seed()
        export(includeDownloads = true)
        wipeEverything()
        restore()

        val restored = reopen()
        runBlocking {
            assertEquals(DownloadStatus.FAILED, restored.downloadDao().getByChapterUrl("https://x/m1/c2")?.status)
        }
    }

    @Test
    fun restore_overwritesDataCreatedAfterTheBackup() {
        seed()
        export(includeDownloads = false)
        runBlocking { db.mangaDao().insert(manga1.copy(id = "new", title = "Added later")) }

        restore()

        val restored = reopen()
        runBlocking { assertNull(restored.mangaDao().getById("new")) }
    }

    @Test
    fun restore_reRootsDownloadPathsWhenTheFilesFolderMoved() {
        seed()
        export(includeDownloads = true)
        val realFilesDir = context.filesDir.absolutePath
        val oldFilesDir = "/data/user/0/com.old.path/files"

        // Rewrite the backup as if it had been made on a device with another files folder.
        val dbMoved = editBackupDb(backupFile) {
            it.execSQL("UPDATE downloads SET localDir = replace(localDir, ?, ?)", arrayOf(realFilesDir, oldFilesDir))
        }
        assertTrue(
            "fixture sanity: the backup must really contain the old paths",
            backupDbRows(dbMoved).all { it.startsWith(oldFilesDir) },
        )
        val moved = rewriteZip(dbMoved) { name, bytes ->
            if (name == "manifest.json") JSONObject(bytes.decodeToString()).put("filesDir", oldFilesDir).toString().toByteArray()
            else bytes
        }
        wipeEverything()
        restore(moved)

        val restored = reopen()
        runBlocking {
            val row = restored.downloadDao().getByChapterUrl("https://x/m1/c1")
            assertNotNull("row must be kept: its files exist after re-rooting", row)
            assertEquals(imageDir.absolutePath, row!!.localDir)
        }
    }

    // ── Inspect ───────────────────────────────────────────────────────────────

    @Test
    fun inspect_readsTheManifest() {
        seed()
        export(includeDownloads = true)
        val info = runBlocking { manager.inspect(Uri.fromFile(backupFile)) }
        assertTrue(info.includesDownloads)
        assertEquals(7, info.dbVersion)
        assertTrue(System.currentTimeMillis() - info.createdAt < 60_000)
    }

    @Test
    fun inspect_rejectsAZipThatIsNotABackup() {
        val other = File(context.cacheDir, "other.zip")
        writeZip(other, listOf("hello.txt" to "hi".toByteArray()))
        expectFailure { runBlocking { manager.inspect(Uri.fromFile(other)) } }
    }

    // ── Refusals must leave current data untouched ────────────────────────────

    @Test
    fun restore_rejectsPathTraversal_andKeepsCurrentData() {
        seed()
        export(includeDownloads = false)
        val evil = rewriteZip(backupFile, extra = listOf("../../evil.txt" to "pwned".toByteArray()))

        expectFailure { restore(evil) }

        assertFalse(File(context.filesDir.parentFile, "evil.txt").exists())
        assertCurrentDataIntact()
    }

    @Test
    fun restore_rejectsBackupFromNewerDatabaseVersion_andKeepsCurrentData() {
        seed()
        export(includeDownloads = false)
        val newer = editBackupDb(backupFile) { it.version = 99 }

        val error = expectFailure { restore(newer) }

        assertTrue(error.message.orEmpty().contains("newer app version"))
        assertCurrentDataIntact()
    }

    @Test
    fun restore_rejectsUnknownFormat_andKeepsCurrentData() {
        seed()
        export(includeDownloads = false)
        val future = rewriteZip(backupFile) { name, bytes ->
            if (name == "manifest.json") JSONObject(bytes.decodeToString()).put("format", 2).toString().toByteArray()
            else bytes
        }

        expectFailure { restore(future) }
        assertCurrentDataIntact()
    }

    @Test
    fun restore_rejectsBackupWithoutDatabase_andKeepsCurrentData() {
        seed()
        export(includeDownloads = false)
        val noDb = rewriteZip(backupFile) { name, bytes -> if (name.startsWith("database/")) null else bytes }

        expectFailure { restore(noDb) }
        assertCurrentDataIntact()
    }

    /** The original DB is still open and unchanged, prefs and files untouched. */
    private fun assertCurrentDataIntact() = runBlocking {
        assertEquals(manga1, db.mangaDao().getById("m1"))
        assertEquals(DownloadStatus.COMPLETED, db.downloadDao().getByChapterUrl("https://x/m1/c1")?.status)
        assertEquals("AMOLED", prefs.getString("app_theme", null))
        assertTrue(File(imageDir, "0.jpg").exists())
    }

    // ── Zip / DB helpers ──────────────────────────────────────────────────────

    private fun readZip(file: File): List<Pair<String, ByteArray>> =
        ZipInputStream(file.inputStream()).use { zip ->
            generateSequence { zip.nextEntry }.map { it.name to zip.readBytes() }.toList()
        }

    private fun writeZip(file: File, entries: List<Pair<String, ByteArray>>) {
        ZipOutputStream(file.outputStream()).use { zip ->
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }

    /** Copies [source] applying [transform] (null drops the entry) and appending [extra]. */
    private fun rewriteZip(
        source: File,
        extra: List<Pair<String, ByteArray>> = emptyList(),
        transform: (String, ByteArray) -> ByteArray? = { _, b -> b },
    ): File {
        val out = File(context.cacheDir, "rewritten-${System.nanoTime()}.zip")
        val entries = readZip(source).mapNotNull { (n, b) -> transform(n, b)?.let { n to it } }
        writeZip(out, entries + extra)
        return out
    }

    /**
     * Edits the database inside a backup. The backup holds the DB file *and* its WAL; both must
     * be opened together (the WAL overrides pages of the main file), then folded into one file.
     */
    private fun editBackupDb(source: File, edit: (SQLiteDatabase) -> Unit): File {
        val dir = File(context.cacheDir, "edit-${System.nanoTime()}").apply { mkdirs() }
        val entries = readZip(source)
        entries.filter { it.first.startsWith("database/") }
            .forEach { (name, bytes) -> File(dir, name.removePrefix("database/")).writeBytes(bytes) }
        val dbFile = File(dir, "noboundrift.db")
        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            edit(db)
            // Fold the WAL into the main file so the single db entry is complete on its own.
            db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
        }
        val out = File(context.cacheDir, "edited-${System.nanoTime()}.zip")
        writeZip(
            out,
            entries.filterNot { it.first.startsWith("database/") } +
                ("database/noboundrift.db" to dbFile.readBytes()),
        )
        return out
    }

    /** localDir of every download row in a backup's database. */
    private fun backupDbRows(backup: File): List<String> {
        val dir = File(context.cacheDir, "peek-${System.nanoTime()}").apply { mkdirs() }
        readZip(backup).filter { it.first.startsWith("database/") }
            .forEach { (name, bytes) -> File(dir, name.removePrefix("database/")).writeBytes(bytes) }
        return SQLiteDatabase.openDatabase(File(dir, "noboundrift.db").path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT localDir FROM downloads", null).use { c ->
                generateSequence { if (c.moveToNext()) c.getString(0) else null }.toList()
            }
        }
    }
}
