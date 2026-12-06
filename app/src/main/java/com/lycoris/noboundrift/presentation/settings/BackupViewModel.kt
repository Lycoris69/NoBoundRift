package com.lycoris.noboundrift.presentation.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lycoris.noboundrift.data.backup.BackupInfo
import com.lycoris.noboundrift.data.backup.BackupManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class BackupUiState(
    val includeDownloads: Boolean = false,
    val downloadsSizeBytes: Long = 0L,
    /** Non-null while a backup / restore runs: the label shown next to the spinner. */
    val busyLabel: String? = null,
    val message: String? = null,
    /** Backup picked for restore, waiting for the user's confirmation. */
    val pendingRestore: Pair<Uri, BackupInfo>? = null,
    /** Set once a restore finished: the screen restarts the app. */
    val restartRequired: Boolean = false,
)

@HiltViewModel
class BackupViewModel @Inject constructor(
    private val backupManager: BackupManager,
) : ViewModel() {

    private val _uiState = MutableStateFlow(BackupUiState())
    val uiState: StateFlow<BackupUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val size = runCatching { backupManager.downloadsSizeBytes() }.getOrDefault(0L)
            _uiState.update { it.copy(downloadsSizeBytes = size) }
        }
    }

    fun setIncludeDownloads(include: Boolean) = _uiState.update { it.copy(includeDownloads = include) }

    fun dismissMessage() = _uiState.update { it.copy(message = null) }

    fun createBackup(target: Uri) {
        val include = _uiState.value.includeDownloads
        runBusy("Creating backup…") {
            backupManager.export(target, include)
            "Backup saved" + if (include) " (with downloaded chapters)" else ""
        }
    }

    /** Step 1 of restore: read the manifest and ask the user to confirm. */
    fun pickRestore(source: Uri) {
        runBusy("Reading backup…") {
            val info = backupManager.inspect(source)
            _uiState.update { it.copy(pendingRestore = source to info) }
            null
        }
    }

    fun cancelRestore() = _uiState.update { it.copy(pendingRestore = null) }

    /** Step 2 of restore: replace the data. The screen restarts the app afterwards. */
    fun confirmRestore() {
        val (uri, _) = _uiState.value.pendingRestore ?: return
        _uiState.update { it.copy(pendingRestore = null) }
        runBusy("Restoring…") {
            backupManager.restore(uri)
            _uiState.update { it.copy(restartRequired = true) }
            null
        }
    }

    private fun runBusy(label: String, block: suspend () -> String?) {
        if (_uiState.value.busyLabel != null) return
        _uiState.update { it.copy(busyLabel = label, message = null) }
        viewModelScope.launch {
            val message = try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "Failed: ${e.message ?: e.javaClass.simpleName}"
            }
            _uiState.update { it.copy(busyLabel = null, message = message) }
        }
    }
}
