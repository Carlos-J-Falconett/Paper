package com.paper.reader.feature.shelf

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import com.paper.reader.core.domain.ShelfBook
import com.paper.reader.core.domain.ShelfGroup
import com.paper.reader.core.storage.CoverRepository
import com.paper.reader.core.ui.PaperBookCover
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperFonts

/** One tile of the cover grid: a single book, or a whole series shown by its first book. */
data class CoverTile(
    val book: ShelfBook,
    val label: String,
    val subtitle: String?,
    /** Books behind this tile (1 for a single book or a manga series spine). */
    val count: Int
)

/** Tiles in shelf order: one per book series or single book, then one per manga series. */
fun coverTiles(groups: List<ShelfGroup>): Pair<List<CoverTile>, List<Pair<String, List<CoverTile>>>> {
    val books = groups.filter { !it.isMangaSection }.mapNotNull { g ->
        val main = g.books.filter { !it.isSpinOff }.ifEmpty { g.books }
        val first = main.firstOrNull() ?: return@mapNotNull null
        if (first.isManga) {
            val subtitle = buildString {
                first.subtitleMeta?.takeIf { it.isNotBlank() }?.let { append(it) }
                if (g.spinOffCount > 0) {
                    if (isNotEmpty()) append(" · ")
                    append("${g.spinOffCount} spin-off${if (g.spinOffCount == 1) "" else "s"}")
                }
            }.ifBlank { null }
            return@mapNotNull CoverTile(
                book = first,
                label = first.title,
                subtitle = subtitle,
                count = 1
            )
        }
        val isSeries = g.plateLabel != null && g.books.size > 1
        val attachedMangaCats = g.books
            .filter { it.isManga }
            .map { it.metadata?.category?.displayName ?: "Manga" }
            .distinct()
        val proseSpinOffCount = g.books
            .filter { it.isSpinOff && !it.isManga }
            .mapNotNull { it.spinOffKey }
            .distinct()
            .size
        CoverTile(
            book = first,
            label = if (isSeries) g.title else first.title,
            subtitle = if (isSeries) buildString {
                append("${main.size} ${if (main.size == 1) "book" else "books"}")
                if (proseSpinOffCount > 0) append(" · $proseSpinOffCount spin-off${if (proseSpinOffCount == 1) "" else "s"}")
                if (attachedMangaCats.isNotEmpty()) append(" · ${attachedMangaCats.joinToString(" & ")}")
            } else first.author,
            count = if (isSeries) main.size else 1
        )
    }
    val sections = groups.filter { it.isMangaSection }.map { g ->
        g.title to g.books.map { b -> CoverTile(b, b.title, b.subtitleMeta, 1) }
    }
    return books to sections
}

/** Flat item index inside [CoverGridLibrary]'s `LazyVerticalGrid` for scrolling directly to [bookId]. */
fun coverGridItemIndexForBook(groups: List<ShelfGroup>, bookId: String): Int {
    val (bookTiles, sections) = coverTiles(groups)
    var idx = 1 // 0 = header
    if (bookTiles.isNotEmpty() && sections.isNotEmpty()) idx++ // "Books" section title
    bookTiles.forEach { tile ->
        if (tile.book.id == bookId) return idx
        idx++
    }
    sections.forEach { (_, tiles) ->
        idx++ // section header
        tiles.forEach { tile ->
            if (tile.book.id == bookId) return idx
            idx++
        }
    }
    // Also match non-first volumes of a multi-book prose series tile by group lookup.
    val ownerGroup = groups.firstOrNull { g -> g.books.any { it.id == bookId } }
    val firstBookId = ownerGroup?.books?.firstOrNull { !it.isSpinOff }?.id ?: ownerGroup?.books?.firstOrNull()?.id
    if (firstBookId != null && firstBookId != bookId) {
        return coverGridItemIndexForBook(groups, firstBookId)
    }
    return -1
}

/**
 * The Library as a grid of covers, like a traditional e-reader. Tapping a tile pulls out its
 * book or whole series (the same pull-out as the bookshelf); [onMeasureTile] reports where each
 * tile's cover sits so the books can fly out of it.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CoverGridLibrary(
    groups: List<ShelfGroup>,
    coverRepository: CoverRepository,
    hiddenBookIds: Set<String>,
    onTileTap: (ShelfBook) -> Unit,
    onTileLongPress: (ShelfBook) -> Unit,
    onMeasureTile: (String, Rect) -> Unit,
    onImportFiles: () -> Unit,
    onImportFolder: () -> Unit,
    onBrowseServer: () -> Unit,
    onNewSeries: () -> Unit,
    header: @Composable () -> Unit,
    footer: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    gridState: LazyGridState = rememberLazyGridState(),
    highlightedBookId: String? = null,
    bookScale: Float = 1f
) {
    val (bookTiles, sections) = remember(groups) { coverTiles(groups) }
    val highlightedTileBookId = remember(groups, highlightedBookId) {
        if (highlightedBookId == null) null
        else {
            val ownerGroup = groups.firstOrNull { g -> g.books.any { it.id == highlightedBookId } }
            val repId = if (ownerGroup != null && !ownerGroup.isMangaSection) {
                ownerGroup.books.firstOrNull { !it.isSpinOff }?.id ?: ownerGroup.books.firstOrNull()?.id
            } else highlightedBookId
            repId ?: highlightedBookId
        }
    }

    @Composable
    fun Tile(tile: CoverTile) {
        val hidden = tile.book.id in hiddenBookIds
        val isHighlighted = highlightedTileBookId != null && tile.book.id == highlightedTileBookId
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    role = Role.Button,
                    onClick = { onTileTap(tile.book) },
                    onLongClick = { onTileLongPress(tile.book) }
                )
                .semantics(mergeDescendants = true) {
                    contentDescription = listOfNotNull(tile.label, tile.subtitle).joinToString(", ")
                }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f / 3f)
                    .alpha(if (hidden) 0f else 1f)
            ) {
                // Pages peeking out behind the cover mark a series.
                if (tile.count > 1) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .offset(x = 4.dp, y = (-4).dp)
                            .background(PaperColors.CoverPaper)
                            .border(1.dp, PaperColors.Ink.copy(alpha = 0.5f))
                    )
                }
                Box(
                    Modifier
                        .fillMaxSize()
                        .border(
                            width = if (isHighlighted) 3.dp else 1.dp,
                            color = if (isHighlighted) PaperColors.AccentTeal else PaperColors.Ink
                        )
                        .onGloballyPositioned { coords ->
                            onMeasureTile(tile.book.id, Rect(coords.positionInRoot(), coords.size.toSize()))
                        }
                ) {
                    PaperBookCover(
                        title = tile.book.title,
                        author = tile.book.author,
                        isManga = tile.book.isManga,
                        coverSource = tile.book.coverSource,
                        coverRepository = coverRepository,
                        style = tile.book.style,
                        rangeLabel = tile.book.rangeLabel,
                        shelfEink = true,
                        modifier = Modifier.fillMaxSize()
                    )
                    if (tile.count > 1) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(4.dp)
                                .background(PaperColors.Ink)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = "${tile.count}",
                                fontFamily = PaperFonts.UiSans,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.sp,
                                color = PaperColors.CoverPaper
                            )
                        }
                    }
                    val progress = tile.book.progress
                    if (tile.count == 1 && progress != null && progress > 0f) {
                        Box(
                            Modifier
                                .align(Alignment.BottomStart)
                                .fillMaxWidth(progress.coerceIn(0f, 1f))
                                .height(4.dp)
                                .background(PaperColors.AccentTeal)
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = tile.label,
                fontFamily = PaperFonts.Literary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp,
                lineHeight = 15.sp,
                color = PaperColors.Ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            tile.subtitle?.takeIf { it.isNotBlank() }?.let {
                Text(
                    text = it,
                    fontFamily = PaperFonts.UiSans,
                    fontSize = 10.sp,
                    color = PaperColors.QuietText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }

    @Composable
    fun SectionTitle(text: String) {
        Text(
            text = text.uppercase(),
            fontFamily = PaperFonts.Literary,
            fontWeight = FontWeight.SemiBold,
            fontSize = 11.sp,
            letterSpacing = 1.5.sp,
            color = PaperColors.QuietText,
            modifier = Modifier.padding(top = 8.dp)
        )
    }

    val minTileDp = (104f * bookScale).toInt().coerceIn(68, 168)
    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Adaptive(minSize = minTileDp.dp),
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item(key = "header", span = { GridItemSpan(maxLineSpan) }) { header() }
        if (bookTiles.isNotEmpty() && sections.isNotEmpty()) {
            item(key = "books_title", span = { GridItemSpan(maxLineSpan) }) { SectionTitle("Books") }
        }
        items(bookTiles, key = { "t:" + it.book.id }) { Tile(it) }
        sections.forEach { (title, tiles) ->
            item(key = "title:$title", span = { GridItemSpan(maxLineSpan) }) { SectionTitle(title) }
            items(tiles, key = { "t:" + it.book.id }) { Tile(it) }
        }
        item(key = "add") {
            var showAddMenu by remember { mutableStateOf(false) }
            Box {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(2f / 3f)
                        .background(PaperColors.CoverPaper.copy(alpha = 0.6f))
                        .border(1.dp, PaperColors.QuietText)
                        .clickable(role = Role.Button) { showAddMenu = true }
                        .semantics { contentDescription = "Add books or series" },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = null,
                        tint = PaperColors.Ink,
                        modifier = Modifier.size(24.dp)
                    )
                }
                AddToLibraryMenu(
                    expanded = showAddMenu,
                    onDismiss = { showAddMenu = false },
                    onImportFiles = onImportFiles,
                    onImportFolder = onImportFolder,
                    onBrowseServer = onBrowseServer,
                    onNewSeries = onNewSeries
                )
            }
        }
        item(key = "footer", span = { GridItemSpan(maxLineSpan) }) { footer() }
    }
}
