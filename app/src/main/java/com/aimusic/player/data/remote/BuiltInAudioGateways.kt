package com.aimusic.player.data.remote

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * 内置直链解析网关集合（均无需 WebView / JS 引擎，直接返回未加密音频直链，试听与下载共用）：
 * - [resolveNianxin]：念心（tx / wy / kg，tx/wy 通过 GET 302 Location 直接出真 FLAC/MP3）
 * - [resolveKuwoOfficial]：酷我官方免签接口（kw，支持 2000k FLAC）
 * - [resolveAya]：AYA 聚合接口（wy / kw / kg，POST JSON 直接出链）
 * - [resolveXinghai]：星海 v3.2 令牌网关（wy / kw / kg，主备双节点 + 自动续期 Token）
 *
 * 青听网关因带有独立主备线路测速与 HMAC 鉴权，仍保留在 [QingTingGateway]。
 */
object BuiltInAudioGateways {

    private const val PREFS_NAME = "builtin_audio_gateways"
    private const val KEY_XH_DEVICE_ID = "xh_device_id"

    private const val XINGHAI_PRIMARY = "https://yy1.zddyr.top"
    private const val XINGHAI_BACKUP = "https://yy.zddyr.top"
    private const val XINGHAI_CLIENT = "XingHaiMusicSource/v3.2.19 (Android)"
    private const val XINGHAI_TOKEN_TTL_MS = 4 * 60 * 1000L

    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    /** 普通请求客户端（自动跟随重定向） */
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    /** 不自动跟随重定向的客户端：供念心 GET 拿 302 Location 直链（不能用 HEAD，会 503） */
    private val noRedirectClient = client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val xinghaiTokenMutex = Mutex()

    @Volatile
    private var xinghaiToken: String? = null

    @Volatile
    private var xinghaiTokenAtMs: Long = 0L

    // region 1. 念心（tx / wy / kg）

    /**
     * 念心网关（`mcp.nianxinxz.com/share/ceshi/`）。
     *
     * 注意事项（实测验证）：
     * - `tx.php` / `wy.php` 必须发 `GET`（`HEAD` 会 503），且 `type` 固定为 `mp3`——实际音质由 `level` 控制
     *   （`lossless` 会 302 到真 FLAC）；
     * - `kg.php` 返回 JSON `{code: 200, url: "..."}`，`url` 为 `"None"` 表示无资源。
     */
    suspend fun resolveNianxin(
        platform: String,
        songId: String,
        qualities: List<String>,
    ): Result<String> = withContext(Dispatchers.IO) {
        if (songId.isBlank()) return@withContext Result.failure(IllegalStateException("缺少歌曲 id"))
        if (platform !in setOf("tx", "wy", "kg")) {
            return@withContext Result.failure(IllegalStateException("念心不支持 $platform 平台"))
        }
        val levels = qualities.map(::toNianxinLevel).distinct()
        var lastError: String? = null
        for (level in levels) {
            val attempt = runCatching {
                when (platform) {
                    "tx", "wy" -> {
                        val endpoint = "https://mcp.nianxinxz.com/share/ceshi/$platform.php" +
                            "?id=${enc(songId)}&level=${enc(level)}&type=mp3"
                        fetchRedirectOrJsonUrl(endpoint)
                    }
                    "kg" -> {
                        val hash = songId.uppercase().trim()
                        val endpoint = "https://mcp.nianxinxz.com/share/ceshi/kg.php" +
                            "?hash=${enc(hash)}&level=${enc(level)}"
                        fetchJsonUrl(endpoint, mapOf("User-Agent" to "Mozilla/5.0"))
                    }
                    else -> error("不支持的平台 $platform")
                }
            }
            attempt.getOrNull()?.let { return@withContext Result.success(it) }
            lastError = attempt.exceptionOrNull()?.message ?: lastError
        }
        Result.failure(IllegalStateException(lastError ?: "念心没有返回直链"))
    }

    private fun toNianxinLevel(quality: String): String = when (quality.lowercase()) {
        "flac", "lossless", "flac24bit", "hires" -> "lossless"
        "320k", "exhigh" -> "exhigh"
        else -> "standard"
    }

    /** 念心 tx/wy：关闭重定向发 GET，302 取 Location；200 则按 JSON/纯文本兜底 */
    private fun fetchRedirectOrJsonUrl(endpoint: String): String {
        val req = Request.Builder()
            .url(endpoint)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
            .header("Accept", "*/*")
            .build()
        noRedirectClient.newCall(req).execute().use { resp ->
            if (resp.code in 300..399) {
                val loc = resp.header("Location")?.trim()
                val valid = normalizeAudioUrl(loc)
                if (valid != null) return valid
                error("重定向地址无效（${loc?.take(60) ?: "空"}）")
            }
            val body = resp.body.string().trim()
            if (!resp.isSuccessful) {
                error("HTTP ${resp.code}")
            }
            extractUrlFromPayload(body)?.let { return it }
            error("未返回有效直链")
        }
    }

    // endregion

    // region 2. 酷我官方免签接口（kw）

    /**
     * 酷我官方免签接口（`nmobi.kuwo.cn/mobi.s`），支持 2000k FLAC / 320k / 128k。
     */
    suspend fun resolveKuwoOfficial(
        platform: String,
        songId: String,
        qualities: List<String>,
    ): Result<String> = withContext(Dispatchers.IO) {
        if (platform != "kw") {
            return@withContext Result.failure(IllegalStateException("酷我官方仅支持酷我平台"))
        }
        val rid = songId.removePrefix("MUSIC_").removePrefix("kw_").trim()
        if (rid.isBlank()) return@withContext Result.failure(IllegalStateException("缺少酷我歌曲 id"))
        val bitrates = qualities.map(::toKuwoBitrate).distinct()
        var lastError: String? = null
        for (br in bitrates) {
            val attempt = runCatching {
                val url = "http://nmobi.kuwo.cn/mobi.s?f=web&user=0" +
                    "&source=kwplayerhd_ar_4.3.0.8_tianbao_T1A_qirui.apk" +
                    "&type=convert_url_with_sign&rid=${enc(rid)}&br=${enc(br)}"
                fetchJsonUrl(
                    url,
                    mapOf(
                        "User-Agent" to "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36",
                        "Accept" to "application/json",
                    ),
                )
            }
            attempt.getOrNull()?.let { return@withContext Result.success(it) }
            lastError = attempt.exceptionOrNull()?.message ?: lastError
        }
        Result.failure(IllegalStateException(lastError ?: "酷我官方没有返回直链"))
    }

    private fun toKuwoBitrate(quality: String): String = when (quality.lowercase()) {
        "flac", "lossless", "flac24bit", "hires" -> "2000kflac"
        "320k", "exhigh" -> "320kmp3"
        else -> "128kmp3"
    }

    // endregion

    // region 3. AYA 聚合接口（wy / kw / kg）

    /**
     * AYA 公开接口（`POST https://c.wwwweb.top/music/url`），支持 wy / kw / kg。
     */
    suspend fun resolveAya(
        platform: String,
        songId: String,
        qualities: List<String>,
    ): Result<String> = withContext(Dispatchers.IO) {
        if (platform !in setOf("wy", "kw", "kg")) {
            return@withContext Result.failure(IllegalStateException("AYA 不支持 $platform 平台"))
        }
        val cleanId = when (platform) {
            "kg" -> songId.uppercase().trim()
            "kw" -> songId.removePrefix("MUSIC_").removePrefix("kw_").trim()
            else -> songId.trim()
        }
        if (cleanId.isBlank()) return@withContext Result.failure(IllegalStateException("缺少歌曲 id"))
        val qList = qualities.map(::toLxQuality).distinct()
        var lastError: String? = null
        for (q in qList) {
            val attempt = runCatching {
                val payload = buildJsonObject {
                    put("source", platform)
                    put("musicId", cleanId)
                    put("quality", q)
                }.toString()
                val req = Request.Builder()
                    .url("https://c.wwwweb.top/music/url")
                    .post(payload.toRequestBody(JSON_MEDIA))
                    .header("User-Agent", "lx-music-desktop/2.10.1")
                    .header("Accept", "application/json")
                    .build()
                client.newCall(req).execute().use { resp ->
                    val body = resp.body.string().trim()
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    extractUrlFromPayload(body) ?: error(extractErrorMessage(body) ?: "未返回直链")
                }
            }
            attempt.getOrNull()?.let { return@withContext Result.success(it) }
            lastError = attempt.exceptionOrNull()?.message ?: lastError
        }
        Result.failure(IllegalStateException(lastError ?: "AYA 没有返回直链"))
    }

    // endregion

    // region 4. 星海 v3.2（wy / kw / kg）

    /**
     * 星海音乐源（`yy1.zddyr.top` 主 / `yy.zddyr.top` 备），使用服务端签发的 5 分钟匿名 Token。
     */
    suspend fun resolveXinghai(
        context: Context,
        platform: String,
        songId: String,
        candidate: SongCandidate,
        qualities: List<String>,
    ): Result<String> = withContext(Dispatchers.IO) {
        val xhSource = when (platform) {
            "wy" -> "netease"
            "kw" -> "kw"
            "kg" -> "kg"
            else -> return@withContext Result.failure(IllegalStateException("星海不支持 $platform 平台"))
        }
        val cleanId = when (platform) {
            "kg" -> songId.uppercase().trim()
            "kw" -> songId.removePrefix("MUSIC_").removePrefix("kw_").trim()
            else -> songId.trim()
        }
        if (cleanId.isBlank()) return@withContext Result.failure(IllegalStateException("缺少歌曲 id"))

        val qList = qualities.map(::toLxQuality).distinct()
        var lastError: String? = null
        for (q in qList) {
            val attempt = runCatching {
                var token = ensureXinghaiToken(context, force = false)
                var result = queryXinghaiOnce(xhSource, cleanId, candidate, q, token)
                if (result.tokenMismatch) {
                    token = ensureXinghaiToken(context, force = true)
                    result = queryXinghaiOnce(xhSource, cleanId, candidate, q, token)
                }
                result.url ?: error(result.error ?: "星海未返回直链")
            }
            attempt.getOrNull()?.let { return@withContext Result.success(it) }
            lastError = attempt.exceptionOrNull()?.message ?: lastError
        }
        Result.failure(IllegalStateException(lastError ?: "星海没有返回直链"))
    }

    private data class XinghaiReply(
        val url: String? = null,
        val tokenMismatch: Boolean = false,
        val error: String? = null,
    )

    private fun queryXinghaiOnce(
        xhSource: String,
        cleanId: String,
        candidate: SongCandidate,
        quality: String,
        token: String,
    ): XinghaiReply {
        val params = buildString {
            append("source=").append(enc(xhSource))
            append("&quality=").append(enc(quality))
            append("&songmid=").append(enc(cleanId))
            if (xhSource == "kg") {
                append("&hash=").append(enc(cleanId))
                append("&mainHash=").append(enc(cleanId))
                append("&albumId=")
            }
            if (candidate.name.isNotBlank()) append("&name=").append(enc(candidate.name))
            if (candidate.artist.isNotBlank()) append("&singer=").append(enc(candidate.artist))
            if (candidate.album.isNotBlank()) append("&albumName=").append(enc(candidate.album))
        }
        val headers = mapOf(
            "User-Agent" to "lx-music",
            "X-Client" to XINGHAI_CLIENT,
            "X-Token" to token,
            "Accept" to "application/json",
        )
        var lastErr: String? = null
        for (base in listOf(XINGHAI_PRIMARY, XINGHAI_BACKUP)) {
            val body = runCatching { getText("$base/lx/api/?$params", headers) }
                .onFailure { lastErr = it.message }
                .getOrNull() ?: continue
            val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            if (root == null) {
                lastErr = "响应无法解析"
                continue
            }
            val auth = root["auth"] as? JsonObject
            val mismatch = auth?.get("tk_mismatch")?.jsonPrimitive?.booleanOrNull == true ||
                auth?.get("device_id")?.jsonPrimitive?.contentOrNull == "untrusted-token"
            if (mismatch) return XinghaiReply(tokenMismatch = true, error = "令牌失效")

            val code = root["code"]?.jsonPrimitive?.intOrNull ?: -1
            val rawUrl = root["url"]?.jsonPrimitive?.contentOrNull
            if (code == 200) {
                val valid = normalizeAudioUrl(rawUrl)
                if (valid != null) return XinghaiReply(url = valid)
            }
            lastErr = root["msg"]?.jsonPrimitive?.contentOrNull
                ?: root["message"]?.jsonPrimitive?.contentOrNull
                ?: "code=$code"
        }
        return XinghaiReply(error = lastErr ?: "星海节点无响应")
    }

    private suspend fun ensureXinghaiToken(context: Context, force: Boolean): String {
        val now = System.currentTimeMillis()
        if (!force) {
            val cached = xinghaiToken
            if (!cached.isNullOrBlank() && now - xinghaiTokenAtMs < XINGHAI_TOKEN_TTL_MS) {
                return cached
            }
        }
        return xinghaiTokenMutex.withLock {
            val againNow = System.currentTimeMillis()
            if (!force) {
                val cached = xinghaiToken
                if (!cached.isNullOrBlank() && againNow - xinghaiTokenAtMs < XINGHAI_TOKEN_TTL_MS) {
                    return@withLock cached
                }
            }
            val deviceId = xinghaiDeviceId(context)
            val headers = mapOf(
                "User-Agent" to "lx-music",
                "X-Client" to XINGHAI_CLIENT,
                "Accept" to "application/json",
            )
            var lastErr: String? = null
            for (base in listOf(XINGHAI_PRIMARY, XINGHAI_BACKUP)) {
                val text = runCatching {
                    getText("$base/lx/api/token.php?device_id=${enc(deviceId)}", headers)
                }.onFailure { lastErr = it.message }.getOrNull() ?: continue
                val tk = runCatching {
                    json.parseToJsonElement(text).jsonObject["data"]
                        ?.jsonObject?.get("token")?.jsonPrimitive?.contentOrNull
                }.getOrNull()
                if (!tk.isNullOrBlank()) {
                    xinghaiToken = tk
                    xinghaiTokenAtMs = System.currentTimeMillis()
                    return@withLock tk
                }
            }
            error("获取星海令牌失败（${lastErr ?: "无响应"}）")
        }
    }

    private fun xinghaiDeviceId(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.getString(KEY_XH_DEVICE_ID, null)?.takeIf { it.isNotBlank() }?.let { return it }
        val created = "lx-and-" + UUID.randomUUID().toString().replace("-", "").take(12)
        prefs.edit().putString(KEY_XH_DEVICE_ID, created).apply()
        return created
    }

    // endregion

    // region 共用辅助

    private fun toLxQuality(quality: String): String = when (quality.lowercase()) {
        "flac", "lossless", "flac24bit", "hires" -> "flac"
        "320k", "exhigh" -> "320k"
        else -> "128k"
    }

    private fun fetchJsonUrl(url: String, headers: Map<String, String>): String {
        val body = getText(url, headers)
        return extractUrlFromPayload(body) ?: error(extractErrorMessage(body) ?: "未返回直链")
    }

    private fun getText(url: String, headers: Map<String, String>): String {
        val builder = Request.Builder().url(url)
        headers.forEach { (k, v) -> builder.header(k, v) }
        client.newCall(builder.build()).execute().use { resp ->
            val text = resp.body.string().trim()
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            return text
        }
    }

    private fun extractUrlFromPayload(body: String): String? {
        if (body.isBlank()) return null
        if (body.startsWith("http://") || body.startsWith("https://")) {
            return normalizeAudioUrl(body)
        }
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val direct = root["url"]?.jsonPrimitive?.contentOrNull
        normalizeAudioUrl(direct)?.let { return it }
        val data = root["data"]
        if (data is JsonObject) {
            val candidates = listOf("url", "play_url", "playUrl", "play_backup_url")
            for (field in candidates) {
                normalizeAudioUrl(data[field]?.jsonPrimitive?.contentOrNull)?.let { return it }
            }
        } else {
            val dataStr = runCatching { data?.jsonPrimitive?.contentOrNull }.getOrNull()
            normalizeAudioUrl(dataStr)?.let { return it }
        }
        return null
    }

    private fun extractErrorMessage(body: String): String? {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        return root["message"]?.jsonPrimitive?.contentOrNull
            ?: root["msg"]?.jsonPrimitive?.contentOrNull
    }

    /** 校验并规范化音频直链，拦截已知试听片段（如 QQ 的 RS02 30 秒试听） */
    private fun normalizeAudioUrl(raw: String?): String? {
        val trimmed = raw?.trim()?.takeIf { it.isNotBlank() } ?: return null
        if (trimmed.equals("None", ignoreCase = true) || trimmed.equals("null", ignoreCase = true)) {
            return null
        }
        val withScheme = when {
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("http://", ignoreCase = true) -> "https://" + trimmed.substring(7)
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            else -> return null
        }
        if (isPreviewUrl(withScheme)) return null
        return withScheme
    }

    private fun isPreviewUrl(url: String): Boolean {
        // QQ 音乐试听文件名以 RS02 开头，仅 28kbps 试听片段
        return url.contains("/RS02", ignoreCase = true) ||
            url.contains("preview=1", ignoreCase = true)
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    // endregion
}
