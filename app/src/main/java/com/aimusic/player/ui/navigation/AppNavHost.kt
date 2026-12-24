package com.aimusic.player.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.navArgument
import com.aimusic.player.playback.PlaybackViewModel
import com.aimusic.player.ui.category.CategoryDetailScreen
import com.aimusic.player.ui.category.CategoryViewModel
import com.aimusic.player.ui.cover.CoverMatchScreen
import com.aimusic.player.ui.download.DownloadsScreen
import com.aimusic.player.ui.history.RecentScreen
import com.aimusic.player.ui.home.HomeScreen
import com.aimusic.player.ui.library.LibraryViewModel
import com.aimusic.player.ui.liked.LikedScreen
import com.aimusic.player.ui.meta.MetaMatchScreen
import com.aimusic.player.ui.mv.MvPlayerScreen
import com.aimusic.player.ui.mv.MvScreen
import com.aimusic.player.ui.player.LocalMiniPlayerHeight
import com.aimusic.player.ui.player.LocalMiniPlayerInset
import com.aimusic.player.ui.player.MiniPlayer
import com.aimusic.player.ui.player.MiniPlayerBarHeight
import com.aimusic.player.ui.player.MiniPlayerBottomGap
import com.aimusic.player.ui.player.PlayerScreen
import com.aimusic.player.ui.plaza.PlaylistSquareScreen
import com.aimusic.player.ui.queue.QueueSheet
import com.aimusic.player.ui.rank.RankDetailScreen
import com.aimusic.player.ui.rank.RankingScreen
import com.aimusic.player.data.remote.MusicSource
import com.aimusic.player.data.remote.SearchDetailType
import com.aimusic.player.ui.removed.RemovedMusicScreen
import com.aimusic.player.ui.search.OnlineSearchScreen
import com.aimusic.player.ui.search.SearchDetailScreen
import com.aimusic.player.ui.settings.AppearanceSettingsScreen
import com.aimusic.player.ui.settings.DataSettingsScreen
import com.aimusic.player.ui.settings.LibrarySettingsScreen
import com.aimusic.player.ui.settings.LyricSettingsScreen
import com.aimusic.player.ui.settings.PlaybackSettingsScreen
import com.aimusic.player.ui.settings.QualitySettingsScreen
import com.aimusic.player.ui.settings.SettingsScreen
import com.aimusic.player.ui.settings.SourceCheckScreen
import com.aimusic.player.ui.settings.SourceSettingsScreen
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

object Routes {
    const val HOME = "home"
    const val PLAYER = "player"
    const val CATEGORY_DETAIL = "category_detail/{categoryId}"
    const val SETTINGS = "settings"
    const val SETTINGS_SOURCES = "settings_sources"
    const val SETTINGS_QUALITY = "settings_quality"
    const val SETTINGS_PLAYBACK = "settings_playback"
    const val SETTINGS_LYRIC = "settings_lyric"
    const val SETTINGS_LIBRARY = "settings_library"
    const val SETTINGS_APPEARANCE = "settings_appearance"
    const val SETTINGS_DATA = "settings_data"
    const val COVER_MATCH = "cover_match/{songId}"
    const val META_MATCH = "meta_match/{songId}"
    const val ONLINE_SEARCH = "online_search?q={q}"
    const val SEARCH_DETAIL = "search_detail/{type}/{source}/{id}?title={title}&subtitle={subtitle}&cover={cover}"
    const val SOURCE_CHECK = "source_check"
    const val RECENT = "recent"
    const val LIKED = "liked"
    const val DOWNLOADS = "downloads"
    const val RANKING = "ranking"
    const val RANK_DETAIL = "rank_detail/{topId}?title={title}"
    const val PLAZA = "plaza"
    const val MV = "mv"
    const val REMOVED_MUSIC = "removed_music"
    const val MV_PLAYER = "mv_player/{mvId}?title={title}"

    fun categoryDetail(categoryId: Long) = "category_detail/$categoryId"
    fun coverMatch(songId: Long) = "cover_match/$songId"
    fun metaMatch(songId: Long) = "meta_match/$songId"
    fun onlineSearch(query: String) = "online_search?q=${android.net.Uri.encode(query)}"
    fun searchDetail(
        type: SearchDetailType,
        source: MusicSource,
        id: String,
        title: String = "",
        subtitle: String = "",
        cover: String? = null,
    ) = "search_detail/${type.name}/${source.name}/${android.net.Uri.encode(id)}" +
        "?title=${android.net.Uri.encode(title)}" +
        "&subtitle=${android.net.Uri.encode(subtitle)}" +
        "&cover=${android.net.Uri.encode(cover.orEmpty())}"
    fun rankDetail(topId: Int, title: String) = "rank_detail/$topId?title=${android.net.Uri.encode(title)}"
    fun mvPlayer(mvId: Long, title: String) = "mv_player/$mvId?title=${android.net.Uri.encode(title)}"
}

/** 转场时长：二级页推入/退回需要「快而不飘」，300ms 是 Material 的常用值 */
private const val PAGE_TRANSITION_MS = 300

/** 播放页从底部弹起比普通推入略快一点，避免等待感 */
private const val PLAYER_TRANSITION_MS = 320

/**
 * 这些页面不挂迷你条：全屏沉浸页（播放页/MV）、所有设置页、封面/元数据匹配页、音源检查页。
 * 除它们之外的页面（首页/分类详情/在线搜索/排行榜与详情/歌单广场/最近播放/我喜欢/下载/下架音乐）都常驻。
 */
private val RoutesWithoutMiniPlayer: Set<String> = setOf(
    Routes.PLAYER,
    Routes.MV_PLAYER,
    Routes.SETTINGS,
    Routes.SETTINGS_SOURCES,
    Routes.SETTINGS_QUALITY,
    Routes.SETTINGS_PLAYBACK,
    Routes.SETTINGS_LYRIC,
    Routes.SETTINGS_LIBRARY,
    Routes.SETTINGS_APPEARANCE,
    Routes.SETTINGS_DATA,
    Routes.COVER_MATCH,
    Routes.META_MATCH,
    Routes.SOURCE_CHECK,
)

@Composable
fun AppNavHost(
    navController: NavHostController,
    playbackViewModel: PlaybackViewModel,
    libraryViewModel: LibraryViewModel,
) {
    val categoryViewModel: CategoryViewModel = viewModel()

    // 播放队列做成「从下往上的独立抽屉」，不是导航目的地：
    // 所有入口都只是把它拉起来，因此不进返回栈、开着的时候底下的页面（含迷你条）都还在。
    var showQueue by remember { mutableStateOf(false) }
    val openQueue: () -> Unit = { showQueue = true }

    // 首页「分类 / 全部 / 发现」三页的翻页状态放在这里持有：
    // 系统返回键要把「全部 / 发现」先退回「分类」，所以这份状态必须在返回逻辑手边。
    val homePagerState = rememberPagerState(pageCount = { 3 })
    val homeTabScope = rememberCoroutineScope()

    // 迷你条显隐完全由当前目的地决定，页面自己不再各挂一份，所以跨页不会重复也不会闪烁
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    // 系统返回的分层约定：首页停在「全部 / 发现」时，返回键先把 Tab 退回「分类」；
    // 只有在「分类」上按返回才交给系统（退出 App）。二级页不在首页，不参与这条规则。
    BackHandler(enabled = currentRoute == Routes.HOME && homePagerState.currentPage != 0) {
        homeTabScope.launch {
            homePagerState.animateScrollToPage(
                page = 0,
                animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
            )
        }
    }
    // 只订阅「有没有歌」，不跟着 200ms 的位置轮询重组
    val hasSong by remember(playbackViewModel) {
        playbackViewModel.state.map { it.currentSong != null }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false)
    val miniPlayerVisible = hasSong && currentRoute !in RoutesWithoutMiniPlayer

    // 播放页只能存在一份：连点歌曲行/迷你条时不再往栈里叠第二个 PLAYER
    val openPlayer: () -> Unit = {
        if (navController.currentBackStackEntry?.destination?.route != Routes.PLAYER) {
            navController.navigate(Routes.PLAYER) { launchSingleTop = true }
        }
    }
    // 关闭播放页的同一个入口：下拉手势、顶栏返回、系统返回可能在同一帧里各触发一次，
    // 这里要求「栈顶确实是 PLAYER」且只放行一次，避免一下退两层。
    var playerClosing by remember { mutableStateOf(false) }
    LaunchedEffect(currentRoute) {
        if (currentRoute != Routes.PLAYER) playerClosing = false
    }
    val closePlayer: () -> Unit = {
        if (!playerClosing &&
            navController.currentBackStackEntry?.destination?.route == Routes.PLAYER
        ) {
            playerClosing = true
            if (!navController.popBackStack()) playerClosing = false
        }
    }

    val density = LocalDensity.current
    val navigationBarInset = with(density) {
        WindowInsets.navigationBars.getBottom(this).toDp()
    }
    // 迷你条可见时让出「迷你条 + 呼吸间距 + 导航栏」，隐藏时只让出导航栏
    val miniPlayerInset = if (miniPlayerVisible) {
        navigationBarInset + MiniPlayerBarHeight + MiniPlayerBottomGap
    } else {
        navigationBarInset
    }
    // 纯迷你条那一段（无导航栏）：专给已经吃到过 Scaffold innerPadding 的页面
    val miniPlayerHeight = if (miniPlayerVisible) MiniPlayerBarHeight + MiniPlayerBottomGap else 0.dp

    Box(modifier = Modifier.fillMaxSize()) {
        CompositionLocalProvider(
            LocalMiniPlayerInset provides miniPlayerInset,
            LocalMiniPlayerHeight provides miniPlayerHeight,
        ) {
            NavHost(
                navController = navController,
                startDestination = Routes.HOME,
                // 二级页：水平推入（新页从右侧进来、旧页略向左让位），返回时反向
                enterTransition = {
                    slideIntoContainer(
                        towards = AnimatedContentTransitionScope.SlideDirection.Start,
                        animationSpec = tween(PAGE_TRANSITION_MS),
                    ) + fadeIn(tween(PAGE_TRANSITION_MS))
                },
                exitTransition = {
                    slideOutOfContainer(
                        towards = AnimatedContentTransitionScope.SlideDirection.Start,
                        animationSpec = tween(PAGE_TRANSITION_MS),
                        targetOffset = { it / 4 },
                    ) + fadeOut(tween(PAGE_TRANSITION_MS))
                },
                popEnterTransition = {
                    slideIntoContainer(
                        towards = AnimatedContentTransitionScope.SlideDirection.End,
                        animationSpec = tween(PAGE_TRANSITION_MS),
                        initialOffset = { it / 4 },
                    ) + fadeIn(tween(PAGE_TRANSITION_MS))
                },
                popExitTransition = {
                    slideOutOfContainer(
                        towards = AnimatedContentTransitionScope.SlideDirection.End,
                        animationSpec = tween(PAGE_TRANSITION_MS),
                    ) + fadeOut(tween(PAGE_TRANSITION_MS))
                },
            ) {
        composable(
            route = Routes.HOME,
            // 首页是根：自己不从侧边滑进来，别人退回去时也不要跟着动，页面自己滑走即可
            enterTransition = { EnterTransition.None },
            popEnterTransition = { EnterTransition.None },
        ) {
            HomeScreen(
                pagerState = homePagerState,
                playbackViewModel = playbackViewModel,
                libraryViewModel = libraryViewModel,
                categoryViewModel = categoryViewModel,
                onSettings = { navController.navigate(Routes.SETTINGS) },
                onCategoryClick = { categoryId ->
                    navController.navigate(Routes.categoryDetail(categoryId))
                },
                onSongClick = openPlayer,
                onOnlineSearch = { query -> navController.navigate(Routes.onlineSearch(query)) },
                onOpenQueue = openQueue,
                onOpenRecent = { navController.navigate(Routes.RECENT) },
                onOpenLiked = { navController.navigate(Routes.LIKED) },
                onOpenRanking = { navController.navigate(Routes.RANKING) },
                onOpenPlaza = { navController.navigate(Routes.PLAZA) },
                onOpenMv = { navController.navigate(Routes.MV) },
                onOpenRemovedMusic = { navController.navigate(Routes.REMOVED_MUSIC) },
            )
        }
        composable(Routes.PLAZA) {
            PlaylistSquareScreen(
                onBack = { navController.popBackStack() },
                playback = playbackViewModel,
            )
        }
        composable(Routes.REMOVED_MUSIC) {
            RemovedMusicScreen(onBack = { navController.popBackStack() })
        }
        composable(Routes.MV) {
            MvScreen(
                onBack = { navController.popBackStack() },
                onOpenMv = { mvId, title -> navController.navigate(Routes.mvPlayer(mvId, title)) },
            )
        }
        composable(
            route = Routes.MV_PLAYER,
            arguments = listOf(
                navArgument("mvId") { type = NavType.LongType },
                navArgument("title") {
                    type = NavType.StringType
                    defaultValue = ""
                },
            ),
        ) { backStackEntry ->
            MvPlayerScreen(
                mvId = backStackEntry.arguments?.getLong("mvId") ?: 0L,
                title = backStackEntry.arguments?.getString("title").orEmpty(),
                onBack = { navController.popBackStack() },
            )
        }
        composable(Routes.RANKING) {
            RankingScreen(
                onBack = { navController.popBackStack() },
                onOpenChart = { topId, title -> navController.navigate(Routes.rankDetail(topId, title)) },
            )
        }
        composable(
            route = Routes.RANK_DETAIL,
            arguments = listOf(
                navArgument("topId") { type = NavType.IntType },
                navArgument("title") {
                    type = NavType.StringType
                    defaultValue = ""
                },
            ),
        ) { backStackEntry ->
            RankDetailScreen(
                topId = backStackEntry.arguments?.getInt("topId") ?: 0,
                fallbackTitle = backStackEntry.arguments?.getString("title").orEmpty(),
                onBack = { navController.popBackStack() },
                playback = playbackViewModel,
            )
        }
        composable(
            route = Routes.ONLINE_SEARCH,
            arguments = listOf(navArgument("q") {
                type = NavType.StringType
                defaultValue = ""
            }),
        ) { backStackEntry ->
            OnlineSearchScreen(
                initialQuery = backStackEntry.arguments?.getString("q").orEmpty(),
                onBack = { navController.popBackStack() },
                playbackViewModel = playbackViewModel,
                onOpenPlayer = openPlayer,
                onOpenQueue = openQueue,
                onOpenDownloads = { navController.navigate(Routes.DOWNLOADS) },
                onOpenDetail = { type, source, id, title, subtitle, cover ->
                    navController.navigate(
                        Routes.searchDetail(
                            type = type,
                            source = source,
                            id = id,
                            title = title,
                            subtitle = subtitle,
                            cover = cover,
                        ),
                    )
                },
            )
        }
        composable(
            route = Routes.SEARCH_DETAIL,
            arguments = listOf(
                navArgument("type") { type = NavType.StringType },
                navArgument("source") { type = NavType.StringType },
                navArgument("id") { type = NavType.StringType },
                navArgument("title") {
                    type = NavType.StringType
                    defaultValue = ""
                },
                navArgument("subtitle") {
                    type = NavType.StringType
                    defaultValue = ""
                },
                navArgument("cover") {
                    type = NavType.StringType
                    defaultValue = ""
                },
            ),
        ) { backStackEntry ->
            val args = backStackEntry.arguments
            val type = SearchDetailType.entries
                .firstOrNull { it.name == args?.getString("type") }
                ?: SearchDetailType.ARTIST
            val source = MusicSource.entries
                .firstOrNull { it.name == args?.getString("source") }
                ?: MusicSource.NETEASE
            val id = args?.getString("id").orEmpty()
            val title = args?.getString("title").orEmpty()
            val subtitle = args?.getString("subtitle").orEmpty()
            val cover = args?.getString("cover")?.takeIf { it.isNotBlank() }
            SearchDetailScreen(
                type = type,
                source = source,
                id = id,
                fallbackTitle = title,
                fallbackSubtitle = subtitle,
                fallbackCover = cover,
                onBack = { navController.popBackStack() },
                playbackViewModel = playbackViewModel,
                onOpenAlbum = { album ->
                    val albumSubtitle = listOfNotNull(
                        album.artist.takeIf { it.isNotBlank() },
                        album.publishTime.takeIf { it.isNotBlank() },
                    ).joinToString(" · ")
                    navController.navigate(
                        Routes.searchDetail(
                            type = SearchDetailType.ALBUM,
                            source = album.source,
                            id = album.id,
                            title = album.name,
                            subtitle = albumSubtitle,
                            cover = album.coverUrl,
                        ),
                    )
                },
                onOpenDownloads = { navController.navigate(Routes.DOWNLOADS) },
            )
        }
        composable(
            route = Routes.PLAYER,
            // 播放页从底部弹起、下滑退出，和“正在播放”的大卡片语义一致
            enterTransition = {
                slideIntoContainer(
                    towards = AnimatedContentTransitionScope.SlideDirection.Up,
                    animationSpec = tween(PLAYER_TRANSITION_MS),
                ) + fadeIn(tween(PLAYER_TRANSITION_MS))
            },
            exitTransition = { ExitTransition.None },
            popEnterTransition = {
                slideIntoContainer(
                    towards = AnimatedContentTransitionScope.SlideDirection.Up,
                    animationSpec = tween(PLAYER_TRANSITION_MS),
                )
            },
            popExitTransition = {
                slideOutOfContainer(
                    towards = AnimatedContentTransitionScope.SlideDirection.Down,
                    animationSpec = tween(PLAYER_TRANSITION_MS),
                ) + fadeOut(tween(PLAYER_TRANSITION_MS))
            },
        ) {
            PlayerScreen(
                viewModel = playbackViewModel,
                onBack = closePlayer,
                onOpenQueue = openQueue,
                onOpenCoverMatch = { songId -> navController.navigate(Routes.coverMatch(songId)) },
                onOpenMetaMatch = { songId -> navController.navigate(Routes.metaMatch(songId)) },
            )
        }
        composable(
            route = Routes.COVER_MATCH,
            arguments = listOf(navArgument("songId") { type = NavType.LongType }),
        ) { backStackEntry ->
            val songId = backStackEntry.arguments?.getLong("songId") ?: 0L
            CoverMatchScreen(
                songId = songId,
                onBack = { navController.popBackStack() },
            )
        }
        composable(
            route = Routes.META_MATCH,
            arguments = listOf(navArgument("songId") { type = NavType.LongType }),
        ) { backStackEntry ->
            val songId = backStackEntry.arguments?.getLong("songId") ?: 0L
            MetaMatchScreen(
                songId = songId,
                onBack = { navController.popBackStack() },
            )
        }
        composable(
            route = Routes.CATEGORY_DETAIL,
            arguments = listOf(navArgument("categoryId") { type = NavType.LongType }),
        ) { backStackEntry ->
            val categoryId = backStackEntry.arguments?.getLong("categoryId") ?: 0L
            CategoryDetailScreen(
                categoryId = categoryId,
                viewModel = categoryViewModel,
                libraryViewModel = libraryViewModel,
                playbackViewModel = playbackViewModel,
                onSongClick = openPlayer,
                onOpenQueue = openQueue,
                onBack = { navController.popBackStack() },
            )
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(
                onBack = { navController.popBackStack() },
                onOpenSources = { navController.navigate(Routes.SETTINGS_SOURCES) },
                onOpenSourceCheck = { navController.navigate(Routes.SOURCE_CHECK) },
                onOpenDownloads = { navController.navigate(Routes.DOWNLOADS) },
                onOpenPlayback = { navController.navigate(Routes.SETTINGS_PLAYBACK) },
                onOpenLyric = { navController.navigate(Routes.SETTINGS_LYRIC) },
                onOpenLibrary = { navController.navigate(Routes.SETTINGS_LIBRARY) },
                onOpenAppearance = { navController.navigate(Routes.SETTINGS_APPEARANCE) },
                onOpenData = { navController.navigate(Routes.SETTINGS_DATA) },
                onOpenQuality = { navController.navigate(Routes.SETTINGS_QUALITY) },
            )
        }
        composable(Routes.SETTINGS_SOURCES) {
            SourceSettingsScreen(
                onBack = { navController.popBackStack() },
                onOpenQuality = { navController.navigate(Routes.SETTINGS_QUALITY) },
            )
        }
        composable(Routes.SETTINGS_QUALITY) {
            QualitySettingsScreen(onBack = { navController.popBackStack() })
        }
        composable(Routes.SETTINGS_PLAYBACK) {
            PlaybackSettingsScreen(onBack = { navController.popBackStack() })
        }
        composable(Routes.SETTINGS_LYRIC) {
            LyricSettingsScreen(onBack = { navController.popBackStack() })
        }
        composable(Routes.SETTINGS_LIBRARY) {
            LibrarySettingsScreen(onBack = { navController.popBackStack() })
        }
        composable(Routes.SETTINGS_APPEARANCE) {
            AppearanceSettingsScreen(onBack = { navController.popBackStack() })
        }
        composable(Routes.SETTINGS_DATA) {
            DataSettingsScreen(
                onBack = { navController.popBackStack() },
                onOpenDownloads = { navController.navigate(Routes.DOWNLOADS) },
            )
        }
        composable(Routes.DOWNLOADS) {
            DownloadsScreen(onBack = { navController.popBackStack() })
        }
        composable(Routes.SOURCE_CHECK) {
            SourceCheckScreen(onBack = { navController.popBackStack() })
        }
        composable(Routes.RECENT) {
            RecentScreen(
                playbackViewModel = playbackViewModel,
                onOpenPlayer = openPlayer,
                onBack = { navController.popBackStack() },
            )
        }
        composable(Routes.LIKED) {
            LikedScreen(
                playbackViewModel = playbackViewModel,
                onOpenPlayer = openPlayer,
                onBack = { navController.popBackStack() },
            )
        }
            }
        }

        // 迷你条挂在所有页面之上，显隐跟当前目的地走：
        // 切换页面时只淡入淡出一次，不再出现「这一页有、那一页没」的闪烁。
        // 用 MutableTransitionState 而不是 visible=：动画期间能拿到 isIdle，
        // 从而在离场/进场尚未稳定时禁止迷你条的点击与拖动。
        val miniPlayerTransition = remember { MutableTransitionState(false) }
        miniPlayerTransition.targetState = miniPlayerVisible
        AnimatedVisibility(
            visibleState = miniPlayerTransition,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(animationSpec = tween(220), initialOffsetY = { it / 2 }) +
                fadeIn(tween(220)),
            exit = slideOutVertically(animationSpec = tween(180), targetOffsetY = { it / 2 }) +
                fadeOut(tween(180)),
        ) {
            MiniPlayer(
                viewModel = playbackViewModel,
                onExpand = openPlayer,
                onOpenQueue = openQueue,
                // 只有「已经稳定可见」时才接手势
                enabled = miniPlayerTransition.currentState && miniPlayerTransition.isIdle,
            )
        }
    }

    // 抽屉挂在 NavHost 之外：ModalBottomSheet 自己是一个独立窗口，
    // 所以它盖在所有页面之上，关掉之后原来在哪还在哪。
    if (showQueue) {
        QueueSheet(
            playbackViewModel = playbackViewModel,
            categoryViewModel = categoryViewModel,
            onDismiss = { showQueue = false },
        )
    }
}
