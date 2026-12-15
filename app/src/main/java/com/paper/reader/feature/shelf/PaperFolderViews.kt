package com.paper.reader.feature.shelf

import com.paper.reader.core.ui.PaperBusyStatus
import com.paper.reader.core.ui.ButtonTone
import com.paper.reader.core.ui.PaperTextButton
import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.paper.reader.core.domain.LibraryFolderMover
import com.paper.reader.core.storage.StoragePaths
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperFonts
import com.paper.reader.core.ui.PaperThinProgressLine

/** Whether books go to the shared Paper folder, and how to ask for the access that needs. */
class PaperFolderAccess(
    val granted: Boolean,
    val request: () -> Unit
)

/**
 * Tracks all-files access (re-checked whenever the screen resumes, e.g. coming back from
 * system Settings) and asks for it: the system "All files access" page on Android 11+, the
 * storage permission dialog before that.
 */
@Composable
fun rememberPaperFolderAccess(): PaperFolderAccess {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(StoragePaths.hasAllFilesAccess(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        granted = StoragePaths.hasAllFilesAccess(context)
    }
    val legacyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = StoragePaths.hasAllFilesAccess(context)
    }
    return PaperFolderAccess(granted) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            openAllFilesAccessSettings(context)
        } else {
            legacyLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }
}

private fun openAllFilesAccessSettings(context: Context) {
    val forApp = Intent(
        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
        Uri.parse("package:${context.packageName}")
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(forApp) }.onFailure {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}

private const val UI_PREFS = "paper_ui"
private const val KEY_FOLDER_PROMPT_DISMISSED = "paperFolderPromptDismissed"

/**
 * Library prompt shown until all-files access is granted (or the user says "Not now"): books
 * otherwise stay in hidden app storage.
 */
@Composable
fun PaperFolderPrompt(access: PaperFolderAccess, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE) }
    var dismissed by remember { mutableStateOf(prefs.getBoolean(KEY_FOLDER_PROMPT_DISMISSED, false)) }
    if (access.granted || dismissed) return
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(PaperColors.CoverPaper)
            .border(1.dp, PaperColors.Ink)
            .padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = "Keep your books in a Paper folder",
            fontFamily = PaperFonts.Literary,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
            color = PaperColors.Ink
        )
        Text(
            text = "Books you add or download go to Internal storage › Paper, where Files and your computer can see them and they stay after an uninstall. Paper needs \"All files access\" for that.",
            fontFamily = PaperFonts.UiSans,
            fontSize = 12.sp,
            color = PaperColors.QuietText,
            modifier = Modifier.padding(end = 8.dp)
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            PaperTextButton(onClick = {
                dismissed = true
                prefs.edit().putBoolean(KEY_FOLDER_PROMPT_DISMISSED, true).apply()
            }) { Text("Not Now", color = PaperColors.QuietText) }
            PaperTextButton(onClick = access.request, tone = ButtonTone.PRIMARY) { Text("Allow", color = PaperColors.CoverPaper, fontWeight = FontWeight.SemiBold) }
        }
    }
}

/** "Moving books to the Paper folder… 12 of 340" while existing books are moved over. */
@Composable
fun PaperFolderMoveLine(progress: LibraryFolderMover.Progress, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        PaperBusyStatus(text = "Moving books to the Paper folder… ${progress.moved} of ${progress.total}")
        PaperThinProgressLine(progress = if (progress.total == 0) 0f else progress.moved.toFloat() / progress.total)
    }
}
