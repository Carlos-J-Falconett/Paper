package com.paper.reader.feature.settings

import androidx.compose.foundation.layout.width
import com.paper.reader.core.ui.PaperBusyStatus
import com.paper.reader.core.ui.PaperBusyBook
import android.net.Uri
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paper.reader.AppContainer
import com.paper.reader.BuildConfig
import com.paper.reader.core.model.BookPaging
import com.paper.reader.core.model.LineSpacingPreset
import com.paper.reader.core.model.NightLightMode
import com.paper.reader.core.model.NightLightSchedule
import com.paper.reader.core.model.PageFit
import com.paper.reader.core.model.PageMarginPreset
import com.paper.reader.core.model.PageTurnInput
import com.paper.reader.core.model.PdfFitMode
import com.paper.reader.core.model.ReaderFontFamily
import com.paper.reader.core.model.ReaderSettings
import com.paper.reader.core.model.ReaderTextAlign
import com.paper.reader.core.model.formatByteSize
import com.paper.reader.core.network.ConnectionTestResult
import com.paper.reader.core.settings.PreferencesStore
import com.paper.reader.core.settings.SavedServerConnection
import com.paper.reader.core.storage.CoverCacheStats
import com.paper.reader.core.storage.StoragePaths
import com.paper.reader.core.domain.BookshelfColorPreset
import com.paper.reader.core.domain.BookshelfConfig
import com.paper.reader.core.domain.ShelfSortMode
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperFonts
import com.paper.reader.core.ui.PaperHairlineDivider
import com.paper.reader.core.ui.PaperSegmentedControl
import com.paper.reader.core.ui.PaperThemes
import com.paper.reader.core.ui.SettingIcons
import com.paper.reader.feature.shelf.BookshelfEditorDialog
import com.paper.reader.feature.shelf.BookshelfManagerContent
import com.paper.reader.feature.shelf.BookshelfStore
import com.paper.reader.feature.shelf.BookshelfStylePicker
import com.paper.reader.feature.shelf.LibraryLayout
import com.paper.reader.feature.shelf.LibraryLayoutPreference
import com.paper.reader.feature.shelf.PaperFilterChip
import com.paper.reader.feature.shelf.ShelfDividerStore
import com.paper.reader.feature.shelf.bookshelfStyle
import com.paper.reader.feature.shelf.rememberPaperFolderAccess
import com.paper.reader.feature.shelf.suggestNewBookcaseDraft
import com.paper.reader.reader.common.ComicDisplayControls
import com.paper.reader.reader.common.NightLightSettingControl
import com.paper.reader.reader.common.PageTurnSettingControls
import com.paper.reader.reader.common.ThemeSettingControl
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Clean, scannable Settings screen organized into four logical groups with live summary lines
 * and expandable sections so every preference is easy to find without endless scrolling.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    container: AppContainer,
    onOpenServerBrowser: () -> Unit,
    onOpenManageDownloads: () -> Unit,
    onOpenFlaggedItems: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val readerSettings by container.preferencesStore.readerSettingsFlow.collectAsState(initial = ReaderSettings())
    val themeId by container.preferencesStore.appThemeFlow.collectAsState(initial = PaperThemes.SYSTEM_ID)
    val fullColorCovers by container.preferencesStore.fullColorCoversFlow.collectAsState(initial = false)
    val onlineCovers by container.preferencesStore.onlineCoversFlow.collectAsState(initial = true)
    val outerScreenCover by container.preferencesStore.outerScreenCoverFlow.collectAsState(initial = false)
    val enhancePages by container.preferencesStore.enhancePagesFlow.collectAsState(initial = true)
    val comicDisplay by container.preferencesStore.comicDisplayFlow.collectAsState(initial = null)
    val libraryLayout by LibraryLayoutPreference.flow(context).collectAsState()
    val shelfSettings by BookshelfStore.flow(context).collectAsState()
    val shelfDividers by ShelfDividerStore.flow(context).collectAsState()
    val primaryBookcase = shelfSettings.primary
    val bookshelfStyle = primaryBookcase.bookshelfStyle
    val coverLookup by container.onlineCovers.state.collectAsState()

    val storedUrl by container.preferencesStore.mediaServerUrlFlow.collectAsState(
        initial = PreferencesStore.DEFAULT_MEDIA_SERVER_URL
    )
    val storedPublicToken by container.tokenStore.publicTokenFlow.collectAsState()
    val allChapters by container.libraryRepository.chaptersFlow.collectAsState()
    val allServerItems by container.libraryRepository.serverItemsFlow.collectAsState()
    val flaggedItems by container.libraryRepository.flaggedServerItemsFlow.collectAsState()
    val flaggedPages by container.flaggedPages.observeAll().collectAsState(initial = emptyList())
    val extraAccounts by container.sourceManager.accounts.collectAsState()
    val isSyncing by container.catalogRepository.isSyncing.collectAsState()
    val serverReachable by container.catalogRepository.serverReachable.collectAsState()
    val lastSyncError by container.catalogRepository.lastSyncError.collectAsState()
    val coverPrecacheState by container.coverRepository.precacheState.collectAsState()
    val coverRevision by container.coverRepository.revision.collectAsState()
    var coverCacheStats by remember { mutableStateOf(CoverCacheStats()) }

    LaunchedEffect(coverPrecacheState.isRunning, coverPrecacheState.cachedCount, coverRevision) {
        coverCacheStats = container.coverRepository.cachedCoverStats()
    }

    // Expandable panel states (collapsed by default so the entire screen is immediately scannable).
    var expandShelfStyle by rememberSaveable { mutableStateOf(false) }
    var expandMultiShelves by rememberSaveable { mutableStateOf(false) }
    var editingBookcase by remember { mutableStateOf<BookshelfConfig?>(null) }
    var creatingBookcase by remember { mutableStateOf<BookshelfConfig?>(null) }
    var expandCovers by rememberSaveable { mutableStateOf(false) }
    var expandPageTurn by rememberSaveable { mutableStateOf(false) }
    var expandBooksPdf by rememberSaveable { mutableStateOf(false) }
    var expandComics by rememberSaveable { mutableStateOf(false) }
    var expandComfort by rememberSaveable { mutableStateOf(false) }
    var expandPaperServer by rememberSaveable { mutableStateOf(false) }
    var expandMoreServers by rememberSaveable { mutableStateOf(false) }

    var urlInput by remember { mutableStateOf(storedUrl) }
    var lastWrittenUrl by remember { mutableStateOf<String?>(null) }
    var tokenInput by remember { mutableStateOf(storedPublicToken) }
    var lastWrittenToken by remember { mutableStateOf<String?>(null) }
    var showToken by remember { mutableStateOf(false) }
    var isTesting by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<ConnectionTestResult?>(null) }
    var backupStatus by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    LaunchedEffect(storedUrl) {
        if (storedUrl != lastWrittenUrl && urlInput != storedUrl) urlInput = storedUrl
    }
    LaunchedEffect(storedPublicToken) {
        if (storedPublicToken != lastWrittenToken && tokenInput != storedPublicToken) tokenInput = storedPublicToken
    }

    val saveConfigLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri != null) {
            val payload = SavedServerConnection(
                serverUrl = container.preferencesStore.normalizeBaseUrl(urlInput),
                token = tokenInput.trim()
            ).toJson()
            val ok = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(payload.toByteArray(Charsets.UTF_8))
                } ?: error("Could not open destination file.")
            }
            backupStatus = if (ok.isSuccess) {
                true to "Saved server URL & token backup."
            } else {
                false to (ok.exceptionOrNull()?.message ?: "Failed to save backup file.")
            }
        }
    }

    val restoreConfigLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val loaded = runCatching {
                val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    ?: error("Could not read selected file.")
                SavedServerConnection.fromJson(raw)
            }
            loaded.onSuccess { saved ->
                val cleanUrl = saved.serverUrl.trim()
                val cleanToken = saved.token.trim()
                urlInput = cleanUrl
                lastWrittenUrl = cleanUrl
                tokenInput = cleanToken
                lastWrittenToken = cleanToken
                container.tokenStore.setPublicToken(cleanToken)
                container.appScope.launch {
                    container.preferencesStore.setMediaServerUrl(cleanUrl)
                    if (cleanToken.isNotBlank()) container.catalogRepository.syncCatalog()
                }
                backupStatus = true to "Restored server URL & token."
            }.onFailure { err ->
                backupStatus = false to "Invalid config file: ${err.message ?: "could not parse"}"
            }
        }
    }

    val downloadedServerChapters = remember(allChapters) { allChapters.filter { it.isServerDownload } }
    val totalDownloadBytes = remember(downloadedServerChapters) {
        downloadedServerChapters.sumOf { container.bookStorage.fileSizeBytes(it) }
    }
    val publicCatalogCount = remember(allServerItems) { allServerItems.count { !it.deleted } }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(PaperColors.ReadingPage)
            .verticalScroll(rememberScrollState())
    ) {
        Text(
            text = "Settings",
            fontFamily = PaperFonts.Literary,
            fontWeight = FontWeight.SemiBold,
            fontSize = 30.sp,
            color = PaperColors.Ink,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 12.dp)
        )
        PaperHairlineDivider(thickness = 1.5.dp)

        // =====================================================================
        // 1. APPEARANCE & LIBRARY
        // =====================================================================
        SettingsSectionHeader("APPEARANCE & LIBRARY")
        SettingsCard {
            ThemeSettingControl(
                themeId = themeId,
                store = container.preferencesStore,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            )
            PaperHairlineDivider(color = PaperColors.SegmentBackground)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Library Layout",
                    fontFamily = PaperFonts.Literary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    color = PaperColors.Ink
                )
                PaperSegmentedControl(
                    options = LibraryLayout.entries,
                    selected = libraryLayout,
                    labelOf = { it.displayName },
                    onSelect = { LibraryLayoutPreference.set(context, it) },
                    icon = { l, tint -> SettingIcons.libraryLayout(l == LibraryLayout.COVERS, tint) }
                )
            }
            PaperHairlineDivider(color = PaperColors.SegmentBackground)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Library Sort",
                    fontFamily = PaperFonts.Literary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    color = PaperColors.Ink
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ShelfSortMode.entries.forEach { mode ->
                        PaperFilterChip(
                            label = mode.displayName,
                            selected = primaryBookcase.sortMode == mode,
                            onClick = { BookshelfStore.setPrimarySort(context, mode) }
                        )
                    }
                }
                if (shelfSettings.bookcases.size > 1) {
                    Text(
                        text = "Applies to ${primaryBookcase.name}; each shelf can also set its own sort below.",
                        fontFamily = PaperFonts.UiSans,
                        fontSize = 11.sp,
                        color = PaperColors.QuietText
                    )
                }
            }
            PaperHairlineDivider(color = PaperColors.SegmentBackground)
            val primaryColorPreset = BookshelfColorPreset.fromArgb(primaryBookcase.customColorArgb)
            val shelfStyleSummary = buildList {
                add(bookshelfStyle.displayName)
                if (primaryColorPreset != BookshelfColorPreset.DEFAULT) add(primaryColorPreset.displayName)
                if (libraryLayout != LibraryLayout.SHELF) add("Bookshelf layout")
            }.joinToString(" · ")
            SettingsExpandableRow(
                title = "Bookshelf Style & Color",
                summary = shelfStyleSummary,
                expanded = expandShelfStyle,
                onToggle = { expandShelfStyle = !expandShelfStyle }
            ) {
                BookshelfStylePicker(
                    selected = bookshelfStyle,
                    onSelect = { BookshelfStore.setStyleFor(context, primaryBookcase.id, it) },
                    customColorArgb = primaryBookcase.customColorArgb,
                    onSelectColor = { BookshelfStore.setColorFor(context, primaryBookcase.id, it) }
                )
            }
            PaperHairlineDivider(color = PaperColors.SegmentBackground)
            val multiShelfSummary = buildList {
                val n = shelfSettings.bookcases.size
                add("$n ${if (n == 1) "bookshelf" else "bookshelves"}")
                if (n > 1) {
                    add(if (shelfSettings.sideBySideOnWide) "Side-by-side on large screens" else "One at a time")
                }
            }.joinToString(" · ")
            SettingsExpandableRow(
                title = "Multiple Bookshelves",
                summary = multiShelfSummary,
                expanded = expandMultiShelves,
                onToggle = { expandMultiShelves = !expandMultiShelves }
            ) {
                BookshelfManagerContent(
                    settings = shelfSettings,
                    dividers = shelfDividers,
                    onToggleSideBySide = { BookshelfStore.setSideBySideOnWide(context, it) },
                    onEditBookcase = { editingBookcase = it },
                    onMoveBookcase = { id, delta -> BookshelfStore.moveBookcase(context, id, delta) },
                    onAddBookcase = { creatingBookcase = suggestNewBookcaseDraft(shelfSettings.bookcases) }
                )
            }
            PaperHairlineDivider(color = PaperColors.SegmentBackground)
            SettingsSwitchRow(
                title = "Full-Color Covers",
                subtitle = "Original cover colors instead of Paper's e-ink print look",
                checked = fullColorCovers,
                onCheckedChange = { enabled ->
                    scope.launch { container.preferencesStore.setFullColorCovers(enabled) }
                },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
            )
            PaperHairlineDivider(color = PaperColors.SegmentBackground)
            val coversSummary = buildList {
                add(if (onlineCovers) "Online covers on" else "Online covers off")
                if (onlineCovers && coverLookup.foundCount > 0) add("${coverLookup.foundCount} found")
                if (outerScreenCover) add("Outer screen on")
            }.joinToString(" · ")
            SettingsExpandableRow(
                title = "Covers & Outer Screen",
                summary = coversSummary,
                expanded = expandCovers,
                onToggle = { expandCovers = !expandCovers }
            ) {
                CoverSettingsSection(container, embedded = true)
            }
        }

        // =====================================================================
        // 2. READING
        // =====================================================================
        SettingsSectionHeader("READING")
        SettingsCard {
            val pageTurnSummary = buildList {
                when {
                    readerSettings.bookPaging == BookPaging.SCROLL -> add("Scroll")
                    readerSettings.pageTurnInput == PageTurnInput.TAP -> add("Tap")
                    else -> add("Swipe · ${readerSettings.pageFlipStyle.displayName}")
                }
                if (readerSettings.showTurnArrows) add("Arrows")
            }.joinToString(" · ")
            SettingsExpandableRow(
                title = "Page Turning",
                summary = pageTurnSummary,
                expanded = expandPageTurn,
                onToggle = { expandPageTurn = !expandPageTurn }
            ) {
                PageTurnSettingControls(
                    settings = readerSettings,
                    store = container.preferencesStore,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            PaperHairlineDivider(color = PaperColors.SegmentBackground)

            val booksSummary = buildList {
                add(readerSettings.fontFamily.displayName)
                add("${(readerSettings.textScale * 100f).roundToInt()}%")
                add(readerSettings.lineSpacing.displayName)
                add(readerSettings.pdfFitMode.displayName)
            }.joinToString(" · ")
            SettingsExpandableRow(
                title = "Books & PDF",
                summary = booksSummary,
                expanded = expandBooksPdf,
                onToggle = { expandBooksPdf = !expandBooksPdf }
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    SettingsOptionBlock("Typeface") {
                        PaperSegmentedControl(
                            options = ReaderFontFamily.entries,
                            selected = readerSettings.fontFamily,
                            labelOf = { it.displayName },
                            onSelect = { scope.launch { container.preferencesStore.setFontFamily(it) } },
                            icon = SettingIcons.typeface
                        )
                    }
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Text Size",
                                fontFamily = PaperFonts.Literary,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                                color = PaperColors.Ink
                            )
                            Text(
                                text = "${(readerSettings.textScale * 100f).roundToInt()}%",
                                fontFamily = PaperFonts.UiSans,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp,
                                color = PaperColors.Ink
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("A", fontFamily = PaperFonts.Literary, fontSize = 12.sp, color = PaperColors.QuietText)
                            Slider(
                                value = readerSettings.textScale,
                                onValueChange = { scope.launch { container.preferencesStore.setTextScale(it) } },
                                valueRange = ReaderSettings.MIN_TEXT_SCALE..ReaderSettings.MAX_TEXT_SCALE,
                                colors = SliderDefaults.colors(
                                    thumbColor = PaperColors.Ink,
                                    activeTrackColor = PaperColors.AccentTeal
                                ),
                                modifier = Modifier.weight(1f)
                            )
                            Text("A", fontFamily = PaperFonts.Literary, fontSize = 22.sp, color = PaperColors.Ink)
                        }
                    }
                    SettingsOptionBlock("Line Spacing") {
                        PaperSegmentedControl(
                            options = LineSpacingPreset.entries,
                            selected = readerSettings.lineSpacing,
                            labelOf = { it.displayName },
                            onSelect = { scope.launch { container.preferencesStore.setLineSpacing(it) } },
                            icon = SettingIcons.lineSpacing
                        )
                    }
                    SettingsOptionBlock("Page Margins") {
                        PaperSegmentedControl(
                            options = PageMarginPreset.entries,
                            selected = readerSettings.pageMargins,
                            labelOf = { it.displayName },
                            onSelect = { scope.launch { container.preferencesStore.setPageMargins(it) } },
                            icon = SettingIcons.margins
                        )
                    }
                    SettingsOptionBlock("Text Alignment") {
                        PaperSegmentedControl(
                            options = ReaderTextAlign.entries,
                            selected = readerSettings.textAlign,
                            labelOf = { it.displayName },
                            onSelect = { scope.launch { container.preferencesStore.setTextAlign(it) } },
                            icon = SettingIcons.textAlign
                        )
                    }
                    PaperHairlineDivider(color = PaperColors.SegmentBackground)
                    SettingsOptionBlock("PDF Scaling") {
                        PaperSegmentedControl(
                            options = PdfFitMode.entries,
                            selected = readerSettings.pdfFitMode,
                            labelOf = { it.displayName },
                            onSelect = { scope.launch { container.preferencesStore.setPdfFitMode(it) } },
                            icon = SettingIcons.pdfFit
                        )
                    }
                    SettingsSwitchRow(
                        title = "Dark Paper for PDFs",
                        subtitle = "Softly invert white PDF pages in Dark theme",
                        checked = readerSettings.pdfInvertInDark,
                        onCheckedChange = { scope.launch { container.preferencesStore.setPdfInvertInDark(it) } }
                    )
                }
            }

            PaperHairlineDivider(color = PaperColors.SegmentBackground)

            val globalComic = comicDisplay?.global
            val comicsSummary = buildList {
                add(
                    when (globalComic?.pageFit ?: PageFit.FIT) {
                        PageFit.FIT -> "Fit"
                        PageFit.STRETCH_80 -> "Stretch 80%"
                        PageFit.STRETCH -> "Stretch"
                        PageFit.FILL -> "Fill"
                    }
                )
                if (globalComic?.magnifyBubbles != false) add("Bubbles on")
                if (enhancePages) add("Enhance on")
            }.joinToString(" · ")
            SettingsExpandableRow(
                title = "Comics & Manga",
                summary = comicsSummary,
                expanded = expandComics,
                onToggle = { expandComics = !expandComics }
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    comicDisplay?.let { prefs ->
                        ComicDisplayControls(
                            prefs = prefs,
                            titleKey = null,
                            store = container.preferencesStore,
                            enhancePages = enhancePages,
                            showEnhance = true
                        )
                    }
                    Text(
                        text = "Reading direction and per-title overrides live in the reader's View Settings.",
                        fontFamily = PaperFonts.UiSans,
                        fontSize = 12.sp,
                        color = PaperColors.QuietText
                    )
                }
            }

            PaperHairlineDivider(color = PaperColors.SegmentBackground)

            val is24Hour = remember(context) { DateFormat.is24HourFormat(context) }
            val comfortSummary = buildList {
                add(if (readerSettings.keepScreenAwake) "Keep awake" else "Normal sleep")
                add(
                    when (readerSettings.nightLightMode) {
                        NightLightMode.ON -> "Night Light ${(readerSettings.nightLightStrength * 100f).roundToInt()}%"
                        NightLightMode.TIMER -> {
                            val start = NightLightSchedule.formatTime(readerSettings.nightLightStartMinutes, is24Hour)
                            val end = NightLightSchedule.formatTime(readerSettings.nightLightEndMinutes, is24Hour)
                            "Night Light $start–$end"
                        }
                        NightLightMode.OFF -> "Night Light off"
                    }
                )
            }.joinToString(" · ")
            SettingsExpandableRow(
                title = "Display & Comfort",
                summary = comfortSummary,
                expanded = expandComfort,
                onToggle = { expandComfort = !expandComfort }
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SettingsSwitchRow(
                        title = "Keep Screen Awake",
                        subtitle = "Prevent display sleep while reading",
                        checked = readerSettings.keepScreenAwake,
                        onCheckedChange = { scope.launch { container.preferencesStore.setKeepScreenAwake(it) } }
                    )
                    NightLightSettingControl(
                        settings = readerSettings,
                        store = container.preferencesStore
                    )
                }
            }
        }

        // =====================================================================
        // 3. SERVERS & SYNC
        // =====================================================================
        SettingsSectionHeader("SERVERS & SYNC")
        SettingsCard {
            val (serverSummary, serverSummaryColor) = when {
                isSyncing -> "Syncing catalog… ($publicCatalogCount cached)" to PaperColors.AccentTeal
                !lastSyncError.isNullOrBlank() -> "Sync error" to PaperColors.Rust
                storedPublicToken.isBlank() && publicCatalogCount == 0 -> "Not configured" to PaperColors.QuietText
                !serverReachable -> "Offline · $publicCatalogCount cached" to PaperColors.Rust
                else -> "Connected · $publicCatalogCount items" to PaperColors.AccentTeal
            }
            SettingsExpandableRow(
                title = "Paper Media Server",
                summary = serverSummary,
                summaryColor = serverSummaryColor,
                expanded = expandPaperServer,
                onToggle = { expandPaperServer = !expandPaperServer }
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = {
                            urlInput = it
                            lastWrittenUrl = it.trim()
                            container.appScope.launch { container.preferencesStore.setMediaServerUrl(it) }
                        },
                        label = { Text("Server URL") },
                        placeholder = { Text(PreferencesStore.DEFAULT_MEDIA_SERVER_URL.ifBlank { "https://your-server.example.ts.net" }, fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = tokenInput,
                        onValueChange = {
                            tokenInput = it
                            lastWrittenToken = it.trim()
                            container.tokenStore.setPublicToken(it)
                        },
                        label = { Text("Device Token") },
                        textStyle = TextStyle(fontFamily = PaperFonts.Monospace, fontSize = 13.sp),
                        singleLine = true,
                        visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showToken = !showToken }) {
                                Icon(
                                    imageVector = if (showToken) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showToken) "Hide token" else "Show token",
                                    tint = PaperColors.Ink
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                scope.launch {
                                    isTesting = true
                                    testResult = null
                                    val res = container.serverClient.testConnection()
                                    testResult = res
                                    isTesting = false
                                    if (res.connected) {
                                        container.catalogRepository.markReachable()
                                        container.appScope.launch { container.catalogRepository.syncCatalog() }
                                    }
                                }
                            },
                            enabled = !isTesting,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = PaperColors.Ink,
                                contentColor = PaperColors.CoverPaper
                            ),
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 46.dp)
                        ) {
                            Text(if (isTesting) "Testing…" else "Test Connection", fontFamily = PaperFonts.Literary, color = PaperColors.CoverPaper)
                        }
                        OutlinedButton(
                            onClick = onOpenServerBrowser,
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 46.dp)
                        ) {
                            Text("Browse Server", fontFamily = PaperFonts.Literary, color = PaperColors.Ink)
                        }
                    }
                    if (storedPublicToken.isNotBlank()) {
                        OutlinedButton(
                            onClick = {
                                container.appScope.launch { container.catalogRepository.syncCatalog(userInitiated = true) }
                            },
                            enabled = !isSyncing,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 44.dp)
                        ) {
                            if (isSyncing) {
                                PaperBusyBook()
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(
                                if (isSyncing) "Syncing Catalog…" else "Sync Catalog Now",
                                fontFamily = PaperFonts.Literary,
                                color = PaperColors.AccentTeal
                            )
                        }
                    }
                    if (storedPublicToken.isNotBlank() || publicCatalogCount > 0) {
                        val cacheLine = when {
                            coverPrecacheState.isRunning ->
                                "Caching covers (${coverPrecacheState.cachedCount} of ${coverPrecacheState.totalTargets})…"
                            else ->
                                "$publicCatalogCount items · ${coverCacheStats.cachedCoverCount} covers (${formatByteSize(coverCacheStats.totalBytes)})"
                        }
                        if (coverPrecacheState.isRunning) {
                            PaperBusyStatus(cacheLine)
                        } else {
                            Text(cacheLine, fontFamily = PaperFonts.UiSans, fontSize = 12.sp, color = PaperColors.QuietText)
                        }
                    }
                    testResult?.let { result ->
                        Text(
                            text = result.message,
                            fontFamily = PaperFonts.UiSans,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                            color = if (result.connected) PaperColors.AccentTeal else PaperColors.Rust
                        )
                    }
                    if (!lastSyncError.isNullOrBlank()) {
                        Text(
                            text = "Sync error: $lastSyncError",
                            fontFamily = PaperFonts.UiSans,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                            color = PaperColors.Rust
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { saveConfigLauncher.launch("paper-server-config.json") },
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 42.dp)
                        ) {
                            Text("Save Backup", fontFamily = PaperFonts.Literary, color = PaperColors.Ink)
                        }
                        OutlinedButton(
                            onClick = { restoreConfigLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 42.dp)
                        ) {
                            Text("Restore Backup", fontFamily = PaperFonts.Literary, color = PaperColors.Ink)
                        }
                    }
                    backupStatus?.let { (ok, msg) ->
                        Text(
                            text = msg,
                            fontFamily = PaperFonts.UiSans,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                            color = if (ok) PaperColors.AccentTeal else PaperColors.Rust
                        )
                    }
                }
            }

            PaperHairlineDivider(color = PaperColors.SegmentBackground)

            val moreServersSummary = if (extraAccounts.isEmpty()) {
                "None added"
            } else {
                val names = extraAccounts.sortedBy { it.name.lowercase() }.take(3).joinToString(", ") { it.name }
                if (extraAccounts.size > 3) "$names +${extraAccounts.size - 3}" else names
            }
            SettingsExpandableRow(
                title = "More Servers",
                summary = moreServersSummary,
                expanded = expandMoreServers,
                onToggle = { expandMoreServers = !expandMoreServers }
            ) {
                SourceAccountsSection(container, embedded = true)
            }
        }

        // =====================================================================
        // 4. STORAGE & REPORTS
        // =====================================================================
        SettingsSectionHeader("STORAGE & REPORTS")
        SettingsCard {
            val paperFolder = rememberPaperFolderAccess()
            SettingsNavRow(
                title = "Book Folder",
                subtitle = if (paperFolder.granted) {
                    "Internal storage › ${StoragePaths.SHARED_FOLDER_NAME}"
                } else {
                    "Private storage · Tap to allow Paper folder"
                },
                showChevron = !paperFolder.granted,
                onClick = if (!paperFolder.granted) ({ paperFolder.request() }) else null
            )
            PaperHairlineDivider(color = PaperColors.SegmentBackground)
            SettingsNavRow(
                title = "Manage Downloads",
                subtitle = "${downloadedServerChapters.size} downloaded · ${formatByteSize(totalDownloadBytes)}",
                showChevron = true,
                onClick = onOpenManageDownloads
            )
            PaperHairlineDivider(color = PaperColors.SegmentBackground)
            val totalFlaggedCount = flaggedPages.size + flaggedItems.size
            val flaggedSubtitle = when {
                totalFlaggedCount == 0 -> "No pages or chapters flagged · Export to Excel"
                flaggedPages.isNotEmpty() && flaggedItems.isNotEmpty() ->
                    "${flaggedPages.size} ${if (flaggedPages.size == 1) "page" else "pages"} · " +
                        "${flaggedItems.size} ${if (flaggedItems.size == 1) "chapter" else "chapters"} flagged"
                flaggedPages.isNotEmpty() ->
                    "${flaggedPages.size} ${if (flaggedPages.size == 1) "page" else "pages"} flagged · Export to Excel"
                else ->
                    "${flaggedItems.size} ${if (flaggedItems.size == 1) "chapter" else "chapters"} flagged · Export to Excel"
            }
            SettingsNavRow(
                title = "Flagged Pages & Chapters",
                subtitle = flaggedSubtitle,
                subtitleColor = if (totalFlaggedCount > 0) PaperColors.Rust else PaperColors.QuietText,
                showChevron = true,
                onClick = onOpenFlaggedItems
            )
        }

        // Compact About footer.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Paper",
                fontFamily = PaperFonts.Literary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                color = PaperColors.QuietText
            )
            Text(
                text = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                fontFamily = PaperFonts.Monospace,
                fontSize = 12.sp,
                color = PaperColors.QuietText
            )
        }
        Spacer(Modifier.height(12.dp))
    }

    editingBookcase?.let { target ->
        BookshelfEditorDialog(
            initial = target,
            isNew = false,
            canDelete = shelfSettings.bookcases.size > 1,
            onSave = { updated ->
                editingBookcase = null
                BookshelfStore.updateBookcase(context, updated)
            },
            onDelete = {
                editingBookcase = null
                BookshelfStore.removeBookcase(context, target.id)
            },
            onDismiss = { editingBookcase = null }
        )
    }
    creatingBookcase?.let { draft ->
        BookshelfEditorDialog(
            initial = draft,
            isNew = true,
            canDelete = false,
            onSave = { created ->
                creatingBookcase = null
                BookshelfStore.addBookcase(context, created)
            },
            onDismiss = { creatingBookcase = null }
        )
    }
}

@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .background(PaperColors.CoverPaper)
            .border(1.dp, PaperColors.Ink),
        content = content
    )
}

@Composable
private fun SettingsExpandableRow(
    title: String,
    summary: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    summaryColor: Color = PaperColors.QuietText,
    content: @Composable () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp)
                .clickable(onClick = onToggle)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier.weight(1f).padding(end = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = title,
                    fontFamily = PaperFonts.Literary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    color = PaperColors.Ink
                )
                Text(
                    text = summary,
                    fontFamily = PaperFonts.UiSans,
                    fontSize = 12.sp,
                    color = summaryColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = if (expanded) "Collapse $title" else "Expand $title",
                tint = PaperColors.Ink
            )
        }
        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(PaperColors.ReadingPage.copy(alpha = 0.45f))
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                content()
            }
        }
    }
}

@Composable
private fun SettingsNavRow(
    title: String,
    subtitle: String,
    showChevron: Boolean,
    onClick: (() -> Unit)?,
    subtitleColor: Color = PaperColors.QuietText
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 54.dp)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier.weight(1f).padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                fontFamily = PaperFonts.Literary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                color = PaperColors.Ink
            )
            Text(
                text = subtitle,
                fontFamily = PaperFonts.UiSans,
                fontSize = 12.sp,
                color = subtitleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (showChevron) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = "Open $title",
                tint = PaperColors.Ink
            )
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                fontFamily = PaperFonts.Literary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                color = PaperColors.Ink
            )
            Text(
                text = subtitle,
                fontFamily = PaperFonts.UiSans,
                fontSize = 12.sp,
                color = PaperColors.QuietText
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = PaperColors.CoverPaper,
                checkedTrackColor = PaperColors.AccentTeal
            )
        )
    }
}

@Composable
private fun SettingsOptionBlock(
    title: String,
    content: @Composable () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = title,
            fontFamily = PaperFonts.Literary,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
            color = PaperColors.Ink
        )
        content()
    }
}

@Composable
fun SettingsSectionHeader(title: String) {
    Text(
        text = title,
        fontFamily = PaperFonts.Literary,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        letterSpacing = 2.sp,
        color = PaperColors.QuietText,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 6.dp)
    )
}
