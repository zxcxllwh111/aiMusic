package com.aimusic.player.data.remote.cloud

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import java.io.IOException

/** 青听「下架歌曲搜索」返回的网盘分享资源，不是可直接播放的歌曲。 */
@Serializable
data class RemovedMusic(
    val id: Long = 0L,
    val name: String = "",
    val artist: String = "",
    val quality: String = "",
    val duration: String = "",
    @SerialName("describe") val description: String = "",
    val download: String? = null,
    val download2: String? = null,
    val download3: String? = null,
) {
    val panLinks: List<PanLink>
        get() = listOf(
            PanLink("夸克网盘", download.orEmpty()),
            PanLink("UC网盘", download2.orEmpty()),
            PanLink("迅雷网盘", download3.orEmpty()),
        ).filter { it.url.startsWith("https://") || it.url.startsWith("http://") }
}

data class PanLink(val name: String, val url: String)

@Serializable
private data class RemovedMusicResponse(
    val status: String = "",
    val data: List<RemovedMusic> = emptyList(),
    val msg: String = "",
    val message: String = "",
)

class RemovedMusicService(
    private val baseUrl: String = "https://music.haitangw.cc/test.php",
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    suspend fun latest(): List<RemovedMusic> = request("action" to "latest")

    suspend fun search(keyword: String): List<RemovedMusic> {
        val query = keyword.trim()
        require(query.isNotEmpty()) { "请输入歌曲名或歌手" }
        return request("keyword" to query)
    }

    private suspend fun request(vararg parameters: Pair<String, String>): List<RemovedMusic> =
        withContext(Dispatchers.IO) {
            val url = baseUrl.toHttpUrl().newBuilder().apply {
                parameters.forEach { (key, value) -> addQueryParameter(key, value) }
            }.build()
            val body = client.newCall(Request.Builder().url(url).get().build()).execute().use { response ->
                if (!response.isSuccessful) throw IOException("服务返回 HTTP ${response.code}")
                response.body?.string().orEmpty()
            }
            val result = try {
                json.decodeFromString<RemovedMusicResponse>(body)
            } catch (e: Exception) {
                throw IOException("网盘搜索返回了无法识别的内容", e)
            }
            if (result.status != "success") {
                throw IOException(result.msg.ifBlank { result.message }.ifBlank { "网盘搜索暂时不可用，请稍后再试" })
            }
            result.data
        }
}
