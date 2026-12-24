package com.aimusic.player.data.repository

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

private val Context.titleOverrideDataStore by preferencesDataStore(name = "title_override")

/**
 * 歌曲显示名覆盖表（只影响 app 内展示与联网搜索，不改动源文件）
 */
class TitleOverrideStore private constructor(context: Context) {

    private val dataStore = context.applicationContext.titleOverrideDataStore
    private val json = Json { ignoreUnknownKeys = true }

    val overrides: Flow<Map<Long, String>> = dataStore.data.map { prefs -> decode(prefs[KEY]) }

    suspend fun title(mediaId: Long): String? = decode(dataStore.data.first()[KEY])[mediaId]

    /** 设置自定义标题；传空则清除（恢复原文件名） */
    suspend fun setTitle(mediaId: Long, title: String?) {
        dataStore.edit { prefs ->
            val map = decode(prefs[KEY]).toMutableMap()
            val trimmed = title?.trim().orEmpty()
            if (trimmed.isEmpty()) map.remove(mediaId) else map[mediaId] = trimmed
            prefs[KEY] = encode(map)
        }
    }

    /** 备份用：原样导出全部自定义标题 */
    suspend fun snapshot(): Map<Long, String> = decode(dataStore.data.first()[KEY])

    /** 备份恢复：合并写回（同 id 覆盖） */
    suspend fun restore(values: Map<Long, String>) {
        if (values.isEmpty()) return
        dataStore.edit { prefs -> prefs[KEY] = encode(decode(prefs[KEY]) + values) }
    }

    private fun decode(raw: String?): Map<Long, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            json.decodeFromString<Map<String, String>>(raw)
                .mapNotNull { (key, value) -> key.toLongOrNull()?.let { it to value } }
                .toMap()
        }.getOrDefault(emptyMap())
    }

    private fun encode(map: Map<Long, String>): String =
        json.encodeToString(map.mapKeys { it.key.toString() })

    companion object {
        private val KEY = stringPreferencesKey("overrides")

        @Volatile
        private var instance: TitleOverrideStore? = null

        fun get(context: Context): TitleOverrideStore =
            instance ?: synchronized(this) {
                instance ?: TitleOverrideStore(context).also { instance = it }
            }
    }
}
