package com.paper.reader.feature.shelf

import androidx.compose.foundation.layout.height
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paper.reader.core.domain.ShelfGroup
import com.paper.reader.core.model.ContentCategory
import com.paper.reader.core.model.ShelfFilter
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperFonts

/** Titles per type and the genres present on the shelf, most common genres first. */
data class ShelfTagSummary(val countByCategory: Map<ContentCategory, Int>, val genres: List<String>) {
    companion object {
        fun of(groups: List<ShelfGroup>): ShelfTagSummary {
            val metas = groups.flatMap { it.books }.mapNotNull { it.metadata }.distinctBy { it.key }
            return ShelfTagSummary(
                countByCategory = metas.groupingBy { it.category }.eachCount(),
                genres = metas.flatMap { it.genres }
                    .groupingBy { it }.eachCount()
                    .entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                    .map { it.key }
            )
        }
    }
}

/** The types offered under each Library tab: book types, comic types, or everything. */
fun ShelfFilter.categories(): List<ContentCategory> = when (this) {
    ShelfFilter.ALL -> ContentCategory.entries
    ShelfFilter.BOOKS -> ContentCategory.bookFamily
    ShelfFilter.MANGA -> ContentCategory.comicFamily
}

@Composable
internal fun PaperFilterChip(label: String, selected: Boolean, onClick: () -> Unit, dimmed: Boolean = false) {
    Box(
        modifier = Modifier
            // Faded per draw, not as a group: a group fade draws the chip offscreen on every frame
            // the shelf scrolls beneath it.
            .graphicsLayer {
                alpha = if (dimmed && !selected) 0.5f else 1f
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }
            .background(if (selected) PaperColors.Ink else PaperColors.CoverPaper)
            .border(1.dp, if (selected) PaperColors.Ink else PaperColors.QuietText)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(
            text = label,
            fontFamily = PaperFonts.UiSans,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            fontSize = 12.sp,
            color = if (selected) PaperColors.CoverPaper else PaperColors.Ink,
            maxLines = 1
        )
    }
}

/** One height for the Library header's search field, type filter and Shelves button, so they line up. */
internal val ShelfHeaderControlHeight = 36.dp

/**
 * The type and genre filter as one small button in the Library header, beside the search field:
 * it names what the shelf shows ("All Types", "Manga", "Manga · Action") and opens a menu of every
 * type (with how many titles each has; empty ones dimmed) and every genre. Teal while a filter is on.
 */
@Composable
fun ShelfTagFilterMenu(
    shelfFilter: ShelfFilter,
    summary: ShelfTagSummary,
    category: ContentCategory?,
    genre: String?,
    onCategoryChange: (ContentCategory?) -> Unit,
    onGenreChange: (String?) -> Unit,
    modifier: Modifier = Modifier
) {
    var open by remember { mutableStateOf(false) }
    val filtered = category != null || genre != null
    val label = listOfNotNull(category?.displayName, genre).joinToString(" · ").ifEmpty { "All Types" }
    Box(modifier) {
        Row(
            modifier = Modifier
                .widthIn(max = 180.dp)
                .height(ShelfHeaderControlHeight)
                .background(if (filtered) PaperColors.AccentTeal else PaperColors.CoverPaper)
                .border(1.dp, if (filtered) PaperColors.AccentTeal else PaperColors.Ink)
                .clickable(role = Role.DropdownList) { open = true }
                .padding(horizontal = 10.dp)
                .semantics { contentDescription = "Show: $label" },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.FilterList,
                contentDescription = null,
                modifier = Modifier.size(15.dp),
                tint = if (filtered) PaperColors.CoverPaper else PaperColors.Ink
            )
            Text(
                text = label,
                fontFamily = PaperFonts.UiSans,
                fontWeight = FontWeight.SemiBold,
                fontSize = 11.sp,
                color = if (filtered) PaperColors.CoverPaper else PaperColors.Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            Icon(
                imageVector = Icons.Default.ArrowDropDown,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = if (filtered) PaperColors.CoverPaper else PaperColors.Ink
            )
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            containerColor = PaperColors.CoverPaper
        ) {
            MenuHeading("TYPE")
            FilterMenuItem("All Types", checked = category == null) {
                open = false
                onCategoryChange(null)
            }
            shelfFilter.categories().forEach { c ->
                val count = summary.countByCategory[c] ?: 0
                FilterMenuItem(
                    text = if (count > 0) "${c.displayName} · $count" else c.displayName,
                    checked = category == c,
                    dimmed = count == 0
                ) {
                    open = false
                    onCategoryChange(if (category == c) null else c)
                }
            }
            if (summary.genres.isNotEmpty() || genre != null) {
                HorizontalDivider(color = PaperColors.QuietText.copy(alpha = 0.4f), modifier = Modifier.padding(vertical = 4.dp))
                MenuHeading("GENRE")
                FilterMenuItem("Any Genre", checked = genre == null) {
                    open = false
                    onGenreChange(null)
                }
                summary.genres.forEach { g ->
                    FilterMenuItem(g, checked = g == genre) {
                        open = false
                        onGenreChange(if (g == genre) null else g)
                    }
                }
            }
        }
    }
}

@Composable
private fun MenuHeading(text: String) {
    Text(
        text = text,
        fontFamily = PaperFonts.UiSans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 10.sp,
        letterSpacing = 1.2.sp,
        color = PaperColors.QuietText,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
    )
}

@Composable
private fun FilterMenuItem(text: String, checked: Boolean, dimmed: Boolean = false, onClick: () -> Unit) {
    DropdownMenuItem(
        text = {
            Text(
                text,
                fontFamily = PaperFonts.Literary,
                fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal,
                color = when {
                    checked -> PaperColors.AccentTeal
                    dimmed -> PaperColors.QuietText
                    else -> PaperColors.Ink
                }
            )
        },
        leadingIcon = {
            // The same room whether checked or not, so the names line up.
            Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
                if (checked) Icon(Icons.Default.Check, contentDescription = "Selected", tint = PaperColors.AccentTeal, modifier = Modifier.size(18.dp))
            }
        },
        onClick = onClick
    )
}
