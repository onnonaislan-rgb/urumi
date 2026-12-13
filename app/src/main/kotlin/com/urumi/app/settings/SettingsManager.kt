package com.urumi.app.settings

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.urumi.core.settings.AppSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private val Context.dataStore by preferencesDataStore("urumi")

class SettingsManager(private val context: Context, private val scope: CoroutineScope) {
    private val key = stringPreferencesKey("settings")
    private val flow = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = flow.asStateFlow()
    val current: AppSettings get() = flow.value
    private val loaded = CompletableDeferred<Unit>()

    init {
        scope.launch {
            val stored = runCatching { context.dataStore.data.first()[key] }.getOrNull()
            flow.value = AppSettings.fromJson(stored)
            loaded.complete(Unit)
        }
    }

    suspend fun awaitLoaded() = loaded.await()

    fun update(change: (AppSettings) -> AppSettings) {
        val next = change(flow.value).sanitized()
        flow.value = next
        scope.launch { runCatching { context.dataStore.edit { it[key] = next.toJson() } } }
    }
}
