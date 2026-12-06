package com.lycoris.noboundrift.presentation.settings

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lycoris.noboundrift.MainActivity
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.system.exitProcess

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsBackupScreen(
    onBack: () -> Unit,
    viewModel: BackupViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val busy = uiState.busyLabel != null

    val createLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri -> uri?.let(viewModel::createBackup) }
    val openLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let(viewModel::pickRestore) }

    // After a restore the Room database is closed and the data replaced underneath the running
    // app: relaunch from scratch so every singleton reloads the restored data.
    LaunchedEffect(uiState.restartRequired) {
        if (!uiState.restartRequired) return@LaunchedEffect
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        context.startActivity(intent)
        exitProcess(0)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Backup & restore") },
                navigationIcon = {
                    IconButton(onClick = onBack, enabled = !busy) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                text = "A backup is a single .zip file with your library, reading progress, " +
                    "download list and all settings. Save it outside the app (Downloads, Drive…) " +
                    "so it survives uninstalling, then restore it after reinstalling.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )

            ListItem(
                headlineContent = { Text("Include downloaded chapters") },
                supportingContent = {
                    Text("Adds ${formatSize(uiState.downloadsSizeBytes)} — the backup can get large")
                },
                trailingContent = {
                    Switch(
                        checked = uiState.includeDownloads,
                        onCheckedChange = viewModel::setIncludeDownloads,
                        enabled = !busy,
                    )
                },
                modifier = Modifier.clickable(enabled = !busy) {
                    viewModel.setIncludeDownloads(!uiState.includeDownloads)
                },
            )
            ListItem(
                leadingContent = { Icon(Icons.Default.Backup, contentDescription = null) },
                headlineContent = { Text("Create backup") },
                supportingContent = { Text("Choose where to save the .zip file") },
                modifier = Modifier.clickable(enabled = !busy) {
                    val stamp = SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.ROOT).format(Date())
                    createLauncher.launch("NoBoundRift-backup-$stamp.zip")
                },
            )
            HorizontalDivider()
            ListItem(
                leadingContent = { Icon(Icons.Default.Restore, contentDescription = null) },
                headlineContent = { Text("Restore backup") },
                supportingContent = { Text("Replaces current data, then restarts the app") },
                modifier = Modifier.clickable(enabled = !busy) {
                    openLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                },
            )

            if (busy) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
                    Text(uiState.busyLabel.orEmpty())
                }
            }
            uiState.message?.let { message ->
                Text(
                    text = message,
                    color = if (message.startsWith("Failed")) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(16.dp)
                        .clickable(onClick = viewModel::dismissMessage),
                )
            }
        }
    }

    uiState.pendingRestore?.let { (_, info) ->
        AlertDialog(
            onDismissRequest = viewModel::cancelRestore,
            title = { Text("Restore this backup?") },
            text = {
                val date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                    .format(Date(info.createdAt))
                Text(
                    "Created $date with app v${info.appVersion}" +
                        (if (info.includesDownloads) ", including downloaded chapters." else ", without downloaded chapters.") +
                        "\n\nYour current library, reading progress, settings" +
                        (if (info.includesDownloads) " and downloads" else "") +
                        " will be replaced. Running downloads are cancelled and the app restarts."
                )
            },
            confirmButton = { TextButton(onClick = viewModel::confirmRestore) { Text("Restore") } },
            dismissButton = { TextButton(onClick = viewModel::cancelRestore) { Text("Cancel") } },
        )
    }
}

private fun formatSize(bytes: Long): String = when {
    bytes >= 1L shl 30 -> "%.1f GB".format(bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> "%.1f MB".format(bytes / (1L shl 20).toDouble())
    bytes >= 1L shl 10 -> "%.0f KB".format(bytes / (1L shl 10).toDouble())
    else -> "$bytes B"
}
