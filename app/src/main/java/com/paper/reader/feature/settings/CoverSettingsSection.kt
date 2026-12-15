package com.paper.reader.feature.settings

import com.paper.reader.core.ui.PaperBusyStatus
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paper.reader.AppContainer
import com.paper.reader.core.covers.OnlineCoverWorker
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperFonts
import com.paper.reader.core.ui.PaperThinProgressLine
import com.paper.reader.reader.common.OuterScreenSupport
import com.paper.reader.reader.common.rememberOuterScreenSupport
import kotlinx.coroutines.launch

/** Online cover lookup and the foldable outer-screen cover. */
@Composable
fun CoverSettingsSection(container: AppContainer, embedded: Boolean = false) {
    val scope = rememberCoroutineScope()
    val onlineCovers by container.preferencesStore.onlineCoversFlow.collectAsState(initial = true)
    val outerScreenCover by container.preferencesStore.outerScreenCoverFlow.collectAsState(initial = false)
    val lookup by container.onlineCovers.state.collectAsState()
    val targets by container.onlineCoverTargetsFlow.collectAsState()
    val context = LocalContext.current
    val outerSupport by rememberOuterScreenSupport()

    if (!embedded) SettingsSectionHeader("COVERS & DISPLAYS")
    Column(
        modifier = if (embedded) {
            Modifier.fillMaxWidth()
        } else {
            Modifier
                .fillMaxWidth()
                .background(PaperColors.CoverPaper)
                .border(1.dp, PaperColors.Ink)
                .padding(16.dp)
        },
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ToggleRow(
            title = "Find Covers Online",
            subtitle = "Fetch book, manga & volume covers from Open Library, MangaDex, and AniList. Long-press a book to keep its original.",
            checked = onlineCovers,
            onCheckedChange = { enabled -> scope.launch { container.preferencesStore.setOnlineCovers(enabled) } }
        )
        if (onlineCovers) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val status = when {
                    lookup.isRunning -> "Looking up covers… ${lookup.checked} of ${lookup.total}" +
                        (lookup.currentTitle?.let { " · $it" } ?: "")
                    lookup.foundCount > 0 -> "${lookup.foundCount} covers found online"
                    else -> "No online covers yet"
                }
                if (lookup.isRunning) {
                    PaperBusyStatus(status)
                } else {
                    Text(status, fontFamily = PaperFonts.UiSans, fontSize = 12.sp, color = PaperColors.QuietText, maxLines = 1)
                }
                if (lookup.isRunning && lookup.total > 0) {
                    PaperThinProgressLine(progress = lookup.checked.toFloat() / lookup.total)
                }
                OutlinedButton(
                    onClick = { OnlineCoverWorker.enqueue(context, force = true) },
                    enabled = !lookup.isRunning && !targets.isNullOrEmpty()
                ) {
                    Text("Check All Titles Again", fontFamily = PaperFonts.Literary, color = PaperColors.Ink)
                }
            }
        }
        ToggleRow(
            title = "Show Cover on Outer Screen",
            subtitle = when (outerSupport) {
                OuterScreenSupport.UNSUPPORTED -> "Requires a foldable phone with an outer screen."
                else -> "Show the current book cover on the outer display while reading unfolded."
            },
            checked = outerScreenCover,
            enabled = outerSupport != OuterScreenSupport.UNSUPPORTED || outerScreenCover,
            onCheckedChange = { enabled -> scope.launch { container.preferencesStore.setOuterScreenCover(enabled) } }
        )
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontFamily = PaperFonts.Literary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = PaperColors.Ink)
            Text(subtitle, fontFamily = PaperFonts.UiSans, fontSize = 12.sp, color = PaperColors.QuietText)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = PaperColors.CoverPaper,
                checkedTrackColor = PaperColors.AccentTeal
            )
        )
    }
}
