package com.paper.reader.feature.reading

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paper.reader.AppContainer
import com.paper.reader.core.domain.PageBookmark
import com.paper.reader.core.domain.PageBookmarkRepository
import com.paper.reader.core.model.NOT_CONNECTED_TO_SERVER_MESSAGE
import com.paper.reader.core.model.OpenTarget
import com.paper.reader.core.model.SpineStyleGenerator
import com.paper.reader.core.network.ServerException
import com.paper.reader.core.ui.PaperBookCover
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperFonts
import com.paper.reader.core.ui.PaperHairlineDivider
import com.paper.reader.core.ui.PaperSegmentedControl
import kotlinx.coroutines.launch

private enum class BookmarkTypeFilter(val label: String) {
    ALL("All"),
    BOOKS("Books"),
    MANGA("Manga")
}

/**
 * Full-screen Bookmarks list opened from the top of the Reading tab. Shows every saved page
 * bookmark across books and manga chapters and jumps straight back to that exact page on tap.
 */
@Composable
fun BookmarksScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onOpenTarget: (OpenTarget) -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val allBookmarks by remember { container.pageBookmarks.observeAll() }
        .collectAsState(initial = emptyList())
    val localChapters by container.libraryRepository.chaptersFlow.collectAsState()
    val serverItems by container.libraryRepository.serverItemsFlow.collectAsState()
    val serverReachable by container.catalogRepository.serverReachable.collectAsState()

    var filter by remember { mutableStateOf(BookmarkTypeFilter.ALL) }
    val hasBooks = remember(allBookmarks) { allBookmarks.any { !it.isManga } }
    val hasManga = remember(allBookmarks) { allBookmarks.any { it.isManga } }
    val filtered = remember(allBookmarks, filter) {
        when (filter) {
            BookmarkTypeFilter.ALL -> allBookmarks
            BookmarkTypeFilter.BOOKS -> allBookmarks.filter { !it.isManga }
            BookmarkTypeFilter.MANGA -> allBookmarks.filter { it.isManga }
        }
    }

    fun openBookmark(bm: PageBookmark) {
        val target = PageBookmarkRepository.resolveOpenTarget(
            bookmark = bm,
            localChapters = localChapters,
            serverItems = serverItems,
            serverReachable = serverReachable
        )
        when (target) {
            is OpenTarget.Unavailable -> {
                scope.launch {
                    if (target.isNotConnected) {
                        val res = snackbarHostState.showSnackbar(
                            message = "$NOT_CONNECTED_TO_SERVER_MESSAGE — \"${bm.storyTitle}\" isn't downloaded on this device.",
                            actionLabel = "Retry"
                        )
                        if (res == SnackbarResult.ActionPerformed) {
                            val ok = container.catalogRepository.retryConnection()
                            snackbarHostState.showSnackbar(
                                if (ok) "Connected to media server." else "Still not connected to server."
                            )
                        }
                    } else {
                        snackbarHostState.showSnackbar(target.reason)
                    }
                }
            }
            is OpenTarget.DownloadThenOpen -> {
                scope.launch {
                    val item = container.libraryRepository.getServerItem(target.serverItemId) ?: return@launch
                    snackbarHostState.showSnackbar("Downloading ${item.title}…")
                    container.downloadRepository.downloadItem(item)
                        .onSuccess { ch ->
                            container.readingLog.recordBookmarkJump(bm.itemKey)
                            onOpenTarget(
                                OpenTarget.LocalChapter(
                                    chapterId = ch.id,
                                    initialPage = bm.pageIndex,
                                    initialSubFraction = if (bm.isEpub) bm.subFraction else null
                                )
                            )
                        }
                        .onFailure { err ->
                            val msg = if (err is ServerException && err.affectsGlobalReachability) {
                                "$NOT_CONNECTED_TO_SERVER_MESSAGE."
                            } else {
                                err.message ?: "Download failed"
                            }
                            snackbarHostState.showSnackbar(msg)
                        }
                }
            }
            else -> {
                container.readingLog.recordBookmarkJump(bm.itemKey)
                onOpenTarget(target)
            }
        }
    }

    Box(modifier = modifier.fillMaxSize().background(PaperColors.ReadingPage)) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = PaperColors.Ink
                    )
                }
                Text(
                    text = "Bookmarks",
                    fontFamily = PaperFonts.Literary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 24.sp,
                    color = PaperColors.Ink,
                    modifier = Modifier.weight(1f)
                )
                if (allBookmarks.isNotEmpty()) {
                    Text(
                        text = "${allBookmarks.size} saved",
                        fontFamily = PaperFonts.UiSans,
                        fontSize = 12.sp,
                        color = PaperColors.QuietText
                    )
                }
            }
            PaperHairlineDivider(thickness = 1.5.dp)

            if (hasBooks && hasManga) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    PaperSegmentedControl(
                        options = BookmarkTypeFilter.entries,
                        selected = filter,
                        labelOf = { it.label },
                        onSelect = { filter = it }
                    )
                }
                PaperHairlineDivider()
            }

            if (filtered.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.BookmarkBorder,
                            contentDescription = null,
                            tint = PaperColors.QuietText,
                            modifier = Modifier.size(40.dp)
                        )
                        Text(
                            text = "No bookmarks yet",
                            fontFamily = PaperFonts.Literary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 18.sp,
                            color = PaperColors.Ink
                        )
                        Text(
                            text = "Tap the bookmark icon in the reader's top bar on any page of a book or manga chapter to save it here.",
                            fontFamily = PaperFonts.UiSans,
                            fontSize = 13.sp,
                            color = PaperColors.QuietText,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(filtered, key = { it.id }) { bm ->
                        val coverSource = remember(bm, localChapters, serverItems) {
                            PageBookmarkRepository.resolveCoverSource(bm, localChapters, serverItems)
                        }
                        val style = remember(bm.storyTitle, bm.isManga) {
                            SpineStyleGenerator.forTitle(bm.storyTitle, isManga = bm.isManga)
                        }
                        val savedDate = remember(bm.createdAtEpochMillis) {
                            DateUtils.getRelativeTimeSpanString(
                                bm.createdAtEpochMillis,
                                System.currentTimeMillis(),
                                DateUtils.MINUTE_IN_MILLIS
                            ).toString()
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(PaperColors.CoverPaper)
                                .border(1.dp, PaperColors.Ink)
                                .clickable { openBookmark(bm) }
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(44.dp)
                                    .height(66.dp)
                                    .border(1.dp, PaperColors.Ink)
                            ) {
                                PaperBookCover(
                                    title = bm.storyTitle,
                                    author = null,
                                    isManga = bm.isManga,
                                    coverSource = coverSource,
                                    coverRepository = container.coverRepository,
                                    style = style,
                                    shelfEink = true,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(
                                    text = bm.storyTitle,
                                    fontFamily = PaperFonts.Literary,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.sp,
                                    color = PaperColors.Ink,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Bookmark,
                                        contentDescription = null,
                                        tint = PaperColors.AccentTeal,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Text(
                                        text = bm.displaySubtitle,
                                        fontFamily = PaperFonts.UiSans,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 12.sp,
                                        color = PaperColors.AccentTeal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = savedDate,
                                    fontFamily = PaperFonts.UiSans,
                                    fontSize = 11.sp,
                                    color = PaperColors.QuietText
                                )
                            }
                            IconButton(
                                onClick = { container.pageBookmarks.deleteBookmark(bm.id) },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Delete,
                                    contentDescription = "Remove bookmark",
                                    tint = PaperColors.Rust,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                    item(key = "bottom_spacer") {
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter)
        )
    }
}
