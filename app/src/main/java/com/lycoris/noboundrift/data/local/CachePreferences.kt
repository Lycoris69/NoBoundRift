package com.lycoris.noboundrift.data.local

import android.content.SharedPreferences
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CachePreferences @Inject constructor(private val prefs: SharedPreferences) {

    companion object {
        const val KEY_CACHE_SIZE = "cache_size_bytes"
        const val DEFAULT = 128L * 1024 * 1024
    }

    fun getCacheSizeBytes(): Long = prefs.getLong(KEY_CACHE_SIZE, DEFAULT)

    fun setCacheSizeBytes(bytes: Long) {
        prefs.edit().putLong(KEY_CACHE_SIZE, bytes).apply()
    }

    fun observeCacheSizeBytes(): Flow<Long> = prefs.observe(KEY_CACHE_SIZE) { getCacheSizeBytes() }
}
