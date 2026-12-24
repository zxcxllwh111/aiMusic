package com.aimusic.player.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.searchHistoryDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "search_history",
)

/**
 * 在线搜索历史仓库（独立 DataStore，不影响应用设置导入/导出）。
 *
 * 规则：去重（不区分大小写）、最近搜过的置顶、最多保留 [MAX_ITEMS] 条。
 */
class SearchHistoryRepository private constructor(private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true }

    val history: Flow<List<String>> = context.searchHistoryDataStore.data.map { prefs ->
        decode(prefs[KEY_HISTORY])
    }

    suspend fun add(query: String) {
        val cleaned = query.trim()
        if (cleaned.isEmpty()) return
        context.searchHistoryDataStore.edit { prefs ->
            val current = decode(prefs[KEY_HISTORY])
            val updated = buildList {
                add(cleaned)
                current.forEach { existing ->
                    if (!existing.equals(cleaned, ignoreCase = true) && size < MAX_ITEMS) {
                        add(existing)
                    }
                }
            }
            prefs[KEY_HISTORY] = json.encodeToString(updated)
        }
    }

    suspend fun remove(query: String) {
        context.searchHistoryDataStore.edit { prefs ->
            val updated = decode(prefs[KEY_HISTORY]).filterNot { it == query }
            prefs[KEY_HISTORY] = json.encodeToString(updated)
        }
    }

    suspend fun clear() {
        context.searchHistoryDataStore.edit { prefs ->
            prefs.remove(KEY_HISTORY)
        }
    }

    private fun decode(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())
    }

    companion object {
        private val KEY_HISTORY = stringPreferencesKey("history_items")
        private const val MAX_ITEMS = 20

        @Volatile
        private var instance: SearchHistoryRepository? = null

        fun get(context: Context): SearchHistoryRepository =
            instance ?: synchronized(this) {
                instance ?: SearchHistoryRepository(context.applicationContext).also { instance = it }
            }
    }
}
