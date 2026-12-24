package com.aimusic.player.data.repository

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.aimusic.player.data.remote.MusicSource
import kotlinx.coroutines.flow.first

private val Context.sourceIdDataStore by preferencesDataStore(name = "source_match")

/**
 * 本地歌曲 → 音源侧歌曲 id 的映射（重命名/元数据匹配用）。
 *
 * 网易云是数字歌曲 id，QQ 音乐是 songmid，统一按字符串存，
 * 键是 `"<音源>_<mediaId>"`，所以不同音源互不覆盖。
 */
class SourceIdStore private constructor(context: Context) {

    private val dataStore = context.applicationContext.sourceIdDataStore

    private fun key(source: MusicSource, mediaId: Long) =
        stringPreferencesKey("${source.name}_${MATCH_VERSION}_$mediaId")

    suspend fun get(source: MusicSource, mediaId: Long): String? =
        dataStore.data.first()[key(source, mediaId)]

    suspend fun put(source: MusicSource, mediaId: Long, id: String) {
        dataStore.edit { it[key(source, mediaId)] = id }
    }

    /** 清除该歌曲在所有音源下的映射（改名后需要重新匹配） */
    suspend fun clearAll(mediaId: Long) {
        dataStore.edit { prefs ->
            MusicSource.entries.forEach { prefs.remove(key(it, mediaId)) }
        }
    }

    /** 备份用：原样导出所有键值对（键里带着匹配版本号，别在这里解释它） */
    suspend fun snapshot(): Map<String, String> =
        dataStore.data.first().asMap().mapNotNull { (key, value) ->
            (value as? String)?.let { key.name to it }
        }.toMap()

    /** 备份恢复：按原键写回 */
    suspend fun restore(values: Map<String, String>) {
        if (values.isEmpty()) return
        dataStore.edit { prefs ->
            values.forEach { (name, value) -> prefs[stringPreferencesKey(name)] = value }
        }
    }

    companion object {
        /**
         * 匹配算法版本：改动过「本地歌 → 音源 id」的匹配逻辑时递增，
         * 旧版本缓存下来的错误 id 会自动失效（旧 key 留在文件里但不再被读取）。
         */
        private const val MATCH_VERSION = "v2"

        @Volatile
        private var instance: SourceIdStore? = null

        fun get(context: Context): SourceIdStore =
            instance ?: synchronized(this) {
                instance ?: SourceIdStore(context).also { instance = it }
            }
    }
}
