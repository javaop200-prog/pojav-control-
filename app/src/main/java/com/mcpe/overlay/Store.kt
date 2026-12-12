package com.mcpe.overlay

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.ds by preferencesDataStore("mcpe_overlay")
private val KEY = stringPreferencesKey("state")

object Store {
    fun flow(c: Context): Flow<AppState> = c.applicationContext.ds.data.map { p ->
        p[KEY]?.let { runCatching { parseState(it) }.getOrNull() } ?: Defaults.state()
    }

    suspend fun save(c: Context, s: AppState) = saveRaw(c, s.toJson())
    suspend fun saveRaw(c: Context, j: String) { c.applicationContext.ds.edit { it[KEY] = j } }
}
