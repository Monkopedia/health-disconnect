package com.monkopedia.healthdisconnect

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

val Context.entriesExportDataStore by preferencesDataStore("entries_export")

/**
 * Whether the raw entries export adds the per-sample `Samples` column. Off by default: a long
 * workout's samples overflow the cell limits of common spreadsheet apps (#129).
 */
fun Context.includeRawSamplesFlow(): Flow<Boolean> =
    entriesExportDataStore.data.map { prefs -> prefs[INCLUDE_RAW_SAMPLES] ?: false }

suspend fun Context.setIncludeRawSamples(include: Boolean) {
    entriesExportDataStore.edit { prefs -> prefs[INCLUDE_RAW_SAMPLES] = include }
}

private val INCLUDE_RAW_SAMPLES = booleanPreferencesKey("include_raw_samples")
