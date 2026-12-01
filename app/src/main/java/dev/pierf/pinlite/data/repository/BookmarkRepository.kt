package dev.pierf.pinlite.data.repository

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import dev.pierf.pinlite.data.local.FtsQuerySanitizer
import dev.pierf.pinlite.data.local.PinLiteDatabase
import dev.pierf.pinlite.domain.model.Pin
import dev.pierf.pinlite.domain.model.PinCollection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

@Serializable
data class BackupCollection(
    val id: String,
    val name: String,
    val createdAt: Long,
)

@Serializable
data class BackupBookmark(
    val id: String,
    val title: String,
    val thumbnailUrl: String,
    val originalImageUrl: String,
    val width: Int,
    val height: Int,
    val sourceUrl: String? = null,
    val pinterestUrl: String? = null,
    val collectionId: String = PinCollection.DEFAULT_ID,
    val notes: String = "",
    val tags: String = "",
    val savedAt: Long,
    val syncedToRemote: Boolean = false,
    val remoteBoardId: String? = null,
)

@Serializable
data class BookmarkBackupPayload(
    val version: Int = 1,
    val exportedAtEpochMs: Long,
    val collections: List<BackupCollection>,
    val bookmarks: List<BackupBookmark>,
)

enum class ImportMode {
    MERGE,
    OVERWRITE,
}

data class ImportSummary(
    val collectionsImported: Int,
    val bookmarksImported: Int,
    val bookmarksSkipped: Int,
)

class BookmarkRepository(
    private val database: PinLiteDatabase,
    private val json: Json,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val queries = database.pinLiteDatabaseQueries

    fun observeCollections(): Flow<List<PinCollection>> {
        return queries.selectAllCollections()
            .asFlow()
            .mapToList(Dispatchers.IO)
            .map { rows ->
                rows.map { row ->
                    PinCollection(
                        id = row.id,
                        name = row.name,
                        createdAt = row.createdAt,
                    )
                }
            }
    }

    fun observeSavedPinIds(): Flow<Set<String>> {
        return queries.selectSavedBookmarkIds()
            .asFlow()
            .mapToList(Dispatchers.IO)
            .map { it.toSet() }
    }

    fun observeBookmarks(
        collectionId: String?,
        searchQuery: String,
    ): Flow<List<Pin>> {
        val ftsQuery = FtsQuerySanitizer.toPrefixQuery(searchQuery)
        if (ftsQuery == null) {
            val baseFlow = if (collectionId == null) {
                queries.selectAllBookmarksWithCollection()
                    .asFlow()
                    .mapToList(Dispatchers.IO)
                    .map { rows ->
                        rows.map { row ->
                            mapToDomainPin(
                                id = row.id,
                                title = row.title,
                                thumbnailUrl = row.thumbnailUrl,
                                originalImageUrl = row.originalImageUrl,
                                width = row.width,
                                height = row.height,
                                sourceUrl = row.sourceUrl,
                                pinterestUrl = row.pinterestUrl,
                                collectionId = row.collectionId,
                                collectionName = row.collectionName,
                                notes = row.notes,
                                tags = row.tags,
                                savedAt = row.savedAt,
                            )
                        }
                    }
            } else {
                queries.selectBookmarksByCollection(collectionId)
                    .asFlow()
                    .mapToList(Dispatchers.IO)
                    .map { rows ->
                        rows.map { row ->
                            mapToDomainPin(
                                id = row.id,
                                title = row.title,
                                thumbnailUrl = row.thumbnailUrl,
                                originalImageUrl = row.originalImageUrl,
                                width = row.width,
                                height = row.height,
                                sourceUrl = row.sourceUrl,
                                pinterestUrl = row.pinterestUrl,
                                collectionId = row.collectionId,
                                collectionName = row.collectionName,
                                notes = row.notes,
                                tags = row.tags,
                                savedAt = row.savedAt,
                            )
                        }
                    }
            }
            return baseFlow
        }

        return queries.searchBookmarksFts(ftsQuery)
            .asFlow()
            .mapToList(Dispatchers.IO)
            .map { rows ->
                rows.asSequence()
                    .filter { collectionId == null || it.collectionId == collectionId }
                    .map { row ->
                        mapToDomainPin(
                            id = row.id,
                            title = row.title,
                            thumbnailUrl = row.thumbnailUrl,
                            originalImageUrl = row.originalImageUrl,
                            width = row.width,
                            height = row.height,
                            sourceUrl = row.sourceUrl,
                            pinterestUrl = row.pinterestUrl,
                            collectionId = row.collectionId,
                            collectionName = row.collectionName,
                            notes = row.notes,
                            tags = row.tags,
                            savedAt = row.savedAt,
                        )
                    }
                    .toList()
            }
    }

    suspend fun getBookmarkById(pinId: String): Pin? = withContext(Dispatchers.IO) {
        queries.selectBookmarkById(pinId).executeAsOneOrNull()?.let { row ->
            mapToDomainPin(
                id = row.id,
                title = row.title,
                thumbnailUrl = row.thumbnailUrl,
                originalImageUrl = row.originalImageUrl,
                width = row.width,
                height = row.height,
                sourceUrl = row.sourceUrl,
                pinterestUrl = row.pinterestUrl,
                collectionId = row.collectionId,
                collectionName = row.collectionName,
                notes = row.notes,
                tags = row.tags,
                savedAt = row.savedAt,
            )
        }
    }

    suspend fun savePin(
        pin: Pin,
        collectionId: String = PinCollection.DEFAULT_ID,
        notes: String = pin.notes,
        tags: String = pin.tags,
    ) = withContext(Dispatchers.IO) {
        queries.transaction {
            val targetCollection = queries.selectCollectionById(collectionId).executeAsOneOrNull()
                ?: queries.selectCollectionById(PinCollection.DEFAULT_ID).executeAsOne()
            val savedAt = pin.savedAt ?: clockMs()

            queries.upsertBookmark(
                id = pin.id,
                title = pin.title,
                thumbnailUrl = pin.thumbnailUrl,
                originalImageUrl = pin.originalImageUrl,
                width = pin.width.toLong(),
                height = pin.height.toLong(),
                sourceUrl = pin.sourceUrl,
                pinterestUrl = pin.pinterestUrl,
                collectionId = targetCollection.id,
                notes = notes,
                tags = tags,
                savedAt = savedAt,
                syncedToRemote = 0L,
                remoteBoardId = null,
            )
            queries.deleteBookmarkFtsById(pin.id)
            queries.upsertBookmarkFts(
                bookmarkId = pin.id,
                title = pin.title,
                notes = notes,
                tags = tags,
                collectionName = targetCollection.name,
            )
        }
    }

    suspend fun toggleSave(pin: Pin): Boolean = withContext(Dispatchers.IO) {
        val exists = queries.selectBookmarkById(pin.id).executeAsOneOrNull() != null
        if (exists) {
            removeBookmark(pin.id)
            false
        } else {
            savePin(pin)
            true
        }
    }

    suspend fun updateBookmarkMeta(
        pinId: String,
        collectionId: String,
        notes: String,
        tags: String,
    ) = withContext(Dispatchers.IO) {
        queries.transaction {
            val existing = queries.selectBookmarkById(pinId).executeAsOneOrNull() ?: return@transaction
            val targetCollection = queries.selectCollectionById(collectionId).executeAsOneOrNull()
                ?: queries.selectCollectionById(PinCollection.DEFAULT_ID).executeAsOne()

            queries.updateBookmarkCollectionAndMeta(
                collectionId = targetCollection.id,
                notes = notes,
                tags = tags,
                id = pinId,
            )
            queries.deleteBookmarkFtsById(pinId)
            queries.upsertBookmarkFts(
                bookmarkId = pinId,
                title = existing.title,
                notes = notes,
                tags = tags,
                collectionName = targetCollection.name,
            )
        }
    }

    suspend fun removeBookmark(pinId: String) = withContext(Dispatchers.IO) {
        queries.transaction {
            queries.deleteBookmarkById(pinId)
            queries.deleteBookmarkFtsById(pinId)
        }
    }

    suspend fun createCollection(name: String): Result<PinCollection> = withContext(Dispatchers.IO) {
        val clean = name.trim()
        if (clean.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Il nome della collezione non può essere vuoto"))
        }

        val existing = queries.selectAllCollections().executeAsList()
        if (existing.any { it.name.equals(clean, ignoreCase = true) }) {
            return@withContext Result.failure(IllegalArgumentException("Esiste già una collezione \"$clean\""))
        }

        val created = PinCollection(
            id = UUID.randomUUID().toString(),
            name = clean,
            createdAt = clockMs(),
        )
        queries.insertCollection(created.id, created.name, created.createdAt)
        Result.success(created)
    }

    suspend fun renameCollection(collectionId: String, newName: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (collectionId == PinCollection.DEFAULT_ID) {
            return@withContext Result.failure(IllegalArgumentException("La collezione Generale non può essere rinominata"))
        }
        val clean = newName.trim()
        if (clean.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Il nome non può essere vuoto"))
        }

        val existing = queries.selectAllCollections().executeAsList()
        if (existing.any { it.id != collectionId && it.name.equals(clean, ignoreCase = true) }) {
            return@withContext Result.failure(IllegalArgumentException("Esiste già una collezione \"$clean\""))
        }

        queries.transaction {
            queries.renameCollection(name = clean, id = collectionId)
            queries.clearBookmarkFts()
            queries.rebuildBookmarkFts()
        }
        Result.success(Unit)
    }

    suspend fun deleteCollection(collectionId: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (collectionId == PinCollection.DEFAULT_ID) {
            return@withContext Result.failure(IllegalArgumentException("La collezione Generale non può essere eliminata"))
        }

        queries.transaction {
            queries.moveBookmarksToCollection(
                collectionId = PinCollection.DEFAULT_ID,
                collectionId_ = collectionId,
            )
            queries.deleteCollectionById(collectionId)
            queries.clearBookmarkFts()
            queries.rebuildBookmarkFts()
        }
        Result.success(Unit)
    }

    suspend fun exportToJson(): String = withContext(Dispatchers.IO) {
        val collections = queries.selectAllCollections().executeAsList().map {
            BackupCollection(id = it.id, name = it.name, createdAt = it.createdAt)
        }
        val bookmarks = queries.selectAllBookmarksWithCollection().executeAsList().map {
            BackupBookmark(
                id = it.id,
                title = it.title,
                thumbnailUrl = it.thumbnailUrl,
                originalImageUrl = it.originalImageUrl,
                width = it.width.toInt(),
                height = it.height.toInt(),
                sourceUrl = it.sourceUrl,
                pinterestUrl = it.pinterestUrl,
                collectionId = it.collectionId,
                notes = it.notes,
                tags = it.tags,
                savedAt = it.savedAt,
                syncedToRemote = it.syncedToRemote != 0L,
                remoteBoardId = it.remoteBoardId,
            )
        }
        val payload = BookmarkBackupPayload(
            version = 1,
            exportedAtEpochMs = clockMs(),
            collections = collections,
            bookmarks = bookmarks,
        )
        json.encodeToString(payload)
    }

    suspend fun importFromJson(
        rawJson: String,
        mode: ImportMode = ImportMode.MERGE,
    ): Result<ImportSummary> = withContext(Dispatchers.IO) {
        val payload = try {
            json.decodeFromString<BookmarkBackupPayload>(rawJson)
        } catch (e: Exception) {
            return@withContext Result.failure(IllegalArgumentException("File JSON non valido: ${e.message}"))
        }

        var collectionsImported = 0
        var bookmarksImported = 0
        var bookmarksSkipped = 0

        queries.transaction {
            if (mode == ImportMode.OVERWRITE) {
                queries.selectSavedBookmarkIds().executeAsList().forEach { id ->
                    queries.deleteBookmarkById(id)
                }
                queries.selectAllCollections().executeAsList()
                    .filter { it.id != PinCollection.DEFAULT_ID }
                    .forEach { col -> queries.deleteCollectionById(col.id) }
            }

            // Mappa ID collezione nel backup -> ID collezione effettivo nel DB locale
            val existingCollections = queries.selectAllCollections().executeAsList().toMutableList()
            val backupIdToLocalId = mutableMapOf<String, String>()
            backupIdToLocalId[PinCollection.DEFAULT_ID] = PinCollection.DEFAULT_ID

            payload.collections.forEach { col ->
                if (col.id == PinCollection.DEFAULT_ID || col.name.equals(PinCollection.DEFAULT_NAME, ignoreCase = true)) {
                    backupIdToLocalId[col.id] = PinCollection.DEFAULT_ID
                } else {
                    val match = existingCollections.firstOrNull { it.name.equals(col.name.trim(), ignoreCase = true) }
                    if (match != null) {
                        backupIdToLocalId[col.id] = match.id
                    } else {
                        val candidateId = if (existingCollections.none { it.id == col.id }) {
                            col.id
                        } else {
                            UUID.randomUUID().toString()
                        }
                        val cleanName = col.name.trim().ifEmpty { "Collezione" }
                        queries.insertCollection(candidateId, cleanName, col.createdAt)
                        val inserted = dev.pierf.pinlite.data.local.PinCollection(candidateId, cleanName, col.createdAt)
                        existingCollections += inserted
                        backupIdToLocalId[col.id] = candidateId
                        collectionsImported++
                    }
                }
            }

            val existingIds = queries.selectSavedBookmarkIds().executeAsList().toMutableSet()

            payload.bookmarks.forEach { item ->
                if (mode == ImportMode.MERGE && existingIds.contains(item.id)) {
                    bookmarksSkipped++
                } else {
                    val targetColId = backupIdToLocalId[item.collectionId] ?: PinCollection.DEFAULT_ID
                    queries.upsertBookmark(
                        id = item.id,
                        title = item.title,
                        thumbnailUrl = item.thumbnailUrl,
                        originalImageUrl = item.originalImageUrl,
                        width = item.width.toLong().coerceAtLeast(1L),
                        height = item.height.toLong().coerceAtLeast(1L),
                        sourceUrl = item.sourceUrl,
                        pinterestUrl = item.pinterestUrl,
                        collectionId = targetColId,
                        notes = item.notes,
                        tags = item.tags,
                        savedAt = item.savedAt,
                        syncedToRemote = if (item.syncedToRemote) 1L else 0L,
                        remoteBoardId = item.remoteBoardId,
                    )
                    existingIds += item.id
                    bookmarksImported++
                }
            }

            queries.clearBookmarkFts()
            queries.rebuildBookmarkFts()
        }

        Result.success(
            ImportSummary(
                collectionsImported = collectionsImported,
                bookmarksImported = bookmarksImported,
                bookmarksSkipped = bookmarksSkipped,
            ),
        )
    }

    private fun mapToDomainPin(
        id: String,
        title: String,
        thumbnailUrl: String,
        originalImageUrl: String,
        width: Long,
        height: Long,
        sourceUrl: String?,
        pinterestUrl: String?,
        collectionId: String,
        collectionName: String,
        notes: String,
        tags: String,
        savedAt: Long,
    ): Pin {
        return Pin(
            id = id,
            title = title,
            thumbnailUrl = thumbnailUrl,
            originalImageUrl = originalImageUrl,
            width = width.toInt(),
            height = height.toInt(),
            sourceUrl = sourceUrl,
            pinterestUrl = pinterestUrl,
            isSaved = true,
            collectionId = collectionId,
            collectionName = collectionName,
            notes = notes,
            tags = tags,
            savedAt = savedAt,
        )
    }
}
