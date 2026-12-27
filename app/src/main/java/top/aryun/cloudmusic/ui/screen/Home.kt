package top.aryun.cloudmusic.ui.screen

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import coil3.compose.AsyncImage
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.Forum
import top.aryun.cloudmusic.core.bangumi.BangumiApi
import top.aryun.cloudmusic.core.bangumi.BangumiSubject
import top.aryun.cloudmusic.core.novel.NovelApi
import top.aryun.cloudmusic.core.community.YunyiApi
import top.aryun.cloudmusic.core.ext.ExtPrefs
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableIntStateOf
import top.aryun.cloudmusic.R
import top.aryun.cloudmusic.core.AppGraph
import top.aryun.cloudmusic.core.model.Playlist
import top.aryun.cloudmusic.core.model.Song
import top.aryun.cloudmusic.core.model.Source
import top.aryun.cloudmusic.core.net.BiliApi
import top.aryun.cloudmusic.core.net.BiliLiveRoom
import top.aryun.cloudmusic.core.net.NetworkStatus
import top.aryun.cloudmusic.core.net.NeteaseApi
import top.aryun.cloudmusic.core.net.QQApi
import top.aryun.cloudmusic.player.PlayerController
import top.aryun.cloudmusic.ui.Routes
import top.aryun.cloudmusic.ui.components.LiveRoomEntryDialog
import top.aryun.cloudmusic.ui.components.SectionHeader
import top.aryun.cloudmusic.ui.theme.AppTheme
import top.aryun.cloudmusic.ui.theme.liquidGlassBorderBrush
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/** 网易云热歌榜（最新热度）。 */
private const val HOT_RANK_ID = "3778678"

@Composable
fun HomeScreen(nav: NavController) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()

    var hots by remember { mutableStateOf<List<String>>(emptyList()) }
    var hotSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var animeRec by remember { mutableStateOf<List<BangumiSubject>>(emptyList()) }
    var novelRec by remember { mutableStateOf<List<NovelApi.NovelBook>>(emptyList()) }
    var animeBatch by remember { mutableIntStateOf(0) }
    var novelBatch by remember { mutableIntStateOf(0) }
    var novelRecLoading by remember { mutableStateOf(true) }
    var noticeBrief by remember { mutableStateOf(ExtPrefs.cachedNotice) }
    var noticeUnread by remember { mutableStateOf(false) }
    var qqPlaylists by remember { mutableStateOf<List<Playlist>>(emptyList()) }
    var lives by remember { mutableStateOf<List<BiliLiveRoom>>(emptyList()) }
    var dailySongs by remember { mutableStateOf<List<Song>>(emptyList()) }
    // 点了哪张直播卡片还没决定从哪进（软件内 / B 站 App）
    var livePicker by remember { mutableStateOf<Long?>(null) }
    var refreshKey by remember { mutableStateOf(0) }
    var loading by remember { mutableStateOf(true) }

    // 首次进入与右上角「刷新」共用同一条加载链路：几块内容一起重拉，
    // 拉不到就保留上一次的结果，免得刷新一次失败就把整页清空。
    LaunchedEffect(refreshKey) {
        if (refreshKey == 0) loading = true
        NetworkStatus.refresh()
        kotlinx.coroutines.coroutineScope {
            val h = async { NeteaseApi.hotSearch() }
            val hs = async {
                runCatching { NeteaseApi.playlistTracks(HOT_RANK_ID, page = 1, pageSize = 10).items }
                    .getOrDefault(emptyList())
            }
            // 已登录优先读 QQ 个人歌单；未登录或读不到时回退公开推荐
            val q = async {
                runCatching {
                    if (AppGraph.store.isLoggedIn(Source.QQ)) {
                        QQApi.userPlaylists().ifEmpty {
                            QQApi.recommendedPlaylists(limit = 10)
                        }
                    } else {
                        QQApi.recommendedPlaylists(limit = 10)
                    }
                }.getOrDefault(emptyList())
            }
            // 直播是可失败的一块：拿不到就整块不显示，不拖累其它几块
            val l = async {
                runCatching { BiliApi.liveRooms(page = 1, pageSize = 12) }.getOrDefault(emptyList())
            }
            val d = async {
                if (AppGraph.store.isNeteaseLoggedIn) {
                    runCatching { NeteaseApi.dailyRecommendedSongs() }.getOrDefault(emptyList())
                } else {
                    emptyList()
                }
            }
            h.await().takeIf { it.isNotEmpty() }?.let { hots = it }
            hs.await().takeIf { it.isNotEmpty() }?.let { hotSongs = it }
            q.await().takeIf { it.isNotEmpty() }?.let { qqPlaylists = it }
            l.await().takeIf { it.isNotEmpty() }?.let { lives = it }
            d.await().takeIf { it.isNotEmpty() }?.let { dailySongs = it }
        }
        loading = false
    }

    // 番剧推荐：独立拉取 Bangumi 热门列表（换一批翻页 offset）
    LaunchedEffect(animeBatch) {
        runCatching {
            BangumiApi.search(keyword = "", sort = "heat", limit = 20, offset = (animeBatch % 8) * 20)
        }.onSuccess { list -> if (list.isNotEmpty()) animeRec = list }
    }

    // 小说推荐：独立拉取书源分类排行（换一批轮换分类与页码）
    LaunchedEffect(novelBatch) {
        novelRecLoading = true
        runCatching {
            NovelApi.recommend(category = (novelBatch % 8) + 1, page = (novelBatch / 8) % 3 + 1)
        }.onSuccess { list ->
            if (list.isNotEmpty()) {
                novelRec = list
                novelRecLoading = false
                NovelApi.enrichCovers(list) { partial -> novelRec = partial }
            }
        }
        novelRecLoading = false
    }

    // 首页顶部远程公告摘要
    LaunchedEffect(Unit) {
        runCatching { YunyiApi.fetchNotice() }.onSuccess { n ->
            noticeBrief = n
            noticeUnread = n.isNotBlank() && n.hashCode().toString() != ExtPrefs.readNoticeHash
        }
    }

    fun play(songs: List<Song>, index: Int) {
        if (songs.isEmpty()) return
        scope.launch { PlayerController.playQueue(context, songs, index) }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(top = 8.dp, bottom = 220.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { nav.navigate(Routes.CHAT) }) {
                    Icon(Icons.Rounded.Forum, contentDescription = "聊天室")
                }
                IconButton(onClick = {
                    nav.navigate(Routes.SETTINGS) { launchSingleTop = true }
                }) {
                    Icon(
                        Icons.Rounded.Settings,
                        contentDescription = stringResource(R.string.app_tab_settings),
                    )
                }
            }
        }

        // 首页顶部远程公告入口
        item {
            androidx.compose.material3.Surface(
                shape = RoundedCornerShape(18.dp),
                color = if (AppTheme.isMiuix || AppTheme.isLiquidGlass) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceContainerHigh,
                border = if (AppTheme.isLiquidGlass) BorderStroke(1.dp, liquidGlassBorderBrush(AppTheme.isDark())) else null,
                shadowElevation = if (AppTheme.isMiuix) 1.dp else if (AppTheme.isLiquidGlass) 4.dp else 0.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .clickable { nav.navigate(Routes.NOTICE) { launchSingleTop = true } },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        Icons.Rounded.Campaign,
                        contentDescription = "远程公告",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "远程公告",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            if (noticeUnread) {
                                Spacer(Modifier.width(6.dp))
                                Box(
                                    Modifier.size(6.dp).clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.error)
                                )
                            }
                        }
                        Text(
                            noticeBrief.lineSequence().firstOrNull { it.isNotBlank() }?.trim()
                                ?: "查看最新远程公告，点击进入提交用户反馈",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text("查看 ›", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
        }

        // 首页顶部搜索入口：替代底栏的搜索 tab，点击进入完整搜索页
        if (!AppGraph.store.hideNavSearch) {
            item {
                androidx.compose.material3.Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = if (AppTheme.isMiuix || AppTheme.isLiquidGlass) {
                        MaterialTheme.colorScheme.surface
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    border = if (AppTheme.isLiquidGlass) {
                        BorderStroke(1.dp, liquidGlassBorderBrush(AppTheme.isDark()))
                    } else null,
                    shadowElevation = if (AppTheme.isMiuix) 1.dp else if (AppTheme.isLiquidGlass) 6.dp else 0.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .clickable {
                            nav.navigate(Routes.SEARCH) { launchSingleTop = true }
                        },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            Icons.Rounded.Search,
                            contentDescription = stringResource(R.string.app_tab_search),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            stringResource(R.string.search_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        if (dailySongs.isNotEmpty()) {
            item {
                DailyHomeCard(
                    songs = dailySongs,
                    onOpen = { nav.navigate(Routes.DAILY) { launchSingleTop = true } },
                    onPlay = { play(dailySongs, 0) },
                )
            }
        }

        if (hots.isNotEmpty()) {
            item {
                SectionHeader(title = stringResource(R.string.home_hot_search))
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp)) {
                    items(hots, key = { it }) { word ->
                        SuggestionChip(
                            onClick = {
                                SearchQueryBus.pending = word
                                nav.navigate(Routes.SEARCH) {
                                    launchSingleTop = true
                                }
                            },
                            label = { Text(word, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            modifier = Modifier.padding(end = 8.dp),
                        )
                    }
                }
            }
        }

        // 「正在直播中」：B 站直播入口，点了先问从哪进
        if (lives.isNotEmpty()) {
            item {
                SectionHeader(title = stringResource(R.string.live_home_section))
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(lives, key = { it.roomId }) { room ->
                        LiveRoomCard(room = room, onClick = { livePicker = room.roomId })
                    }
                }
            }
        }

        if (hotSongs.isNotEmpty()) {
            item {
                SectionHeader(
                    title = stringResource(R.string.home_hot_rank),
                    action = stringResource(R.string.home_play_all),
                    onAction = { play(hotSongs, 0) },
                )
                Text(
                    stringResource(R.string.home_hot_rank_note),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(hotSongs, key = { it.id }) { song ->
                        val index = hotSongs.indexOf(song)
                        Column(
                            Modifier
                                .width(116.dp)
                                .clickable { play(hotSongs, index) },
                        ) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(12.dp)),
                            ) {
                                AsyncImage(
                                    model = song.cover,
                                    contentDescription = song.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                song.name,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                song.artist,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        item {
            Column(Modifier.fillMaxWidth()) {
                SectionHeader(
                    title = stringResource(R.string.home_anime_recommend),
                    action = stringResource(R.string.home_refresh_batch),
                    onAction = { animeBatch++ },
                )
                if (animeRec.isEmpty()) {
                    Text(
                        stringResource(R.string.home_loading),
                        Modifier.padding(start = 16.dp, top = 8.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(animeRec, key = { it.id }) { subject ->
                        Column(
                            Modifier.width(114.dp).clickable {
                                nav.navigate(Routes.bangumi(subject.id)) { launchSingleTop = true }
                            },
                        ) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(0.72f)
                                    .clip(RoundedCornerShape(12.dp)),
                            ) {
                                AsyncImage(
                                    model = subject.cover,
                                    contentDescription = subject.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                subject.title,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (subject.ratingScore > 0.0) {
                                Text(
                                    "★ %.1f".format(Locale.US, subject.ratingScore),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            Column(Modifier.fillMaxWidth()) {
                SectionHeader(
                    title = stringResource(R.string.home_novel_recommend),
                    action = stringResource(R.string.home_refresh_batch),
                    onAction = { novelBatch++ },
                )
                if (novelRec.isEmpty() && novelRecLoading) {
                    Text(
                        stringResource(R.string.home_loading),
                        Modifier.padding(start = 16.dp, top = 8.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(novelRec, key = { it.id }) { book ->
                        Column(
                            Modifier.width(110.dp).clickable {
                                nav.navigate(Routes.novelBook(book.id)) { launchSingleTop = true }
                            },
                        ) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(0.75f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)),
                            ) {
                                Text(
                                    book.title.take(1),
                                    modifier = Modifier.align(Alignment.Center),
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                if (book.cover.isNotBlank()) {
                                    AsyncImage(
                                        model = book.cover,
                                        contentDescription = book.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                book.title,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                book.author,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { nav.navigate(Routes.NOVEL) { launchSingleTop = true } }) {
                        Text(stringResource(R.string.home_novel_enter))
                    }
                }
            }
        }

        if (qqPlaylists.isNotEmpty() || loading) {
            item {
                SectionHeader(
                    title = stringResource(R.string.home_qq_playlists),
                    action = stringResource(R.string.home_refresh_batch),
                    onAction = { refreshKey++ },
                )
                if (qqPlaylists.isEmpty() && loading) {
                    Text(
                        stringResource(R.string.home_loading),
                        Modifier.padding(horizontal = 16.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(qqPlaylists, key = { it.id }) { p ->
                        Column(
                            Modifier
                                .width(132.dp)
                                .clickable { nav.navigate(Routes.playlist(p.source, p.id)) },
                        ) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(12.dp)),
                            ) {
                                AsyncImage(
                                    model = p.cover,
                                    contentDescription = p.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                p.name,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                p.author,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        if (!loading && hotSongs.isEmpty() && animeRec.isEmpty() && novelRec.isEmpty() && qqPlaylists.isEmpty()) {
            item {
                Text(
                    stringResource(R.string.home_offline_retry),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(24.dp),
                )
            }
        }
    }

    // 进直播间前先问从哪进：1. 本软件内观看  2. 在 B 站 APP 打开（与 UP 主页共用一个弹窗）
    LiveRoomEntryDialog(roomId = livePicker, nav = nav, onDismiss = { livePicker = null })
}

/** NeriPlayer 风格「每日推荐」卡片：点卡片看完整列表，点播放键直接播。 */
@Composable
private fun DailyHomeCard(
    songs: List<Song>,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
) {
    Card(
        onClick = onOpen,
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
        ),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
    ) {
        val today = remember { LocalDate.now() }
        val month = remember(today) { today.month.getDisplayName(TextStyle.SHORT, Locale.getDefault()) }
        Row(
            Modifier.padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                Modifier
                    .size(width = 52.dp, height = 58.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.65f)),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    month,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
                Text(
                    today.dayOfMonth.toString(),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.daily_recommend),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    stringResource(R.string.home_daily_subtitle, songs.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onPlay) {
                Icon(
                    Icons.Rounded.PlayArrow,
                    contentDescription = stringResource(R.string.home_play_all),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

/** 首页「正在直播中」的一张卡片：封面 + LIVE 角标 + 标题 + 主播/分区。 */
@Composable
private fun LiveRoomCard(room: BiliLiveRoom, onClick: () -> Unit) {
    Column(
        Modifier
            .width(152.dp)
            .clickable(onClick = onClick),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            AsyncImage(
                model = room.cover,
                contentDescription = room.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .background(Color(0xFFFF3B30), RoundedCornerShape(4.dp))
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            ) {
                Text(
                    "LIVE",
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                )
            }
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
                    .background(Color(0xA6000000), RoundedCornerShape(4.dp))
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            ) {
                val watched = room.watchedText.ifBlank { room.online.toString() }
                Text(
                    // 接口有时直接给 text_large「1.6万人看过」，本身就带「人」，别再拼一遍
                    if ('人' in watched) {
                        watched
                    } else {
                        stringResource(R.string.live_watchers, watched)
                    },
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            room.title,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            minLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(
                model = room.anchorFace,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            )
            Spacer(Modifier.width(5.dp))
            Text(
                listOf(room.anchorName, room.areaName)
                    .filter { it.isNotBlank() }
                    .joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
