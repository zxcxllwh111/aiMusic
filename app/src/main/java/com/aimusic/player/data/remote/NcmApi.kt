package com.aimusic.player.data.remote

import com.aimusic.player.BuildConfig
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import retrofit2.http.GET
import retrofit2.http.Query
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * 网易云歌词 API（非官方镜像，地址可在设置页配置）
 */
interface NcmApi {

    @GET("search")
    suspend fun search(
        @Query("keywords") keywords: String,
        @Query("limit") limit: Int = 5,
        @Query("offset") offset: Int = 0,
    ): SearchResponse

    @GET("lyric")
    suspend fun lyric(@Query("id") id: Long): LyricResponse

    @GET("song/detail")
    suspend fun songDetail(@Query("ids") ids: String): SongDetailResponse

    companion object {
        /** 默认公共镜像 */
        const val DEFAULT_BASE_URL = "https://music.mcseekeri.com/"

        private val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            isLenient = true
        }

        /** 按 baseUrl 缓存，避免每次请求都重建 OkHttpClient（连接池/线程池） */
        private val instances = ConcurrentHashMap<String, NcmApi>()

        private val client: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .addInterceptor { chain ->
                    chain.proceed(
                        chain.request().newBuilder()
                            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
                            .build(),
                    )
                }
                .apply {
                    if (BuildConfig.DEBUG) {
                        addInterceptor(
                            HttpLoggingInterceptor().apply {
                                level = HttpLoggingInterceptor.Level.BASIC
                            },
                        )
                    }
                }
                .build()
        }

        fun create(baseUrl: String): NcmApi {
            val url = if (baseUrl.endsWith("/")) baseUrl else "$baseUrl/"
            return instances.computeIfAbsent(url) { build(it) }
        }

        private fun build(url: String): NcmApi =
            Retrofit.Builder()
                .baseUrl(url)
                .client(client)
                .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
                .build()
                .create(NcmApi::class.java)
    }
}
