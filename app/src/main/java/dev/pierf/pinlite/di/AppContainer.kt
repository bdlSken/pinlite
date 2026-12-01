package dev.pierf.pinlite.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import dev.pierf.pinlite.data.auth.KeystoreCrypto
import dev.pierf.pinlite.data.auth.PersistentCookieJar
import dev.pierf.pinlite.data.auth.SessionManager
import dev.pierf.pinlite.data.auth.StringCipher
import dev.pierf.pinlite.data.local.DatabaseDriverFactory
import dev.pierf.pinlite.data.local.ImageSaver
import dev.pierf.pinlite.data.local.PinLiteDatabase
import dev.pierf.pinlite.data.local.PreferencesManager
import dev.pierf.pinlite.data.remote.PinterestApiClient
import dev.pierf.pinlite.data.remote.PinterestParser
import dev.pierf.pinlite.data.repository.BookmarkRepository
import dev.pierf.pinlite.data.repository.SearchRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okio.Path.Companion.toOkioPath
import java.io.File
import java.util.concurrent.TimeUnit

class AppContainer(context: Context) {

    private val appContext = context.applicationContext
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
    }

    private val sessionDataStore: DataStore<Preferences> by lazy {
        PreferenceDataStoreFactory.create(
            scope = applicationScope,
            produceFile = { File(appContext.filesDir, "datastore/pinlite_session.preferences_pb") },
        )
    }

    private val prefsDataStore: DataStore<Preferences> by lazy {
        PreferenceDataStoreFactory.create(
            scope = applicationScope,
            produceFile = { File(appContext.filesDir, "datastore/pinlite_prefs.preferences_pb") },
        )
    }

    private val stringCipher: StringCipher by lazy {
        KeystoreCrypto()
    }

    val sessionManager: SessionManager by lazy {
        SessionManager(
            dataStore = sessionDataStore,
            cipher = stringCipher,
            json = json,
            scope = applicationScope,
        )
    }

    val preferencesManager: PreferencesManager by lazy {
        PreferencesManager(prefsDataStore)
    }

    val persistentCookieJar: PersistentCookieJar by lazy {
        PersistentCookieJar(
            sessionManager = sessionManager,
            scope = applicationScope,
        )
    }

    val database: PinLiteDatabase by lazy {
        PinLiteDatabase(DatabaseDriverFactory(appContext).createDriver())
    }

    val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .cookieJar(persistentCookieJar)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    val pinterestParser: PinterestParser by lazy {
        PinterestParser(json)
    }

    val pinterestApiClient: PinterestApiClient by lazy {
        PinterestApiClient(
            okHttpClient = okHttpClient,
            cookieJar = persistentCookieJar,
            parser = pinterestParser,
            json = json,
        )
    }

    val searchRepository: SearchRepository by lazy {
        SearchRepository(
            apiClient = pinterestApiClient,
            database = database,
        )
    }

    val bookmarkRepository: BookmarkRepository by lazy {
        BookmarkRepository(
            database = database,
            json = json,
        )
    }

    val imageSaver: ImageSaver by lazy {
        ImageSaver(
            context = appContext,
            okHttpClient = okHttpClient,
        )
    }

    val imageLoader: ImageLoader by lazy {
        ImageLoader.Builder(appContext)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { okHttpClient }))
            }
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizePercent(appContext, 0.25)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(appContext.cacheDir.resolve(IMAGE_CACHE_DIR).toOkioPath())
                    .maxSizeBytes(MAX_IMAGE_DISK_CACHE_BYTES)
                    .build()
            }
            .build()
    }

    fun getImageCacheSizeBytes(): Long {
        return imageLoader.diskCache?.size ?: 0L
    }

    suspend fun clearImageCache() {
        withContext(Dispatchers.IO) {
            imageLoader.memoryCache?.clear()
            imageLoader.diskCache?.clear()
        }
    }

    private companion object {
        const val IMAGE_CACHE_DIR = "image_cache"
        const val MAX_IMAGE_DISK_CACHE_BYTES = 200L * 1024L * 1024L
    }
}
