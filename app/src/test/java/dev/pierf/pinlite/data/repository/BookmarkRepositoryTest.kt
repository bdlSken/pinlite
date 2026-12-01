package dev.pierf.pinlite.data.repository

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import dev.pierf.pinlite.data.local.PinLiteDatabase
import dev.pierf.pinlite.domain.model.Pin
import dev.pierf.pinlite.domain.model.PinCollection
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BookmarkRepositoryTest {

    private lateinit var driver: SqlDriver
    private lateinit var database: PinLiteDatabase
    private lateinit var repository: BookmarkRepository

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
    }

    @Before
    fun setUp() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        PinLiteDatabase.Schema.create(driver)
        driver.execute(null, "PRAGMA foreign_keys = ON;", 0)
        database = PinLiteDatabase(driver)
        repository = BookmarkRepository(database, json, clockMs = { 5000L })
    }

    @After
    fun tearDown() {
        driver.close()
    }

    @Test
    fun saveUpdateMetaFtsAndDeleteCollectionLifecycle() = runBlocking {
        val col = repository.createCollection("Interni").getOrThrow()
        val pin = samplePin("101", "Lampada Ottone")

        assertTrue(repository.toggleSave(pin))
        repository.updateBookmarkMeta(
            pinId = "101",
            collectionId = col.id,
            notes = "Soggiorno nordico",
            tags = "ottone, luce",
        )

        val ftsFound = repository.observeBookmarks(collectionId = null, searchQuery = "ottone").first()
        assertEquals(1, ftsFound.size)
        assertEquals("Interni", ftsFound.first().collectionName)

        // Eliminando la collezione, il Pin migra in Generale e resta cercabile via FTS4
        assertTrue(repository.deleteCollection(col.id).isSuccess)
        val afterDelete = repository.observeBookmarks(collectionId = PinCollection.DEFAULT_ID, searchQuery = "soggior").first()
        assertEquals(1, afterDelete.size)
        assertEquals(PinCollection.DEFAULT_NAME, afterDelete.first().collectionName)

        assertFalse(repository.toggleSave(pin))
        assertTrue(repository.observeSavedPinIds().first().isEmpty())
    }

    @Test
    fun exportAndImportSupportsMergeAndOverwrite() = runBlocking {
        val col = repository.createCollection("Poster").getOrThrow()
        repository.savePin(samplePin("p1", "Uno"), collectionId = col.id, notes = "Nota originale", tags = "v1")
        val exported = repository.exportToJson()

        // Modifica locale prima dell'import MERGE: non deve perdere le note locali
        repository.updateBookmarkMeta("p1", col.id, notes = "Nota locale modificata", tags = "v2")
        val mergeSummary = repository.importFromJson(exported, ImportMode.MERGE).getOrThrow()
        assertEquals(0, mergeSummary.bookmarksImported)
        assertEquals(1, mergeSummary.bookmarksSkipped)
        assertEquals("Nota locale modificata", repository.getBookmarkById("p1")?.notes)

        // In OVERWRITE ripristina esattamente il backup
        val overwriteSummary = repository.importFromJson(exported, ImportMode.OVERWRITE).getOrThrow()
        assertEquals(1, overwriteSummary.bookmarksImported)
        assertEquals("Nota originale", repository.getBookmarkById("p1")?.notes)
    }

    private fun samplePin(id: String, title: String): Pin {
        return Pin(
            id = id,
            title = title,
            thumbnailUrl = "https://i.pinimg.com/474x/$id.jpg",
            originalImageUrl = "https://i.pinimg.com/originals/$id.jpg",
            width = 474,
            height = 700,
        )
    }
}
