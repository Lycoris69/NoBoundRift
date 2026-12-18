package com.lycoris.noboundrift.data.local

import android.content.SharedPreferences
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

enum class LibraryLayout { GRID, LIST }

enum class LibrarySortOrder(val displayName: String) {
    CUSTOM("Custom"),
    TITLE("Title"),
    UPDATED("Last updated"),
    RATING("Rating"),
}

@Singleton
class LibraryPreferences @Inject constructor(private val prefs: SharedPreferences) {

    companion object {
        const val KEY_LIBRARY_LAYOUT = "library_layout"
        val DEFAULT = LibraryLayout.GRID

        const val KEY_GRID_COLUMNS = "library_grid_columns"
        const val KEY_SORT_ORDER = "library_sort_order"
        const val KEY_ROUNDED_COVERS = "library_rounded_covers"
        const val DEFAULT_GRID_COLUMNS = 3
        val DEFAULT_SORT = LibrarySortOrder.CUSTOM
        const val DEFAULT_ROUNDED = true
    }

    fun getLibraryLayout(): LibraryLayout = prefs.getEnum(KEY_LIBRARY_LAYOUT, DEFAULT)

    fun setLibraryLayout(layout: LibraryLayout) {
        prefs.edit().putString(KEY_LIBRARY_LAYOUT, layout.name).apply()
    }

    fun observeLibraryLayout(): Flow<LibraryLayout> = prefs.observe(KEY_LIBRARY_LAYOUT) { getLibraryLayout() }

    fun getGridColumns(): Int = prefs.getInt(KEY_GRID_COLUMNS, DEFAULT_GRID_COLUMNS).coerceIn(2, 5)
    fun setGridColumns(value: Int) { prefs.edit().putInt(KEY_GRID_COLUMNS, value.coerceIn(2, 5)).apply() }
    fun observeGridColumns(): Flow<Int> = prefs.observe(KEY_GRID_COLUMNS) { getGridColumns() }

    fun getSortOrder(): LibrarySortOrder = prefs.getEnum(KEY_SORT_ORDER, DEFAULT_SORT)

    fun setSortOrder(order: LibrarySortOrder) {
        prefs.edit().putString(KEY_SORT_ORDER, order.name).apply()
    }

    fun observeSortOrder(): Flow<LibrarySortOrder> = prefs.observe(KEY_SORT_ORDER) { getSortOrder() }

    fun isRoundedCovers(): Boolean = prefs.getBoolean(KEY_ROUNDED_COVERS, DEFAULT_ROUNDED)
    fun setRoundedCovers(rounded: Boolean) { prefs.edit().putBoolean(KEY_ROUNDED_COVERS, rounded).apply() }
    fun observeRoundedCovers(): Flow<Boolean> = prefs.observe(KEY_ROUNDED_COVERS) { isRoundedCovers() }
}
