package com.paper.reader.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paper.reader.core.model.ContentCategory
import com.paper.reader.core.model.GenreCatalog
import com.paper.reader.core.model.MangaDirection
import com.paper.reader.core.model.ResolvedTitleMetadata

/** Filled ink label naming a title's type ("MANHWA"). */
@Composable
fun CategoryBadge(category: ContentCategory, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .background(PaperColors.Ink)
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            text = category.displayName.uppercase(),
            fontFamily = PaperFonts.UiSans,
            fontWeight = FontWeight.Bold,
            fontSize = 10.sp,
            letterSpacing = 0.8.sp,
            color = PaperColors.CoverPaper,
            maxLines = 1
        )
    }
}

/** Hairline-outlined genre label. */
@Composable
fun GenreChip(genre: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .border(0.75.dp, PaperColors.QuietText)
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            text = genre,
            fontFamily = PaperFonts.UiSans,
            fontSize = 10.sp,
            color = PaperColors.Ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Type badge, genres and (optionally) the reading direction for a title. Tapping it opens the
 * editor when [onEdit] is given.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TitleTagRow(
    metadata: ResolvedTitleMetadata,
    modifier: Modifier = Modifier,
    showDirection: Boolean = false,
    onEdit: (() -> Unit)? = null
) {
    FlowRow(
        modifier = modifier.then(if (onEdit != null) Modifier.clickable(onClick = onEdit) else Modifier),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically
    ) {
        CategoryBadge(metadata.category)
        metadata.genres.forEach { GenreChip(it) }
        if (showDirection) {
            Text(
                text = "Reads ${metadata.effectiveDirection.displayName.lowercase()}",
                fontFamily = PaperFonts.UiSans,
                fontSize = 10.sp,
                color = PaperColors.QuietText
            )
        }
        if (onEdit != null) {
            Text(
                text = "Edit",
                fontFamily = PaperFonts.UiSans,
                fontWeight = FontWeight.SemiBold,
                fontSize = 10.sp,
                color = PaperColors.AccentTeal
            )
        }
    }
}

@Composable
private fun SelectableChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .background(if (selected) PaperColors.Ink else PaperColors.ReadingPage)
            .border(1.dp, if (selected) PaperColors.Ink else PaperColors.QuietText)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            fontFamily = PaperFonts.UiSans,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            fontSize = 12.sp,
            color = if (selected) PaperColors.CoverPaper else PaperColors.Ink
        )
    }
}

@Composable
private fun EditorSectionLabel(text: String) {
    Text(
        text = text,
        fontFamily = PaperFonts.UiSans,
        fontWeight = FontWeight.Bold,
        fontSize = 10.sp,
        letterSpacing = 1.sp,
        color = PaperColors.QuietText
    )
}

/**
 * Lets the user correct a title's type, pick genres, and set its reading direction. Each part can
 * be put back on "Auto". [onSave] receives `null` for every part left on automatic.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditTitleMetadataDialog(
    title: String,
    metadata: ResolvedTitleMetadata,
    onDismiss: () -> Unit,
    onSave: (category: ContentCategory?, genres: List<String>?, direction: MangaDirection?) -> Unit
) {
    var category by remember { mutableStateOf(if (metadata.categoryUserSet) metadata.category else null) }
    var direction by remember { mutableStateOf(metadata.directionOverride) }
    val genres = remember { mutableStateListOf<String>().apply { addAll(metadata.genres) } }
    var genresTouched by remember { mutableStateOf(metadata.genresUserSet) }
    var customGenre by remember { mutableStateOf("") }

    val shownCategory = category ?: metadata.autoCategory
    // Families stay separate: a novel can't become a manhwa, and vice versa.
    val categoryChoices = if (metadata.autoCategory.isBookFamily) ContentCategory.bookFamily else ContentCategory.comicFamily
    val genreChoices = (GenreCatalog.PRESETS + metadata.genres + genres).distinctBy { it.lowercase() }

    fun addCustomGenre() {
        val normalized = GenreCatalog.normalize(customGenre) ?: return
        if (genres.none { it.equals(normalized, ignoreCase = true) }) genres.add(normalized)
        genresTouched = true
        customGenre = ""
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PaperColors.CoverPaper,
        title = {
            Text(
                text = "Tags & Genres",
                fontFamily = PaperFonts.Literary,
                fontWeight = FontWeight.SemiBold,
                color = PaperColors.Ink
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = title,
                    fontFamily = PaperFonts.Literary,
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp,
                    color = PaperColors.Ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                EditorSectionLabel("TYPE")
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SelectableChip(
                        label = "Auto (${metadata.autoCategory.displayName})",
                        selected = category == null,
                        onClick = { category = null }
                    )
                    categoryChoices.forEach { c ->
                        SelectableChip(c.displayName, selected = category == c, onClick = { category = c })
                    }
                }

                EditorSectionLabel("READING DIRECTION")
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SelectableChip(
                        label = "Auto (${shownCategory.defaultDirectionFor(metadata.layout).displayName})",
                        selected = direction == null,
                        onClick = { direction = null }
                    )
                    MangaDirection.entries.forEach { d ->
                        SelectableChip(d.displayName, selected = direction == d, onClick = { direction = d })
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    EditorSectionLabel("GENRES")
                    if (genresTouched) {
                        PaperTextButton(onClick = {
                            genres.clear()
                            genres.addAll(metadata.autoGenres)
                            genresTouched = false
                        }) {
                            Text("Reset to auto", fontSize = 11.sp, color = PaperColors.Ink)
                        }
                    }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    genreChoices.forEach { g ->
                        val selected = genres.any { it.equals(g, ignoreCase = true) }
                        SelectableChip(g, selected = selected, onClick = {
                            if (selected) genres.removeAll { it.equals(g, ignoreCase = true) } else genres.add(g)
                            genresTouched = true
                        })
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = customGenre,
                        onValueChange = { customGenre = it.take(40) },
                        label = { Text("Add a genre") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { addCustomGenre() }),
                        modifier = Modifier.weight(1f)
                    )
                    PaperTextButton(onClick = { addCustomGenre() }, enabled = customGenre.isNotBlank(), tone = ButtonTone.PRIMARY) {
                        Text("Add", color = PaperColors.CoverPaper)
                    }
                }
            }
        },
        confirmButton = {
            PaperTextButton(onClick = {
                onSave(category, if (genresTouched) genres.toList() else null, direction)
            },
                tone = ButtonTone.PRIMARY
            ) {
                Text(
                    text = "Save",
                    fontFamily = PaperFonts.Literary,
                    fontWeight = FontWeight.SemiBold,
                    color = PaperColors.CoverPaper
                )
            }
        },
        dismissButton = {
            PaperTextButton(onClick = onDismiss) {
                Text("Cancel", color = PaperColors.QuietText)
            }
        }
    )
}
