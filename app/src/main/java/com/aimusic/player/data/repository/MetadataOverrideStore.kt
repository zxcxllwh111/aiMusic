package com.aimusic.player.data.repository

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private val Context.metadataOverrideDataStore by preferencesDataStore(name = "metadata_override")

/**
 * 联网匹配/手动补全得到的歌手与专辑（只影响 app 内展示与联网搜索，不改动源文件）
 */
@Serializable
data class MetadataOverride(
    val artist: String = "",
    val album: String = "",
) {
    val isEmpty: Boolean get() = artist.isBlank() && album.isBlank()
}

/**
 * 元信息覆盖表：mediaId -> {artist, album}
 *
 * 标题继续走 [TitleOverrideStore]，这里只放歌手/专辑，避免两处标题互相打架。
 */
class MetadataOverrideStore private constructor(context: Context) {

    private val dataStore = context.applicationContext.metadataOverrideDataStore
    private val json = Json { ignoreUnknownKeys = true }

    val overrides: Flow<Map<Long, MetadataOverride>> =
        dataStore.data.map { prefs -> decode(prefs[KEY]) }

    suspend fun meta(mediaId: Long): MetadataOverride? = decode(dataStore.data.first()[KEY])[mediaId]

    /** 设置歌手/专辑；两项都为空则清除 */
    suspend fun setMeta(mediaId: Long, artist: String?, album: String?) {
        dataStore.edit { prefs ->
            val map = decode(prefs[KEY]).toMutableMap()
            val value = MetadataOverride(artist?.trim().orEmpty(), album?.trim().orEmpty())
            if (value.isEmpty) map.remove(mediaId) else map[mediaId] = value
            prefs[KEY] = encode(map)
        }
    }

    /** 备份用：原样导出全部歌手/专辑覆盖 */
    suspend fun snapshot(): Map<Long, MetadataOverride> = decode(dataStore.data.first()[KEY])

    /** 备份恢复：合并写回（同 id 覆盖） */
    suspend fun restore(values: Map<Long, MetadataOverride>) {
        if (values.isEmpty()) return
        dataStore.edit { prefs -> prefs[KEY] = encode(decode(prefs[KEY]) + values) }
    }

    private fun decode(raw: String?): Map<Long, MetadataOverride> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            json.decodeFromString<Map<String, MetadataOverride>>(raw)
                .mapNotNull { (key, value) -> key.toLongOrNull()?.let { it to value } }
                .toMap()
        }.getOrDefault(emptyMap())
    }

    private fun encode(map: Map<Long, MetadataOverride>): String =
        json.encodeToString(map.mapKeys { it.key.toString() })

    companion object {
        private val KEY = stringPreferencesKey("overrides")

        @Volatile
        private var instance: MetadataOverrideStore? = null

        fun get(context: Context): MetadataOverrideStore =
            instance ?: synchronized(this) {
                instance ?: MetadataOverrideStore(context).also { instance = it }
            }
    }
}
