package com.lycoris.noboundrift.data.local

import android.content.SharedPreferences
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/** Emits [read] now and again whenever [key] changes. */
fun <T> SharedPreferences.observe(key: String, read: () -> T): Flow<T> = callbackFlow {
    trySend(read())
    val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, changed ->
        if (changed == key) trySend(read())
    }
    registerOnSharedPreferenceChangeListener(listener)
    awaitClose { unregisterOnSharedPreferenceChangeListener(listener) }
}.distinctUntilChanged()

/** Enum stored by name; unknown or missing values give [default]. */
inline fun <reified T : Enum<T>> SharedPreferences.getEnum(key: String, default: T): T =
    getString(key, null)?.let { name -> enumValues<T>().firstOrNull { it.name == name } } ?: default
