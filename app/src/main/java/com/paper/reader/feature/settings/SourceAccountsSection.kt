package com.paper.reader.feature.settings

import com.paper.reader.core.ui.PaperButtonBusyBook
import com.paper.reader.core.ui.PaperBusyBook
import com.paper.reader.core.ui.ButtonTone
import com.paper.reader.core.ui.PaperTextButton
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paper.reader.AppContainer
import com.paper.reader.core.network.ConnectionTestResult
import com.paper.reader.core.sources.SourceAccount
import com.paper.reader.core.sources.SourceAuth
import com.paper.reader.core.sources.SourceStatus
import com.paper.reader.core.sources.SourceType
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperFonts
import com.paper.reader.core.ui.PaperHairlineDivider
import kotlinx.coroutines.launch

/** Settings block listing the servers added besides Paper's own, with add, edit, sync and remove. */
@Composable
fun SourceAccountsSection(container: AppContainer, embedded: Boolean = false) {
    val accounts by container.sourceManager.accounts.collectAsState()
    val statuses by container.sourceManager.statuses.collectAsState()
    var editing by remember { mutableStateOf<SourceAccount?>(null) }
    var adding by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<SourceAccount?>(null) }

    if (!embedded) SettingsSectionHeader("MORE SERVERS")
    Column(
        modifier = if (embedded) {
            Modifier.fillMaxWidth()
        } else {
            Modifier
                .fillMaxWidth()
                .background(PaperColors.CoverPaper)
                .border(1.dp, PaperColors.Ink)
        }
    ) {
        Text(
            text = "Komga, Kavita, Jellyfin, Emby, Plex, Audiobookshelf, OPDS, or WebDAV.",
            fontFamily = PaperFonts.UiSans,
            fontSize = 12.sp,
            color = PaperColors.QuietText,
            modifier = Modifier.padding(
                horizontal = if (embedded) 0.dp else 16.dp,
                vertical = if (embedded) 4.dp else 12.dp
            )
        )
        accounts.sortedBy { it.name.lowercase() }.forEach { account ->
            PaperHairlineDivider()
            SourceAccountRow(
                account = account,
                status = statuses[account.id],
                onEdit = { editing = account },
                onSync = {
                    container.appScope.launch {
                        container.catalogRepository.syncExternalSources(onlyAccountId = account.id)
                    }
                },
                onRemove = { removing = account }
            )
        }
        if (!embedded) PaperHairlineDivider()
        Button(
            onClick = { adding = true },
            colors = ButtonDefaults.buttonColors(containerColor = PaperColors.Ink, contentColor = PaperColors.CoverPaper),
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = if (embedded) 0.dp else 16.dp,
                    vertical = if (embedded) 10.dp else 16.dp
                )
                .defaultMinSize(minHeight = 46.dp)
        ) {
            Text("Add Server", fontFamily = PaperFonts.Literary, color = PaperColors.CoverPaper)
        }
    }

    if (adding || editing != null) {
        EditSourceDialog(
            container = container,
            existing = editing,
            onDismiss = {
                adding = false
                editing = null
            }
        )
    }

    removing?.let { account ->
        AlertDialog(
            onDismissRequest = { removing = null },
            containerColor = PaperColors.CoverPaper,
            title = { Text("Remove ${account.name}?", fontFamily = PaperFonts.Literary, color = PaperColors.Ink) },
            text = {
                Text(
                    "Its titles leave your shelves. Anything you downloaded from it stays on this device.",
                    fontFamily = PaperFonts.UiSans,
                    color = PaperColors.QuietText
                )
            },
            confirmButton = {
                PaperTextButton(onClick = {
                    removing = null
                    container.appScope.launch { container.catalogRepository.removeSourceAccount(account.id) }
                },
                    tone = ButtonTone.DANGER
                ) { Text("Remove", color = PaperColors.Rust) }
            },
            dismissButton = {
                PaperTextButton(onClick = { removing = null }) { Text("Cancel", color = PaperColors.QuietText) }
            }
        )
    }
}

@Composable
private fun SourceAccountRow(
    account: SourceAccount,
    status: SourceStatus?,
    onEdit: () -> Unit,
    onSync: () -> Unit,
    onRemove: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onEdit)
            .padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = account.name,
                fontFamily = PaperFonts.Literary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                color = PaperColors.Ink
            )
            Text(
                text = account.sourceType?.displayName ?: account.type,
                fontFamily = PaperFonts.UiSans,
                fontSize = 12.sp,
                color = PaperColors.QuietText
            )
            val (line, isError) = statusLine(status)
            Text(
                text = line,
                fontFamily = PaperFonts.UiSans,
                fontSize = 12.sp,
                color = if (isError) PaperColors.Rust else PaperColors.AccentTeal
            )
        }
        IconButton(onClick = onSync, enabled = status?.syncing != true) {
            if (status?.syncing == true) PaperBusyBook()
            else Icon(Icons.Default.Refresh, contentDescription = "Sync ${account.name}", tint = PaperColors.Ink)
        }
        IconButton(onClick = onRemove) {
            Icon(Icons.Default.Delete, contentDescription = "Remove ${account.name}", tint = PaperColors.Ink)
        }
    }
}

private fun statusLine(status: SourceStatus?): Pair<String, Boolean> = when {
    status == null -> "Not synced yet" to false
    status.syncing -> "Syncing…" to false
    status.error != null -> status.error to true
    status.lastSyncedAtEpochMillis != null ->
        "${status.itemCount} ${if (status.itemCount == 1) "title" else "titles"} · synced ${ago(status.lastSyncedAtEpochMillis)}" to false
    status.reachable == true -> "Connected" to false
    else -> "Not synced yet" to false
}

private fun ago(epochMillis: Long): String {
    val minutes = ((System.currentTimeMillis() - epochMillis) / 60_000L).coerceAtLeast(0)
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> "$minutes min ago"
        minutes < 48 * 60 -> "${minutes / 60} h ago"
        else -> "${minutes / (24 * 60)} days ago"
    }
}

/** Adds a server, or edits one when [existing] is given. */
@Composable
private fun EditSourceDialog(container: AppContainer, existing: SourceAccount?, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val accountId = remember { existing?.id ?: container.sourceManager.newAccountId() }
    var type by remember { mutableStateOf(existing?.sourceType) }
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var url by remember { mutableStateOf(existing?.baseUrl.orEmpty()) }
    var username by remember { mutableStateOf(existing?.username.orEmpty()) }
    var secret by remember { mutableStateOf("") }
    var showSecret by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<ConnectionTestResult?>(null) }
    var failedOnce by remember { mutableStateOf(false) }

    val chosen = type
    val addressError = chosen?.let { addressProblem(url, it) }

    fun draft(t: SourceType, resolvedUrl: String? = null) = SourceAccount(
        id = accountId,
        type = t.wireName,
        name = name.trim().ifBlank { t.displayName },
        baseUrl = resolvedUrl ?: normalizeAddress(url),
        username = if (t.auth == SourceAuth.KEY_ONLY) "" else username.trim(),
        enabled = existing?.enabled ?: true
    )

    fun secretToUse(): String =
        secret.ifEmpty { existing?.let { container.sourceManager.secretFor(it) }.orEmpty() }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = PaperColors.CoverPaper,
        title = {
            Text(
                text = when {
                    existing != null -> "Edit ${existing.name}"
                    chosen == null -> "Add a Server"
                    else -> "Add ${chosen.displayName}"
                },
                fontFamily = PaperFonts.Literary,
                fontWeight = FontWeight.SemiBold,
                color = PaperColors.Ink
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 560.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (chosen == null) {
                    SourceType.entries.forEach { t ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, PaperColors.QuietText)
                                .clickable { type = t }
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Text(t.displayName, fontFamily = PaperFonts.Literary, fontWeight = FontWeight.SemiBold, color = PaperColors.Ink)
                            Text(t.blurb, fontFamily = PaperFonts.UiSans, fontSize = 12.sp, color = PaperColors.QuietText)
                        }
                    }
                } else {
                    Text(chosen.blurb, fontFamily = PaperFonts.UiSans, fontSize = 12.sp, color = PaperColors.QuietText)
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.take(40) },
                        label = { Text("Name") },
                        placeholder = { Text(chosen.displayName) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = url,
                        onValueChange = {
                            url = it
                            result = null
                            failedOnce = false
                        },
                        label = { Text(if (chosen == SourceType.PLEX) "Server address (optional)" else "Server address") },
                        placeholder = { Text(chosen.urlHint, fontSize = 12.sp) },
                        singleLine = true,
                        isError = addressError != null,
                        supportingText = addressError?.let { { Text(it, color = PaperColors.Rust) } },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (chosen.auth != SourceAuth.KEY_ONLY) {
                        OutlinedTextField(
                            value = username,
                            onValueChange = {
                                username = it
                                result = null
                            },
                            label = { Text(if (chosen.auth == SourceAuth.OPTIONAL_USER_PASSWORD) "Username (if needed)" else "Username") },
                            supportingText = if (chosen.auth == SourceAuth.USER_PASSWORD_OR_KEY) {
                                { Text("Leave blank to sign in with a key instead") }
                            } else null,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    OutlinedTextField(
                        value = secret,
                        onValueChange = {
                            secret = it
                            result = null
                        },
                        label = { Text(chosen.secretLabel) },
                        placeholder = if (existing != null) {
                            { Text("Leave blank to keep the saved one", fontSize = 12.sp) }
                        } else null,
                        singleLine = true,
                        visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showSecret = !showSecret }) {
                                Icon(
                                    if (showSecret) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showSecret) "Hide" else "Show",
                                    tint = PaperColors.Ink
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    result?.let {
                        Text(
                            text = it.message,
                            fontFamily = PaperFonts.UiSans,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            color = if (it.connected) PaperColors.AccentTeal else PaperColors.Rust
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (chosen != null) {
                PaperTextButton(
                    enabled = !busy && addressError == null,
                    onClick = {
                        busy = true
                        scope.launch {
                            val account = draft(chosen)
                            val (test, resolved) = container.sourceManager.test(account, secretToUse())
                            result = test
                            if (test.connected || failedOnce) {
                                container.sourceManager.save(draft(chosen, resolved), secret.takeIf { it.isNotEmpty() || existing == null })
                                container.appScope.launch {
                                    container.catalogRepository.syncExternalSources(onlyAccountId = account.id)
                                }
                                onDismiss()
                            } else {
                                failedOnce = true
                            }
                            busy = false
                        }
                    },
                    tone = ButtonTone.PRIMARY
                ) {
                    if (busy) PaperButtonBusyBook()
                    Text(
                        text = when {
                            busy -> "Connecting…"
                            failedOnce -> "Save Anyway"
                            else -> "Connect"
                        },
                        fontFamily = PaperFonts.Literary,
                        fontWeight = FontWeight.SemiBold,
                        color = PaperColors.CoverPaper
                    )
                }
            }
        },
        dismissButton = {
            PaperTextButton(onClick = {
                if (chosen != null && existing == null) type = null else onDismiss()
            }, enabled = !busy) {
                Text(if (chosen != null && existing == null) "Back" else "Cancel", color = PaperColors.QuietText)
            }
        }
    )
}

/** Adds `https://` when no scheme was typed. */
private fun normalizeAddress(raw: String): String {
    val t = raw.trim().trimEnd('/')
    if (t.isBlank()) return ""
    return if ("://" in t) t else "https://$t"
}

private fun addressProblem(raw: String, type: SourceType): String? {
    val t = raw.trim()
    return when {
        t.isBlank() && type != SourceType.PLEX -> null
        t.startsWith("http://", ignoreCase = true) ->
            "Paper only connects over HTTPS. Use the server's https:// address (a reverse proxy or Tailscale can provide one)."
        else -> null
    }
}
