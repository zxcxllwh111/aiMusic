package com.aimusic.player.data.remote

import android.content.Context
import com.aimusic.player.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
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
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * 青听音乐（com.qingmusic.changqing 1.4.0）的播放直链网关。
 *
 * ## 这是个什么东西
 * 青听的「音源」是公开的线路表（`13413.kstore.vip/QingMusic/music.json`），但播放地址
 * 不在线路表里、也不在它自己的原生模块里——它走自建网关：
 *
 * ```
 * POST {base}/v1/music/resolve-url   body {"source":"wy","rid":"1974443814","level":"lossless"}
 *   → {"code":0,"message":"ok","data":{"url":"https://...flac"},"traceId":"..."}
 * ```
 *
 * 网关用 HMAC 签名 + 匿名票据（`uid:""` 也放行），签名算法在它的 Hermes bundle 里
 * （`bundle.js:346071` 附近），2026-10-26 已在本机逐档实测通过。
 *
 * ## 为什么单独成类、还要失败得这么"轻"
 * 它是**别人家的服务器**：随时可能改签名、收紧匿名票据、限流甚至关停。所以：
 * - 只做「解析直链」这一件事，搜索/歌词/封面一律走爱音乐自己的 provider；
 * - 任何失败都必须抛出可读原因，由 ResolveChain 决定要不要继续降级；
 * - 主备两条线路，主线路失败自动换备；
 * - 密钥/域名写死在这里，换线路只需要改这一个文件的三个常量。
 *
 * ## 已知限制
 * 响应可能带 `need_decrypt:true`（CENC 加密流）——青听靠 `libqingmusic-cenc.so` 解密，
 * 爱音乐没有对应解密器，遇到这种曲目直接报错跳过，绝不把加密流当音频交给 ExoPlayer。
 */
object QingTingGateway {

    /** 主线路（青听实际在用的那台） */
    const val PRIMARY_BASE = "https://musicserver.haitangw.cc/v1"

    /** 备用线路（青听设置页里的「备用线路」） */
    const val BACKUP_BASE = "https://qt.haitangw.net/v1"

    /** 两条线路的实测结果（设置页「测速」用） */
    data class LineSpeed(
        val base: String,
        val primary: Boolean,
        val ok: Boolean,
        val latencyMs: Long,
        val detail: String = "",
    )

    /** 网关解析结果 */
    data class Audio(
        val url: String,
        val format: String? = null,
        val bitrate: Int = 0,
        /** 恒为 false：加密流在 [resolve] 里就被拒了，不会传到这里 */
        val needDecrypt: Boolean = false,
        val playbackMode: String? = null,
    )

    private const val APP_ID = "qingmusic-android"
    private const val APP_VERSION = "1.4.0"
    private val SIGN_SECRET: String = BuildConfig.QINGTING_SIGN_SECRET

    private const val PREFS_NAME = "qingting_gateway"
    private const val KEY_DEVICE_ID = "device_id"
    private const val KEY_PREFERRED_BASE = "preferred_base"

    private const val JSON_MIME = "application/json; charset=utf-8"
    private val JSON_MEDIA = JSON_MIME.toMediaType()
    private val HEX_CHARS = "0123456789abcdef".toCharArray()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val random = SecureRandom()

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val ticketMutex = Mutex()

    @Volatile
    private var cachedTicket: CachedTicket? = null

    private data class CachedTicket(
        val deviceId: String,
        val ticket: String,
        val validUntilMs: Long,
    )

    /**
     * 爱音乐的音质档位 → 网关 level。
     *
     * 只映射**实测全部平台都支持**的三档（128k/320k/无损）。更上面的 hires/jymaster/atmos
     * 各家平台支持范围不一样，硬映射会在部分歌上直接 503，所以宁可不给。
     */
    fun levelFor(quality: String): String = when (quality.lowercase()) {
        "flac", "lossless" -> "lossless"
        "320k", "exhigh" -> "exhigh"
        else -> "standard"
    }

    /** 稳定的设备标识（票据绑定它；存 SharedPreferences，避免每次冷启动都重新取票） */
    fun deviceId(context: Context): String {
        val prefs = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.getString(KEY_DEVICE_ID, null)?.takeIf { it.isNotBlank() }?.let { return it }
        val created = "am-" + UUID.randomUUID().toString().replace("-", "").take(24)
        prefs.edit().putString(KEY_DEVICE_ID, created).apply()
        return created
    }

    /**
     * 当前优先走的线路。默认主线路；用户测速后可能被换成备用线路，
     * 换了也**只是换顺序**：另一条仍然是第二跳，主线路挂掉不会让解析直接失败。
     */
    fun preferredBase(context: Context): String {
        val saved = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_PREFERRED_BASE, null)
        return if (saved == BACKUP_BASE) BACKUP_BASE else PRIMARY_BASE
    }

    /** 记住优先线路（只接受两条已知线路，别把别的地址写进来） */
    fun setPreferredBase(context: Context, base: String) {
        val target = if (base == BACKUP_BASE) BACKUP_BASE else PRIMARY_BASE
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PREFERRED_BASE, target)
            .apply()
    }

    /**
     * 给两条线路各发一次真实取票请求，返回往返耗时。
     *
     * 用取票而不是 ping 域名：取票要过签名校验 + 真实下发，能连上但签名/密钥失效的线路
     * 也会在这里暴露出来，光看 ping 是看不出的。
     */
    suspend fun speedTest(context: Context): List<LineSpeed> = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val device = deviceId(appContext)
        val body = buildJsonObject {
            put("deviceId", device)
            put("appVersion", APP_VERSION)
            put("platform", "android")
        }.toString()
        listOf(PRIMARY_BASE to true, BACKUP_BASE to false).map { (base, primary) ->
            val started = System.currentTimeMillis()
            val attempt = runCatching {
                val text = post(device, base.trimEnd('/') + "/gateway/ticket", body, ticket = null)
                val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
                    ?: error("响应无法解析：${text.take(60)}")
                val ticket = root["ticket"]?.jsonPrimitive?.contentOrNull
                if (ticket.isNullOrBlank()) {
                    error(root["message"]?.jsonPrimitive?.contentOrNull ?: "没有下发票据")
                }
                ticket
            }
            val elapsed = System.currentTimeMillis() - started
            LineSpeed(
                base = base,
                primary = primary,
                ok = attempt.isSuccess,
                latencyMs = elapsed,
                detail = attempt.exceptionOrNull()?.message?.take(80).orEmpty(),
            )
        }
    }

    /**
     * 解析直链：主线路失败自动换备用线路。
     *
     * @param source 平台标识，与 LX 侧一致：`wy` 网易云 / `tx` QQ / `kw` 酷我 / `kg` 酷狗
     * @param rid    该平台的歌曲 id（网易云数字 id、QQ songmid、酷我 rid、酷狗 hash）
     * @param level  音质档位，见 [levelFor]
     */
    suspend fun resolve(
        context: Context,
        source: String,
        rid: String,
        level: String,
    ): Result<Audio> = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val device = deviceId(appContext)
        if (rid.isBlank()) {
            return@withContext Result.failure(IllegalStateException("缺少 $source 的歌曲 id，无法向网关请求"))
        }
        var lastError: Throwable? = null
        val order = listOf(preferredBase(appContext), PRIMARY_BASE, BACKUP_BASE).distinct()
        for (base in order) {
            val attempt = runCatching { resolveOn(appContext, device, base, source, rid, level) }
            attempt.getOrNull()?.let { return@withContext Result.success(it) }
            lastError = attempt.exceptionOrNull() ?: lastError
        }
        Result.failure(lastError ?: IllegalStateException("青听网关没有返回可用直链"))
    }

    private suspend fun resolveOn(
        context: Context,
        device: String,
        base: String,
        source: String,
        rid: String,
        level: String,
    ): Audio {
        val ticket = ticketFor(context, device, base)
        val body = buildJsonObject {
            put("source", source)
            put("rid", rid)
            put("level", level)
        }.toString()
        val text = post(device, base.trimEnd('/') + "/music/resolve-url", body, ticket)
        val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
            ?: throw IllegalStateException("青听网关返回了无法解析的内容：${text.take(120)}")
        val code = root["code"]?.jsonPrimitive?.intOrNull ?: -1
        if (code != 0) {
            val message = root["message"]?.jsonPrimitive?.contentOrNull
            throw IllegalStateException(
                (message?.takeIf { it.isNotBlank() } ?: "青听网关拒绝了解析请求") + "（code=$code）",
            )
        }
        val data = root["data"]?.jsonObject
            ?: throw IllegalStateException("青听网关响应里没有 data")
        val url = data["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("青听网关没有返回直链")
        if (data["need_decrypt"]?.jsonPrimitive?.booleanOrNull == true) {
            throw IllegalStateException("这首歌在网关侧是加密流（need_decrypt），本机没有对应解密器")
        }
        return Audio(
            url = url.replaceFirst("http://", "https://"),
            format = data["format"]?.jsonPrimitive?.contentOrNull,
            bitrate = data["bitrate"]?.jsonPrimitive?.intOrNull ?: 0,
            playbackMode = data["playback_mode"]?.jsonPrimitive?.contentOrNull,
        )
    }

    /** 取票据（12 小时有效，提前 10 分钟续期）；并发时只放一个请求过去，其余复用结果 */
    private suspend fun ticketFor(context: Context, device: String, base: String): String {
        cachedTicket?.let {
            if (it.deviceId == device && it.validUntilMs > System.currentTimeMillis()) return it.ticket
        }
        return ticketMutex.withLock {
            val fresh = cachedTicket
            if (fresh != null && fresh.deviceId == device && fresh.validUntilMs > System.currentTimeMillis()) {
                return@withLock fresh.ticket
            }
            val body = buildJsonObject {
                put("deviceId", device)
                put("appVersion", APP_VERSION)
                put("platform", "android")
            }.toString()
            val text = post(device, base.trimEnd('/') + "/gateway/ticket", body, ticket = null)
            val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
                ?: throw IllegalStateException("青听网关票据响应无法解析：${text.take(120)}")
            // 实测：票据字段在响应**顶层**，没有 data 包装
            val ticket = root["ticket"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException(
                    "青听网关没有下发票据：" + (root["message"]?.jsonPrimitive?.contentOrNull ?: text.take(120)),
                )
            val ttl = root["ttlSeconds"]?.jsonPrimitive?.intOrNull ?: 43_200
            val renewAfter = (ttl - 600).coerceAtLeast(60) * 1000L
            cachedTicket = CachedTicket(device, ticket, System.currentTimeMillis() + renewAfter)
            ticket
        }
    }

    /**
     * 带签名的 POST。
     *
     * 签名载荷（缺一项服务端就报 APP_SIGN_INVALID）：
     * `appId \n ts \n nonce \n METHOD \n pathname \n sha256Hex(body)`
     * 注意 pathname **必须带 /v1 前缀**（只签 /gateway/ticket 会被拒）。
     */
    private fun post(device: String, url: String, body: String, ticket: String?): String {
        val path = runCatching { java.net.URI(url).path }.getOrNull()
            ?: throw IllegalStateException("网关地址非法：$url")
        val ts = System.currentTimeMillis().toString()
        val nonce = nonceHex()
        val payload = listOf(APP_ID, ts, nonce, "POST", path, sha256Hex(body)).joinToString("\n")
        val builder = Request.Builder()
            .url(url)
            .post(body.toByteArray(Charsets.UTF_8).toRequestBody(JSON_MEDIA))
            .header("X-Qing-App-Id", APP_ID)
            .header("X-Qing-App-Version", APP_VERSION)
            .header("X-Qing-Device-Id", device)
            .header("X-Qing-Ts", ts)
            .header("X-Qing-Nonce", nonce)
            .header("X-Qing-Sign", hmacHex(payload))
        if (!ticket.isNullOrBlank()) builder.header("Authorization", "Bearer $ticket")
        val text = client.newCall(builder.build()).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            // 网关的错误体也是 JSON（带 message），所以不按 HTTP 状态码提前泼掉
            if (raw.isBlank()) throw IllegalStateException("青听网关返回空响应（HTTP ${response.code}）")
            if (!response.isSuccessful && !raw.trimStart().startsWith("{")) {
                throw IllegalStateException("青听网关 HTTP ${response.code}：${raw.take(120)}")
            }
            raw
        }
        return text
    }

    private fun sha256Hex(text: String): String =
        hex(MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)))

    private fun hmacHex(payload: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(SIGN_SECRET.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return hex(mac.doFinal(payload.toByteArray(Charsets.UTF_8)))
    }

    private fun nonceHex(): String {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        return hex(bytes)
    }

    private fun hex(bytes: ByteArray): String {
        val out = StringBuilder(bytes.size * 2)
        for (byte in bytes) {
            val value = byte.toInt() and 0xFF
            out.append(HEX_CHARS[value ushr 4]).append(HEX_CHARS[value and 0x0F])
        }
        return out.toString()
    }
}
