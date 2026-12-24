package com.aimusic.player.data.remote

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import kotlin.random.Random

/**
 * QQ 音乐新版搜索网关（`u.y.qq.com/cgi-bin/musics.fcg`）签名与请求体构造。
 *
 * 独立成纯 Kotlin 对象，不依赖 Android Framework，便于 JVM 单元测试直接验证签名算法。
 */
internal object QqSearchSign {

    private val PART1_INDEXES = intArrayOf(23, 14, 6, 36, 16, 40, 7, 19)
    private val PART2_INDEXES = intArrayOf(16, 1, 32, 12, 19, 27, 8, 5)
    private val SCRAMBLE_VALUES = intArrayOf(
        89, 39, 179, 150, 218, 82, 58, 252, 177, 52,
        186, 123, 120, 64, 242, 133, 143, 161, 121, 179,
    )

    /**
     * 计算 `musics.fcg?sign=...` 所需的 `zzc` 签名。
     *
     * 算法：对请求 JSON 做 SHA-1（40 位小写 hex）→ 按固定下标摘取 part1/part2 →
     * 20 字节与扰动表异或后 Base64（去掉 `/`, `+`, `=`）→ 拼装 `zzc + part1 + b64 + part2` 并转小写。
     */
    fun createSign(body: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(body.toByteArray(Charsets.UTF_8))
        val hash = buildString(digest.size * 2) {
            for (b in digest) {
                val v = b.toInt() and 0xFF
                append(HEX_CHARS[v ushr 4])
                append(HEX_CHARS[v and 0x0F])
            }
        }
        val part1 = buildString {
            for (index in PART1_INDEXES) {
                if (index in hash.indices) append(hash[index])
            }
        }
        val part2 = buildString {
            for (index in PART2_INDEXES) {
                if (index in hash.indices) append(hash[index])
            }
        }
        val scrambled = ByteArray(SCRAMBLE_VALUES.size) { i ->
            val byteVal = digest[i].toInt() and 0xFF
            (byteVal xor SCRAMBLE_VALUES[i]).toByte()
        }
        val b64 = Base64.getEncoder().encodeToString(scrambled)
            .replace("/", "")
            .replace("+", "")
            .replace("=", "")
        return "zzc$part1$b64$part2".lowercase()
    }

    /**
     * 构造 Desktop 签名搜索请求体（支持 search_type: 0=单曲 1=歌手 2=专辑 3=歌单 7=歌词）。
     */
    fun buildDesktopSearchBody(
        query: String,
        searchType: Int,
        limit: Int,
        page: Int,
    ): String {
        val searchId = UUID.randomUUID().toString().replace("-", "").uppercase() +
            Random.nextInt(10000, 99999)
        val payload = buildJsonObject {
            put(
                "comm",
                buildJsonObject {
                    put("_channelid", "0")
                    put("_os_version", "6.2.9200-2")
                    put("authst", "")
                    put("ct", "19")
                    put("cv", "2151")
                    put("guid", "1F70E520B2EAA7D25E11760783C53CA9")
                    put("patch", "118")
                    put("psrf_access_token_expiresAt", 0)
                    put("psrf_qqaccess_token", "")
                    put("psrf_qqopenid", "")
                    put("psrf_qqunionid", "")
                    put("tmeAppID", "qqmusic")
                    put("tmeLoginType", 0)
                    put("uin", "0")
                    put("wid", "7223299733393904640")
                },
            )
            put(
                "music.search.SearchCgiService",
                buildJsonObject {
                    put("module", "music.search.SearchCgiService")
                    put("method", "DoSearchForQQMusicDesktop")
                    put(
                        "param",
                        buildJsonObject {
                            put("grp", 1)
                            put("num_per_page", limit)
                            put("page_num", page.coerceAtLeast(0) + 1)
                            put("query", query)
                            put("remoteplace", "txt.newclient.top")
                            put("search_type", searchType)
                            put("searchid", searchId)
                        },
                    )
                },
            )
        }
        return payload.toString()
    }

    /**
     * 构造 `u.y.qq.com/cgi-bin/musicu.fcg` 移动端兜底搜索请求体。
     */
    fun buildMobileSearchBody(
        query: String,
        searchType: Int,
        limit: Int,
        page: Int,
    ): String {
        val payload: JsonObject = buildJsonObject {
            put(
                "comm",
                buildJsonObject {
                    put("ct", "11")
                    put("cv", "14090508")
                    put("v", "14090508")
                    put("tmeAppID", "qqmusic")
                    put("format", "json")
                    put("inCharset", "utf-8")
                    put("outCharset", "utf-8")
                    put("uid", "3931641530")
                },
            )
            put(
                "req_0",
                buildJsonObject {
                    put("module", "music.search.SearchCgiService")
                    put("method", "DoSearchForQQMusicMobile")
                    put(
                        "param",
                        buildJsonObject {
                            put("search_type", searchType)
                            put("query", query)
                            put("page_num", page.coerceAtLeast(0) + 1)
                            put("num_per_page", limit)
                            put("highlight", 1)
                            put("nqc_flag", 0)
                            put("page_id", 1)
                            put("grp", 1)
                        },
                    )
                },
            )
        }
        return payload.toString()
    }

    private val HEX_CHARS = charArrayOf(
        '0', '1', '2', '3', '4', '5', '6', '7',
        '8', '9', 'a', 'b', 'c', 'd', 'e', 'f',
    )
}
