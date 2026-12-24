package com.aimusic.player.data.remote.custom

import android.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import android.webkit.JavascriptInterface
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import java.util.zip.Deflater
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

private val json = Json { ignoreUnknownKeys = true; isLenient = true }
private val FORM = "application/x-www-form-urlencoded; charset=utf-8".toMediaType()
private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

/**
 * [LxBridge] 的原生实现：同步 OkHttp + 少量 crypto/zlib。
 *
 * 这里的请求不受浏览器跨域限制，且可以带任意 header，
 * 这也是 LX 音源能把 `request` 交给宿主的原因。
 */
class LxBridgeImpl : LxBridge {

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val random = SecureRandom()

    /** 最近的请求/日志（调试、失败诊断用），只保留最近 40 条 */
    private val recentRequests = java.util.Collections.synchronizedList(mutableListOf<String>())

    private fun record(line: String) {
        synchronized(recentRequests) {
            recentRequests.add(line)
            while (recentRequests.size > 40) recentRequests.removeAt(0)
        }
    }

    fun drainRequestLog(): List<String> = synchronized(recentRequests) {
        val copy = recentRequests.toList()
        recentRequests.clear()
        copy
    }

    @JavascriptInterface
    override fun request(url: String, optionsJson: String): String {
        var method = "GET"
        return try {
            val options = runCatching { json.parseToJsonElement(optionsJson).jsonObject }
                .getOrElse { JsonObject(emptyMap()) }
            method = options.optString("method")?.uppercase() ?: "GET"
            // 脚本给的 timeout 是毫秒；换算成秒时 <1000ms 会得 0，而 OkHttp 的 0 表示永不超时
            val timeoutMs = options.optDouble("timeout")?.toLong()?.coerceIn(1_000L, 60_000L)
            // targetSdk≥28 默认禁明文：juhe 的 kw 链路中间请求给的是 http://mobi.kuwo.cn
            // （https 同一地址同样可用），统一升级到 https——否则直接抛 CLEARTEXT not permitted
            val requestUrl = url.replaceFirst(Regex("^http://", RegexOption.IGNORE_CASE), "https://")
            val builder = Request.Builder().url(requestUrl)

            options["headers"]?.jsonObject?.forEach { (key, value) ->
                value.jsonPrimitive.contentOrNull?.let { builder.header(key, it) }
            }

            val body = when {
                options.optString("body") != null ->
                    options.optString("body")!!.toRequestBody(JSON_MEDIA)

                options["form"]?.jsonObject != null ->
                    options["form"]!!.jsonObject.entries.joinToString("&") { (k, v) ->
                        "$k=${urlEncode(v.jsonPrimitive.contentOrNull.orEmpty())}"
                    }.toRequestBody(FORM)

                method == "POST" -> "".toRequestBody(JSON_MEDIA)
                else -> null
            }
            builder.method(method, body)

            val clientToUse = timeoutMs
                ?.let { client.newBuilder().readTimeout(it, TimeUnit.MILLISECONDS).build() }
                ?: client
            clientToUse.newCall(builder.build()).execute().use { response ->
                val text = response.body.string()
                record("$method $requestUrl -> ${response.code} (${text.length}B)")
                buildJsonObject {
                    put("ok", true)
                    put("status", response.code)
                    putJsonObject("headers") {
                        response.headers.forEach { (name, value) -> put(name, value) }
                    }
                    put("body", text)
                }.toString()
            }
        } catch (t: Throwable) {
            record("$method $url -> ERR: ${t.message ?: t.javaClass.simpleName}")
            buildJsonObject {
                put("ok", false)
                put("error", t.message ?: t.javaClass.simpleName)
            }.toString()
        }
    }

    @JavascriptInterface
    override fun log(level: String, message: String): String {
        record("[$level] $message")
        return "ok"
    }

    @JavascriptInterface
    override fun md5(text: String): String =
        MessageDigest.getInstance("MD5").digest(text.toByteArray())
            .joinToString("") { "%02x".format(it) }

    @JavascriptInterface
    override fun randomBytes(size: String): String {
        val count = size.toDoubleOrNull()?.toInt()?.coerceIn(0, 1024) ?: 0
        val bytes = ByteArray(count)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    @JavascriptInterface
    override fun aesEncrypt(dataB64: String, mode: String, key: String, iv: String): String {
        val data = decodeBase64(dataB64)
        val keyBytes = decodeFlexible(key)
        val ivBytes = decodeFlexible(iv)
        val transformation = when (mode.lowercase()) {
            "ecb" -> "AES/ECB/PKCS5Padding"
            "cbc" -> "AES/CBC/PKCS5Padding"
            "cfb" -> "AES/CFB/NoPadding"
            "ofb" -> "AES/OFB/NoPadding"
            "ctr" -> "AES/CTR/NoPadding"
            else -> "AES/$mode/PKCS5Padding"
        }
        val cipher = Cipher.getInstance(transformation)
        val keySpec = SecretKeySpec(keyBytes, "AES")
        if (transformation.contains("ECB")) {
            cipher.init(Cipher.ENCRYPT_MODE, keySpec)
        } else {
            cipher.init(Cipher.ENCRYPT_MODE, keySpec, IvParameterSpec(ivBytes))
        }
        return encodeBase64(cipher.doFinal(data))
    }

    @JavascriptInterface
    override fun rsaEncrypt(dataB64: String, key: String): String {
        val data = decodeBase64(dataB64)
        val der = parsePem(key)
        val spec = java.security.spec.X509EncodedKeySpec(der)
        val publicKey = java.security.KeyFactory.getInstance("RSA").generatePublic(spec)
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        cipher.init(Cipher.ENCRYPT_MODE, publicKey)
        return encodeBase64(cipher.doFinal(data))
    }

    @JavascriptInterface
    override fun zlibInflate(dataB64: String): String {
        val data = decodeBase64(dataB64)
        val inflater = Inflater()
        try {
            inflater.setInput(data)
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (!inflater.finished()) {
                val n = inflater.inflate(buffer)
                if (n == 0 && inflater.needsInput()) break
                out.write(buffer, 0, n)
            }
            return encodeBase64(out.toByteArray())
        } finally {
            inflater.end()
        }
    }

    @JavascriptInterface
    override fun zlibDeflate(dataB64: String): String {
        val data = decodeBase64(dataB64)
        val deflater = Deflater()
        try {
            deflater.setInput(data)
            deflater.finish()
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (!deflater.finished()) {
                val n = deflater.deflate(buffer)
                out.write(buffer, 0, n)
            }
            return encodeBase64(out.toByteArray())
        } finally {
            deflater.end()
        }
    }

    private fun decodeBase64(value: String): ByteArray =
        runCatching { Base64.decode(value, Base64.DEFAULT) }.getOrDefault(value.toByteArray())

    /** key/iv 可能是 base64，也可能是明文，两种都试 */
    private fun decodeFlexible(value: String): ByteArray =
        runCatching { Base64.decode(value, Base64.DEFAULT) }
            .getOrNull()
            ?.takeIf { it.isNotEmpty() }
            ?: value.toByteArray()

    private fun encodeBase64(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.NO_WRAP)

    private fun parsePem(key: String): ByteArray {
        val body = key
            .replace("-----BEGIN PUBLIC KEY-----", "")
            .replace("-----END PUBLIC KEY-----", "")
            .replace("-----BEGIN RSA PUBLIC KEY-----", "")
            .replace("-----END RSA PUBLIC KEY-----", "")
            .replace(Regex("\\s"), "")
        return runCatching { Base64.decode(body, Base64.DEFAULT) }.getOrDefault(key.toByteArray())
    }

    private fun urlEncode(value: String): String =
        java.net.URLEncoder.encode(value, "UTF-8")

    private fun JsonObject.optString(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull

    private fun JsonObject.optDouble(key: String): Double? =
        this[key]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
}
