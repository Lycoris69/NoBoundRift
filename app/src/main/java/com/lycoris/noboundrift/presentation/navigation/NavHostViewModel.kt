package com.lycoris.noboundrift.presentation.navigation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lycoris.noboundrift.data.local.AppearancePreferences
import com.lycoris.noboundrift.data.local.SourcePreferences
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
class NavHostViewModel @Inject constructor(
    appearancePreferences: AppearancePreferences,
    private val sourcePreferences: SourcePreferences,
) : ViewModel() {

    val hideBottomBarLabels: StateFlow<Boolean> = appearancePreferences
        .observeHideBottomBarLabels()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppearancePreferences.DEFAULT_HIDE_LABELS)

    /** Switch the active Browse source without navigating — caller handles nav. */
    fun switchToSource(sourceId: Long) {
        sourcePreferences.setSelectedSourceId(sourceId)
    }
}
