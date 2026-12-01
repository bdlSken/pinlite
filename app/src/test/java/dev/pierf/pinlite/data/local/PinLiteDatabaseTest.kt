package dev.pierf.pinlite.data.local

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PinLiteDatabaseTest {

    private lateinit var driver: SqlDriver
    private lateinit var database: PinLiteDatabase

    @Before
    fun setUp() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        PinLiteDatabase.Schema.create(driver)
        driver.execute(null, "PRAGMA foreign_keys = ON;", 0)
        database = PinLiteDatabase(driver)
    }

    @After
    fun tearDown() {
        driver.close()
    }

    @Test
    fun defaultCollectionExistsOnCreation() {
        val collections = database.pinLiteDatabaseQueries.selectAllCollections().executeAsList()
        assertEquals(1, collections.size)
        assertEquals("default", collections.first().id)
        assertEquals("Generale", collections.first().name)
    }

    @Test
    fun collectionLifecycleAndBookmarkFtsSearchWorkCorrectly() {
        val queries = database.pinLiteDatabaseQueries

        queries.insertCollection(id = "arch", name = "Architettura", createdAt = 100L)

        queries.transaction {
            queries.upsertBookmark(
                id = "pin-1",
                title = "Scala elicoidale minimalista",
                thumbnailUrl = "https://i.pinimg.com/474x/1.jpg",
                originalImageUrl = "https://i.pinimg.com/originals/1.jpg",
                width = 800,
                height = 1200,
                sourceUrl = "https://example.com/stairs",
                pinterestUrl = "https://www.pinterest.com/pin/1/",
                collectionId = "arch",
                notes = "Riferimento cemento-legno",
                tags = "brutalismo, interni",
                savedAt = 1000L,
                syncedToRemote = 0L,
                remoteBoardId = null,
            )
            queries.upsertBookmarkFts(
                bookmarkId = "pin-1",
                title = "Scala elicoidale minimalista",
                notes = "Riferimento cemento-legno",
                tags = "brutalismo, interni",
                collectionName = "Architettura",
            )
        }

        // Match per prefix con caratteri speciali sanitizzati
        val ftsByNote = FtsQuerySanitizer.toPrefixQuery("cemento-legno!")
        assertNotNull(ftsByNote)
        val foundByNote = queries.searchBookmarksFts(ftsByNote!!).executeAsList()
        assertEquals(1, foundByNote.size)
        assertEquals("pin-1", foundByNote.first().id)
        assertEquals("Architettura", foundByNote.first().collectionName)

        // Match per nome collezione
        val ftsByCollection = FtsQuerySanitizer.toPrefixQuery("architet")
        val foundByCollection = queries.searchBookmarksFts(ftsByCollection!!).executeAsList()
        assertEquals(1, foundByCollection.size)

        // Spostamento sicuro prima dell'eliminazione collezione (rispetta ON DELETE RESTRICT)
        queries.transaction {
            queries.moveBookmarksToCollection(collectionId = "default", collectionId_ = "arch")
            queries.deleteCollectionById("arch")
            queries.clearBookmarkFts()
            queries.rebuildBookmarkFts()
        }

        val moved = queries.selectBookmarkById("pin-1").executeAsOne()
        assertEquals("default", moved.collectionId)
        assertEquals("Generale", moved.collectionName)

        val ftsAfterMove = queries.searchBookmarksFts(FtsQuerySanitizer.toPrefixQuery("generale")!!).executeAsList()
        assertEquals(1, ftsAfterMove.size)
    }

    @Test
    fun searchHistoryMaintainsDescendingOrderAndUpsert() {
        val queries = database.pinLiteDatabaseQueries
        queries.upsertSearchQuery("brutalism", 10L)
        queries.upsertSearchQuery("typography", 20L)
        queries.upsertSearchQuery("brutalism", 30L)

        val history = queries.selectRecentSearches(10).executeAsList()
        assertEquals(2, history.size)
        assertEquals("brutalism", history[0].query)
        assertEquals("typography", history[1].query)
        assertTrue(history[0].lastSearchedAt > history[1].lastSearchedAt)
    }
}
