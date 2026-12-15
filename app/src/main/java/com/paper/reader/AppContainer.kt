package com.paper.reader

import com.paper.reader.reader.comic.edgeProfiles
import com.paper.reader.reader.comic.checkSlicedStrip
import android.graphics.BitmapFactory
import android.content.Context
import com.paper.reader.core.covers.OkHttpCoverHttp
import com.paper.reader.core.covers.OnlineCoverLookup
import com.paper.reader.core.covers.OnlineCoverService
import com.paper.reader.core.covers.OnlineCoverStore
import com.paper.reader.core.covers.OnlineCoverTarget
import com.paper.reader.core.covers.OnlineCoverWorker
import com.paper.reader.core.covers.OnlineCoverTargets
import com.paper.reader.core.convert.ConversionRepository
import com.paper.reader.core.database.PaperDatabase
import com.paper.reader.core.database.toDomain
import com.paper.reader.core.domain.CatalogRepository
import com.paper.reader.core.domain.DownloadRepository
import com.paper.reader.core.domain.DownloadWorker
import com.paper.reader.core.covers.SpineArtStore
import com.paper.reader.core.domain.LibraryFolderMover
import com.paper.reader.core.domain.LibraryRepository
import com.paper.reader.core.domain.ReadingPrefetcher
import com.paper.reader.core.domain.ReaderProgressRepository
import com.paper.reader.core.domain.TitleMetadataRepository
import com.paper.reader.core.network.MediaServerClient
import com.paper.reader.core.network.NetworkMonitor
import com.paper.reader.core.settings.AndroidKeystoreTokenStore
import com.paper.reader.core.settings.PreferencesStore
import com.paper.reader.core.settings.TokenStore
import com.paper.reader.core.sources.ExternalSourceManager
import com.paper.reader.core.storage.BookStorage
import com.paper.reader.core.storage.CoverRepository
import com.paper.reader.core.storage.ReaderSnapshotStore
import com.paper.reader.core.storage.StoragePaths
import com.paper.reader.core.storage.StreamedBookDiskCache
import com.paper.reader.reader.comic.PageEnhancer
import com.paper.reader.reader.epub.EpubPreloader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Application-scoped dependency container (02-architecture-and-data.md §1).
 * Keeps storage, repositories, networking, and progress ownership separated and testable.
 */
@OptIn(FlowPreview::class)
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val uiCachePrefs = appContext.getSharedPreferences("paper_ui_cache", Context.MODE_PRIVATE)
    private val initialFullColor = uiCachePrefs.getBoolean("fullColorCovers", false)

    val storagePaths = StoragePaths(appContext)
    val database = PaperDatabase.create(appContext)
    val preferencesStore = PreferencesStore.create(appContext)
    val tokenStore: TokenStore = AndroidKeystoreTokenStore(appContext)
    val networkMonitor = NetworkMonitor(appContext)

    val bookStorage = BookStorage(appContext, storagePaths)

    val serverClient = MediaServerClient(
        baseUrlProvider = { preferencesStore.getConfiguredServerUrl() },
        tokenStore = tokenStore,
        pageCacheDir = storagePaths.serverPagesCacheDir
    )

    /** Servers the user added besides Paper's own (Komga, Kavita, Jellyfin, Plex…). */
    val sourceManager = ExternalSourceManager(
        preferencesStore = preferencesStore,
        tokenStore = tokenStore,
        refDao = database.sourceItemRefDao(),
        transport = serverClient.sourceTransport(),
        scope = appScope
    ).also { serverClient.externalSources = it }

    val streamedBookCache = StreamedBookDiskCache(
        cacheDir = storagePaths.streamedBooksCacheDir,
        serverClient = serverClient
    )

    val onlineCoverStore = OnlineCoverStore(storagePaths.onlineCoversDir)
    val readerSnapshots = ReaderSnapshotStore(storagePaths.readerSnapshotsDir)

    val coverRepository: CoverRepository
    val onlineCovers: OnlineCoverService

    private val _onlineCoverTargets = MutableStateFlow<List<OnlineCoverTarget>?>(null)

    /** The library's titles as cover lookup targets; null until the library has been read once. */
    val onlineCoverTargetsFlow: StateFlow<List<OnlineCoverTarget>?> = _onlineCoverTargets.asStateFlow()
    val libraryRepository: LibraryRepository
    /** Moves books into the shared Paper folder and keeps them in their series folders. */
    val libraryFolderMover: LibraryFolderMover
    /** On-device book conversion (PDF → EPUB). */
    val conversionRepository: ConversionRepository
    val progressRepository = ReaderProgressRepository(
        chapterDao = database.chapterDao(),
        serverItemDao = database.serverItemDao(),
        scope = appScope
    )

    val titleMetadataRepository = TitleMetadataRepository(database.titleMetadataDao(), appScope)

    /** What was read each day (plus hidden Yearly Recap hourly, session, timing & focus telemetry). */
    val readingLog = com.paper.reader.core.domain.ReadingLogRepository(
        dao = database.readingLogDao(),
        scope = appScope,
        hourlyDao = database.readingHourlyDao(),
        sessionDao = database.readingSessionDao(),
        chapterTimingDao = database.readingChapterTimingDao(),
        undisturbedSessionDao = database.readingUndisturbedSessionDao(),
        recordDao = database.readingRecordDao()
    )

    /** EPUB highlights & notes, also recording hidden annotation counts into [readingLog]. */
    val epubHighlights = com.paper.reader.core.domain.EpubHighlightRepository(
        dao = database.epubHighlightDao(),
        readingLog = readingLog,
        scope = appScope
    )

    /** Page-level bookmarks for books and manga chapters. */
    val pageBookmarks = com.paper.reader.core.domain.PageBookmarkRepository(
        dao = database.pageBookmarkDao(),
        scope = appScope
    )

    /** User-flagged non-chapter pages (hidden while reading & exportable to Excel .xlsx). */
    val flaggedPages = com.paper.reader.core.domain.FlaggedPageRepository(
        dao = database.flaggedPageDao(),
        scope = appScope
    )

    val catalogRepository: CatalogRepository
    val downloadRepository: DownloadRepository
    /** Readies the chapter a pulled-out book will open (see [ReadingPrefetcher]). */
    val readingPrefetcher: ReadingPrefetcher

    init {
        lateinit var catRepo: CatalogRepository
        lateinit var dlRepo: DownloadRepository

        coverRepository = CoverRepository(
            paths = storagePaths,
            bookStorage = bookStorage,
            chapterLookup = { id -> database.chapterDao().getById(id)?.toDomain() },
            serverClient = serverClient,
            serverReachableProvider = { catRepo.serverReachable.value },
            onServerError = { err -> catRepo.reportServerError(err) },
            initialFullColor = initialFullColor,
            onlineCovers = onlineCoverStore,
            spineArt = SpineArtStore(java.io.File(storagePaths.coversDir, "spine-art"))
        )

        onlineCovers = OnlineCoverService(
            store = onlineCoverStore,
            lookup = OnlineCoverLookup(OkHttpCoverHttp()),
            coverRepository = coverRepository,
            scope = appScope,
            networkAvailable = { networkMonitor.hasActiveNetwork() }
        )

        libraryFolderMover = LibraryFolderMover(database, bookStorage, appScope)
        libraryRepository = LibraryRepository(
            database = database,
            bookStorage = bookStorage,
            coverRepository = coverRepository,
            scope = appScope,
            onFolderLayoutChanged = { libraryFolderMover.launchOrganize() }
        )
        conversionRepository = ConversionRepository(appContext, libraryRepository, bookStorage)

        catRepo = CatalogRepository(
            database = database,
            serverClient = serverClient,
            preferencesStore = preferencesStore,
            tokenStore = tokenStore,
            paths = storagePaths,
            bookStorage = bookStorage,
            coverRepository = coverRepository,
            networkAvailabilityProvider = { networkMonitor.hasActiveNetwork() },
            downloadRepositoryProvider = { dlRepo },
            sources = sourceManager,
            scope = appScope
        )
        catalogRepository = catRepo

        dlRepo = DownloadRepository(
            database = database,
            serverClient = serverClient,
            preferencesStore = preferencesStore,
            paths = storagePaths,
            bookStorage = bookStorage,
            coverRepository = coverRepository,
            scope = appScope,
            onServerError = { err -> catRepo.reportServerError(err) }
        ).apply {
            backgroundSeriesDownloader = { seriesId -> DownloadWorker.enqueueSeries(appContext, seriesId) }
            cancelBackgroundSeriesDownload = { seriesId -> DownloadWorker.cancelSeries(appContext, seriesId) }
            networkAvailable = { networkMonitor.hasActiveNetwork() }
        }
        downloadRepository = dlRepo

        readingPrefetcher = ReadingPrefetcher(
            serverClient = serverClient,
            streamedBookCache = streamedBookCache,
            bookStorage = bookStorage,
            networkAvailable = { networkMonitor.hasActiveNetwork() && catRepo.serverReachable.value },
            scope = appScope,
            preloadBook = { file, chapter -> EpubPreloader.preload(file, chapter) }
        )

        // Immediately preload stored spines for the last-known color mode before DataStore emits.
        appScope.launch {
            coverRepository.warmSpines()
        }

        appScope.launch {
            preferencesStore.enhancePagesFlow.collect { PageEnhancer.enabled = it }
        }
        appScope.launch {
            preferencesStore.fullColorCoversFlow.collect { fullColor ->
                uiCachePrefs.edit().putBoolean("fullColorCovers", fullColor).apply()
                if (coverRepository.fullColor.value != fullColor) {
                    coverRepository.setFullColor(fullColor)
                    coverRepository.warmSpines()
                }
            }
        }

        // Learn which comic series are long strips (manhwa/manhua) once the catalog has settled.
        appScope.launch {
            combine(libraryRepository.serverItemsFlow, catalogRepository.serverReachable) { items, reachable ->
                items to reachable
            }
                .debounce(4_000L)
                .collectLatest { (items, reachable) ->
                    if (reachable && items.isNotEmpty()) {
                        titleMetadataRepository.probeComicLayouts(
                            serverItems = items,
                            fetchManifest = { item -> serverClient.fetchManifest(item.id, item.library) },
                            // Small renditions are plenty to compare page edges.
                            checkSlices = { item, pageCount ->
                                checkSlicedStrip(pageCount, pageCount / 2) { index ->
                                    val bytes = serverClient.fetchStreamedPage(item.id, index, SLICE_CHECK_WIDTH_PX, item.library)
                                    val page = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@checkSlicedStrip null
                                    try {
                                        page.edgeProfiles()
                                    } finally {
                                        page.recycle()
                                    }
                                }
                            }
                        )
                    }
                }
        }

        appScope.launch {
            libraryRepository.chaptersFlow.collect { coverRepository.setChapterRemoteLinks(it) }
        }

        appScope.launch {
            preferencesStore.onlineCoversFlow.distinctUntilChanged().collect { enabled ->
                if (enabled) OnlineCoverWorker.scheduleDaily(appContext) else OnlineCoverWorker.cancelAll(appContext)
            }
        }

        // Look up real covers for titles that don't have one from the internet yet.
        appScope.launch {
            combine(
                libraryRepository.seriesFlow,
                libraryRepository.chaptersFlow,
                libraryRepository.serverItemsFlow,
                titleMetadataRepository.metadataFlow,
                preferencesStore.onlineCoversFlow
            ) { series, chapters, items, metadata, enabled -> CoverInputs(series, chapters, items, metadata, enabled) }
                .debounce(8_000L)
                .map { inputs ->
                    if (!inputs.enabled) emptyList()
                    else OnlineCoverTargets.build(inputs.series, inputs.chapters, inputs.items, inputs.metadata)
                }
                // Reading progress changes chapters constantly; only new or renamed titles matter.
                .distinctUntilChanged()
                .collect { targets ->
                    _onlineCoverTargets.value = targets
                    // WorkManager waits for a network and keeps going after the app is closed.
                    if (onlineCovers.hasPending(targets)) OnlineCoverWorker.enqueue(appContext)
                }
        }

        // React immediately to network drops and recoveries.
        networkMonitor.register(
            onAvailable = {
                appScope.launch { catalogRepository.recheckReachabilityOnForeground() }
            },
            onLost = {
                catalogRepository.markOffline()
            }
        )
    }
}

private data class CoverInputs(
    val series: List<com.paper.reader.core.model.SeriesModel>,
    val chapters: List<com.paper.reader.core.model.ChapterModel>,
    val items: List<com.paper.reader.core.model.ServerItemModel>,
    val metadata: Map<String, com.paper.reader.core.model.TitleMetadataModel>,
    val enabled: Boolean
)

private const val SLICE_CHECK_WIDTH_PX = 360
