package com.paper.reader.core.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paper.reader.core.model.CoverSource
import com.paper.reader.core.model.SpinePattern
import com.paper.reader.core.model.SpineStyle
import com.paper.reader.core.model.SpineStyleGenerator
import com.paper.reader.core.storage.CoverRepository

/**
 * Renders a real cover (optionally e-ink processed for shelf display) or the Paper
 * typographic prose / graphic manga fallback cover (05-ui-and-interactions.md §8).
 */
@Composable
fun PaperBookCover(
    title: String,
    author: String?,
    isManga: Boolean,
    coverSource: CoverSource?,
    coverRepository: CoverRepository,
    modifier: Modifier = Modifier,
    style: SpineStyle = remember(title, isManga) { SpineStyleGenerator.forTitle(title, isManga = isManga) },
    rangeLabel: String? = null,
    shelfEink: Boolean = false,
    compact: Boolean = false
) {
    // Shelf renditions change with the full-color setting; raw covers don't.
    val fullColor by coverRepository.fullColor.collectAsState()
    val renditionKey = shelfEink && fullColor
    val sourceIdentity = remember(coverSource) {
        when (coverSource) {
            is CoverSource.LocalChapter -> "c:${coverSource.chapterId}"
            is CoverSource.RemoteItem -> "s:${coverSource.serverItemId}"
            is CoverSource.SeriesFallback -> coverSource.cacheKey
            null -> ""
        }
    }
    var bitmap by remember(sourceIdentity, shelfEink, renditionKey) {
        mutableStateOf<Bitmap?>(
            coverSource?.let { coverRepository.getCachedIfAvailable(it, shelfEink) }
        )
    }

    // A server-side cover change or background cache pass bumps revision; keep the current cover
    // visible while checking for an updated bitmap so covers never flash to fallback.
    val coverRevision by coverRepository.revision.collectAsState()
    LaunchedEffect(coverSource, shelfEink, renditionKey, coverRevision) {
        if (coverSource != null) {
            val loaded = coverRepository.loadCover(coverSource, shelfEink)
            if (loaded != null || bitmap == null || bitmap?.isRecycled == true) {
                bitmap = loaded
            }
        } else {
            bitmap = null
        }
    }

    Box(
        modifier = modifier
            .background(PaperColors.CoverPaper)
            .border(1.dp, PaperColors.Ink)
            .clearAndSetSemantics {}
    ) {
        val loaded = bitmap
        if (loaded != null && !loaded.isRecycled) {
            Image(
                bitmap = loaded.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.High,
                modifier = Modifier.fillMaxSize()
            )
        } else if (isManga) {
            FallbackMangaCover(
                title = title,
                style = style,
                rangeLabel = rangeLabel,
                compact = compact
            )
        } else {
            FallbackProseCover(
                title = title,
                author = author,
                style = style,
                compact = compact
            )
        }
    }
}

/**
 * Fallback prose cover (05 §8):
 * - Deterministic fill & pattern
 * - Double inner border
 * - Centered Literata title, rule, italic author
 */
@Composable
private fun FallbackProseCover(
    title: String,
    author: String?,
    style: SpineStyle,
    compact: Boolean
) {
    val fill = Color(style.fillArgb)
    val ink = Color(style.inkArgb)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(fill)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawPaperPattern(style.pattern, inkColor = ink, alpha = 0.14f)
            val outerInset = if (compact) 3.dp.toPx() else 7.dp.toPx()
            val innerInset = if (compact) 5.5.dp.toPx() else 11.dp.toPx()
            drawRect(
                color = ink,
                topLeft = Offset(outerInset, outerInset),
                size = Size(size.width - outerInset * 2, size.height - outerInset * 2),
                style = Stroke(width = 1.dp.toPx())
            )
            drawRect(
                color = ink.copy(alpha = 0.7f),
                topLeft = Offset(innerInset, innerInset),
                size = Size(size.width - innerInset * 2, size.height - innerInset * 2),
                style = Stroke(width = 0.7.dp.toPx())
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = if (compact) 6.dp else 16.dp, vertical = if (compact) 8.dp else 18.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = title,
                fontFamily = PaperFonts.Literary,
                fontWeight = FontWeight.SemiBold,
                fontSize = if (compact) 9.sp else 15.sp,
                lineHeight = if (compact) 11.sp else 19.sp,
                color = ink,
                textAlign = TextAlign.Center,
                maxLines = if (compact) 3 else 4,
                overflow = TextOverflow.Ellipsis
            )
            if (!compact) {
                Spacer(Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.45f)
                        .height(1.dp)
                        .background(ink.copy(alpha = 0.75f))
                )
                if (!author.isNullOrBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = author,
                        fontFamily = PaperFonts.Literary,
                        fontStyle = FontStyle.Italic,
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        color = ink.copy(alpha = 0.85f),
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * Fallback manga cover (05 §8):
 * - Dotted paper, circle motif, colored ground band
 * - Vertical black title label
 * - Optional volume/chapter range label
 */
@Composable
private fun FallbackMangaCover(
    title: String,
    style: SpineStyle,
    rangeLabel: String?,
    compact: Boolean
) {
    val accent = Color(style.fillArgb).let { candidate ->
        when {
            candidate == PaperColors.CoverPaper -> PaperColors.Rust
            PaperColors.isDark && style.fillArgb == 0xFF1A1A1AL -> PaperColors.Rust
            else -> candidate
        }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(PaperColors.CoverPaper)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawPaperPattern(SpinePattern.DOTS, inkColor = PaperColors.Ink, alpha = 0.14f)
            // Ground band at bottom
            val bandHeight = size.height * 0.24f
            drawRect(
                color = accent,
                topLeft = Offset(0f, size.height - bandHeight),
                size = Size(size.width, bandHeight)
            )
            drawLine(
                color = PaperColors.Ink,
                start = Offset(0f, size.height - bandHeight),
                end = Offset(size.width, size.height - bandHeight),
                strokeWidth = 1.dp.toPx()
            )
            // Circle motif behind title
            val radius = minOf(size.width, size.height) * 0.24f
            drawCircle(
                color = accent.copy(alpha = 0.32f),
                radius = radius,
                center = Offset(size.width * 0.62f, size.height * 0.36f)
            )
            drawCircle(
                color = PaperColors.Ink,
                radius = radius,
                center = Offset(size.width * 0.62f, size.height * 0.36f),
                style = Stroke(width = 1.dp.toPx())
            )
        }

        // Vertical black title cartouche
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = if (compact) 4.dp else 10.dp, top = if (compact) 4.dp else 10.dp)
                .background(PaperColors.Ink)
                .padding(horizontal = if (compact) 3.dp else 6.dp, vertical = if (compact) 4.dp else 8.dp)
        ) {
            Text(
                text = title,
                fontFamily = PaperFonts.Literary,
                fontWeight = FontWeight.SemiBold,
                fontSize = if (compact) 8.sp else 12.sp,
                lineHeight = if (compact) 9.sp else 14.sp,
                color = PaperColors.CoverPaper,
                maxLines = if (compact) 3 else 5,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (!rangeLabel.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(if (compact) 3.dp else 8.dp)
                    .background(PaperColors.CoverPaper)
                    .border(1.dp, PaperColors.Ink)
                    .padding(horizontal = if (compact) 3.dp else 6.dp, vertical = 2.dp)
            ) {
                Text(
                    text = rangeLabel,
                    fontFamily = PaperFonts.UiSans,
                    fontWeight = FontWeight.Bold,
                    fontSize = if (compact) 7.sp else 10.sp,
                    color = PaperColors.Ink,
                    maxLines = 1
                )
            }
        }
    }
}
