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
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * 网易云官方接口（旧版 web API）：作为自建/公共镜像不可用时的兜底
 */
interface NcmOfficialApi {

    /** 旧版搜索：/api/search/get/web 已开始返回 405（操作频繁），改用 /api/search/get/ */
    @GET("api/search/get/")
    suspend fun search(
        @Query("s") keyword: String,
        @Query("type") type: Int = 1,
        @Query("offset") offset: Int = 0,
        @Query("limit") limit: Int = 10,
        @Query("total") total: Boolean = true,
        @Query("csrf_token") csrfToken: String = "",
    ): SearchResponse

    /** 云搜索：字段为 ar/al，作为旧版搜索的兜底 */
    @GET("api/cloudsearch/pc")
    suspend fun cloudSearch(
        @Query("s") keyword: String,
        @Query("type") type: Int = 1,
        @Query("offset") offset: Int = 0,
        @Query("limit") limit: Int = 10,
        @Query("total") total: Boolean = true,
    ): SearchResponse

    @GET("api/song/detail/")
    suspend fun songDetail(@Query("ids") ids: String): SongDetailResponse

    @GET("api/song/lyric")
    suspend fun lyric(
        @Query("id") id: Long,
        @Query("lv") lv: Int = -1,
        @Query("tv") tv: Int = -1,
    ): LyricResponse

    companion object {
        const val BASE_URL = "https://music.163.com/"

        private val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            isLenient = true
        }

        /**
         * 官方接口需要浏览器 UA 与 Referer，否则易被风控。
         * 单例复用，避免每次创建都新建连接池/线程池。
         */
        private val client: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .addInterceptor { chain ->
                    val request: Request = chain.request().newBuilder()
                        .header("User-Agent", USER_AGENT)
                        .header("Referer", "https://music.163.com/")
                        .build()
                    chain.proceed(request)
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

        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

        fun buildClient(): OkHttpClient = client

        fun create(): NcmOfficialApi = Retrofit.Builder()
            .baseUrl(BASE_URL)
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(NcmOfficialApi::class.java)
    }
}
