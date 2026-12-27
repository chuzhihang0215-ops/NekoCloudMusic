package top.aryun.cloudmusic.ui.screen

import android.webkit.CookieManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.PlayerView
import androidx.navigation.NavController
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import top.aryun.cloudmusic.R
import top.aryun.cloudmusic.core.AppGraph
import top.aryun.cloudmusic.core.bangumi.BangumiApi
import top.aryun.cloudmusic.core.bangumi.BangumiSubject
import top.aryun.cloudmusic.core.anime.AnimeDownloadManager
import top.aryun.cloudmusic.core.anime.AnimeEpisode
import top.aryun.cloudmusic.core.anime.AnimeRoad
import top.aryun.cloudmusic.core.anime.AnimeRule
import top.aryun.cloudmusic.core.anime.AnimeRuleEngine
import top.aryun.cloudmusic.core.anime.AnimeRuleRepository
import top.aryun.cloudmusic.core.anime.RuleSearchItem
import top.aryun.cloudmusic.player.PlayerController
import top.aryun.cloudmusic.ui.components.AnimeVideoResolver
import top.aryun.cloudmusic.ui.components.ResolvedVideo

private data class VideoQualityOption(
    val label: String,
    val group: TrackGroup,
    val trackIndex: Int,
    val height: Int,
)

private data class CombinedHit(
    val rule: AnimeRule,
    val item: RuleSearchItem,
    val score: Int,
)

private fun normalizeTitle(value: String): String {
    var text = value.lowercase()
    text = text.replace(Regex("第[一二三四五六七八九十0-9]+季"), "")
    text = text.replace(Regex("season\\s*[0-9]+"), "")
    text = text.replace(Regex("[\\s\\p{Punct}，。、！？：；（）【】《》·～~]+"), "")
    return text
}

/** 规则搜索结果与 Bangumi 条目的匹配度；年份一致优先，电影/解说/预告降权。 */
private fun titleScore(subject: BangumiSubject?, item: RuleSearchItem): Int {
    if (subject == null) return 0
    val title = normalizeTitle(subject.title)
    val name = normalizeTitle(item.name)
    if (title.isBlank() || name.isBlank()) return 0
    var score = when {
        title == name -> 100
        name.contains(title) -> 80
        title.contains(name) -> 60
        else -> return 0
    }
    val subjectYear = subject.date.take(4)
    if (subjectYear.length == 4) {
        val itemYear = item.year.take(4)
        if (itemYear.length == 4) score += if (itemYear == subjectYear) 30 else -25
    }
    if (item.name.contains("电影") || item.name.contains("解说") || item.name.contains("预告")) {
        score -= 35
    }
    if (item.name.contains("总集篇")) score -= 15
    return score
}

/**
 * 在线播放页：规则源 → 搜索番剧 → 选集 → WebView 解析 → ExoPlayer。
 * 播放器下方的剧集列表始终可见，清晰度从 ExoPlayer 的实际视频轨道生成。
 */
@Composable
fun AnimePlayerScreen(nav: NavController, subjectId: Int) {
    val context = LocalContext.current
    val store = AppGraph.bangumiStore
    val autoQualityLabel = stringResource(R.string.anime_player_quality_auto)
    val noSourceMessage = stringResource(R.string.anime_player_auto_no_sources)
    val autoSourceLabel = stringResource(R.string.anime_player_auto_source)
    var subject by remember { mutableStateOf<BangumiSubject?>(null) }
    var rules by remember { mutableStateOf<List<AnimeRule>>(emptyList()) }
    var rulesLoading by remember { mutableStateOf(true) }
    var rulesError by remember { mutableStateOf<String?>(null) }
    var rulesNonce by remember { mutableIntStateOf(0) }
    var ruleDialog by remember { mutableStateOf(false) }
    var selectedRule by remember { mutableStateOf<AnimeRule?>(null) }
    var searchResults by remember { mutableStateOf<List<RuleSearchItem>>(emptyList()) }
    var searchLoading by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf<String?>(null) }
    var searchNonce by remember { mutableIntStateOf(0) }
    var manualSearchActive by remember { mutableStateOf(false) }
    var autoMode by remember { mutableStateOf(true) }
    var autoNonce by remember { mutableIntStateOf(0) }
    var combinedHits by remember { mutableStateOf<List<CombinedHit>>(emptyList()) }
    var combinedLoading by remember { mutableStateOf(false) }
    var combinedDone by remember { mutableIntStateOf(0) }
    var combinedTotal by remember { mutableIntStateOf(0) }
    var combinedError by remember { mutableStateOf<String?>(null) }
    var selectedResult by remember { mutableStateOf<RuleSearchItem?>(null) }
    var roads by remember { mutableStateOf<List<AnimeRoad>>(emptyList()) }
    var roadsLoading by remember { mutableStateOf(false) }
    var roadsError by remember { mutableStateOf<String?>(null) }
    var chapterNonce by remember { mutableIntStateOf(0) }
    var roadIndex by remember { mutableIntStateOf(0) }
    var selectedEpisode by remember { mutableStateOf<AnimeEpisode?>(null) }
    var resolving by remember { mutableStateOf(false) }
    var resolveError by remember { mutableStateOf<String?>(null) }
    var videoUrl by remember { mutableStateOf<String?>(null) }
    var videoMime by remember { mutableStateOf<String?>(null) }
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var trackSelector by remember { mutableStateOf<DefaultTrackSelector?>(null) }
    var qualityOptions by remember { mutableStateOf<List<VideoQualityOption>>(emptyList()) }
    var qualityLabel by remember { mutableStateOf(autoQualityLabel) }
    var qualityDialog by remember { mutableStateOf(false) }
    var playerError by remember { mutableStateOf<String?>(null) }
    var episodeSelecting by remember { mutableStateOf(false) }
    var selectedEpisodeKeys by remember { mutableStateOf(setOf<String>()) }
    var downloadResolveQueue by remember { mutableStateOf<List<AnimeEpisode>>(emptyList()) }
    var downloadResolveEpisode by remember { mutableStateOf<AnimeEpisode?>(null) }

    fun clearEpisodeSelection() {
        episodeSelecting = false
        selectedEpisodeKeys = emptySet()
    }

    fun toggleEpisodeSelection(index: Int) {
        val key = "$roadIndex:$index"
        selectedEpisodeKeys = if (key in selectedEpisodeKeys) selectedEpisodeKeys - key else selectedEpisodeKeys + key
    }

    fun selectRule(rule: AnimeRule?) {
        clearEpisodeSelection()
        autoMode = false
        manualSearchActive = true
        selectedRule = rule
        ruleDialog = false
        selectedResult = null
        searchResults = emptyList()
        searchError = null
        roads = emptyList()
        roadsError = null
        selectedEpisode = null
        videoUrl = null
        resolving = false
        resolveError = null
        playerError = null
        searchNonce++
    }

    fun selectCombinedHit(hit: CombinedHit) {
        clearEpisodeSelection()
        manualSearchActive = false
        selectedRule = hit.rule
        selectedResult = hit.item
        roads = emptyList()
        roadsError = null
        selectedEpisode = null
        videoUrl = null
        resolving = false
        resolveError = null
        playerError = null
        chapterNonce++
    }

    fun startAutoSearch() {
        clearEpisodeSelection()
        autoMode = true
        manualSearchActive = false
        selectedRule = null
        selectedResult = null
        searchResults = emptyList()
        searchError = null
        roads = emptyList()
        roadsError = null
        selectedEpisode = null
        videoUrl = null
        resolving = false
        resolveError = null
        playerError = null
        combinedHits = emptyList()
        combinedError = null
        autoNonce++
        ruleDialog = false
    }

    fun backToResults() {
        clearEpisodeSelection()
        selectedResult = null
        roads = emptyList()
        roadsError = null
        roadsLoading = false
        selectedEpisode = null
        videoUrl = null
        resolving = false
        resolveError = null
        playerError = null
        chapterNonce++
    }

    fun selectResult(item: RuleSearchItem) {
        clearEpisodeSelection()
        selectedResult = item
        roads = emptyList()
        roadsError = null
        selectedEpisode = null
        videoUrl = null
        resolving = false
        resolveError = null
        playerError = null
        chapterNonce++
    }

    fun playEpisode(episode: AnimeEpisode) {
        selectedEpisode = episode
        videoUrl = null
        playerError = null
        resolveError = null
        val lower = episode.url.lowercase().substringBefore('?')
        if (lower.endsWith(".m3u8") || lower.endsWith(".mp4")) {
            videoMime = if (lower.endsWith(".m3u8")) "application/x-mpegURL" else "video/mp4"
            videoUrl = episode.url
            resolving = false
        } else {
            videoMime = null
            resolving = true
        }
    }

    fun advanceDownloadResolve() {
        val next = downloadResolveQueue.firstOrNull()
        downloadResolveQueue = downloadResolveQueue.drop(1)
        downloadResolveEpisode = next
    }

    fun downloadSelectedEpisodes() {
        val road = roads.getOrNull(roadIndex) ?: return
        val selected = road.episodes.mapIndexedNotNull { index, episode ->
            if ("$roadIndex:$index" in selectedEpisodeKeys) episode else null
        }
        if (selected.isEmpty()) {
            Toast.makeText(
                context,
                context.getString(R.string.anime_download_need_select),
                Toast.LENGTH_SHORT,
            ).show()
            return
        }
        val title = subject?.title.orEmpty()
        val direct = ArrayList<AnimeEpisode>()
        val needResolve = ArrayList<AnimeEpisode>()
        for (episode in selected) {
            val path = episode.url.lowercase().substringBefore('?')
            if (path.endsWith(".m3u8") || path.endsWith(".mp4")) direct.add(episode)
            else needResolve.add(episode)
        }
        var added = 0
        for (episode in direct) {
            val mime = if (episode.url.lowercase().substringBefore('?').endsWith(".m3u8")) {
                "application/x-mpegURL"
            } else {
                "video/mp4"
            }
            if (AnimeDownloadManager.enqueue(subjectId, title, episode.name, episode.url, mime, episode.url)) {
                added++
            }
        }
        if (added > 0) {
            Toast.makeText(
                context,
                context.getString(R.string.anime_download_queued, added),
                Toast.LENGTH_SHORT,
            ).show()
        }
        if (needResolve.isNotEmpty()) {
            downloadResolveQueue = needResolve.drop(1)
            downloadResolveEpisode = needResolve.first()
            Toast.makeText(
                context,
                context.getString(R.string.anime_download_resolve_start, needResolve.size),
                Toast.LENGTH_SHORT,
            ).show()
        }
        clearEpisodeSelection()
    }

    LaunchedEffect(Unit) {
        PlayerController.pause()
        subject = runCatching { BangumiApi.detail(subjectId) }.getOrNull()
    }

    LaunchedEffect(rulesNonce) {
        rulesLoading = true
        rulesError = null
        runCatching { AnimeRuleRepository.load(force = rulesNonce > 0) }
            .onSuccess { list ->
                rules = list
                val current = selectedRule
                if (current != null && list.none { it.name == current.name }) {
                    autoMode = true
                    manualSearchActive = false
                    selectedRule = null
                    selectedResult = null
                    roads = emptyList()
                    combinedHits = emptyList()
                }
            }
            .onFailure { rulesError = it.message ?: "规则加载失败" }
        rulesLoading = false
    }

    LaunchedEffect(selectedRule?.name, searchNonce, subject, manualSearchActive) {
        if (!manualSearchActive) return@LaunchedEffect
        val rule = selectedRule ?: return@LaunchedEffect
        val title = subject?.title.orEmpty()
        if (title.isBlank()) return@LaunchedEffect
        searchLoading = true
        searchError = null
        searchResults = emptyList()
        runCatching { AnimeRuleEngine.search(rule, title) }
            .onSuccess { searchResults = it }
            .onFailure { searchError = it.message ?: "搜索失败" }
        searchLoading = false
    }

    LaunchedEffect(rules, subject, autoNonce, autoMode, selectedResult) {
        if (!autoMode || selectedResult != null) return@LaunchedEffect
        val title = subject?.title.orEmpty()
        val currentSubject = subject ?: return@LaunchedEffect
        if (rules.isEmpty() || title.isBlank()) return@LaunchedEffect
        val enabled = rules.filter { store.isRuleEnabled(it.name) && !it.requiresCaptcha }
        if (enabled.isEmpty()) {
            combinedHits = emptyList()
            combinedLoading = false
            combinedError = noSourceMessage
            return@LaunchedEffect
        }
        combinedLoading = true
        combinedError = null
        combinedHits = emptyList()
        combinedDone = 0
        combinedTotal = enabled.size
        val collected = mutableListOf<CombinedHit>()
        coroutineScope {
            enabled.forEach { rule ->
                launch {
                    val best = withTimeoutOrNull(20_000L) {
                        runCatching {
                            val items = AnimeRuleEngine.search(rule, title)
                            items.map { it to titleScore(currentSubject, it) }
                                .filter { it.second > 0 }
                                .maxByOrNull { it.second }
                                ?.let { CombinedHit(rule, it.first, it.second) }
                        }.getOrNull()
                    }
                    if (best != null) collected.add(best)
                    combinedDone = (combinedDone + 1).coerceAtMost(enabled.size)
                }
            }
        }
        combinedHits = collected.sortedWith(
            compareByDescending<CombinedHit> { it.score }.thenBy { it.rule.name },
        )
        combinedLoading = false
    }

    LaunchedEffect(selectedResult, chapterNonce) {
        val result = selectedResult ?: return@LaunchedEffect
        val rule = selectedRule ?: return@LaunchedEffect
        roadsLoading = true
        roadsError = null
        roads = emptyList()
        roadIndex = 0
        selectedEpisode = null
        videoUrl = null
        resolving = false
        resolveError = null
        runCatching { AnimeRuleEngine.chapters(rule, result.src) }
            .onSuccess { list ->
                roads = list
                val direct = list.indexOfFirst { road ->
                    road.episodes.any { episode ->
                        val path = episode.url.lowercase().substringBefore('?')
                        path.endsWith(".m3u8") || path.endsWith(".mp4")
                    }
                }
                if (direct >= 0) roadIndex = direct
            }
            .onFailure { roadsError = it.message ?: "剧集加载失败" }
        roadsLoading = false
    }

    val currentRoads by rememberUpdatedState(roads)
    val currentRoadIndex by rememberUpdatedState(roadIndex)
    val currentEpisode by rememberUpdatedState(selectedEpisode)
    val currentAutoPlay by rememberUpdatedState(AppGraph.bangumiStore.autoPlay)

    LaunchedEffect(videoUrl, videoMime, selectedEpisode?.url) {
        player = null
        trackSelector = null
        qualityOptions = emptyList()
        qualityLabel = autoQualityLabel
        playerError = null
        val url = videoUrl ?: return@LaunchedEffect
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            playerError = "视频地址无效"
            return@LaunchedEffect
        }
        val exo = try {
            val selector = DefaultTrackSelector(context)
            val tags = HashMap<String, String>()
            tags["User-Agent"] = AnimeRuleEngine.DEFAULT_UA
            selectedEpisode?.url?.let { tags["Referer"] = it }
            val cookie = listOfNotNull(
                runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull(),
                selectedEpisode?.url?.let {
                    runCatching { CookieManager.getInstance().getCookie(it) }.getOrNull()
                },
            ).filter { it.isNotBlank() }.distinct().joinToString("; ")
            if (cookie.isNotBlank()) tags["Cookie"] = cookie
            val dataSource = OkHttpDataSource.Factory(
                OkHttpClient.Builder().followRedirects(true).build(),
            )
                .setUserAgent(AnimeRuleEngine.DEFAULT_UA)
                .setDefaultRequestProperties(tags)
            val mediaItem = MediaItem.Builder().setUri(url).apply {
                videoMime?.takeIf { it.isNotBlank() }?.let { setMimeType(it) }
            }.build()
            val built = ExoPlayer.Builder(context).setTrackSelector(selector).build()
            built.setMediaSource(DefaultMediaSourceFactory(dataSource).createMediaSource(mediaItem))
            built.addListener(object : Player.Listener {
                override fun onTracksChanged(tracks: Tracks) {
                    qualityOptions = buildQualityOptions(tracks)
                }

                override fun onPlayerError(error: PlaybackException) {
                    playerError = error.message ?: "播放失败"
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState != Player.STATE_ENDED || !currentAutoPlay) return
                    val road = currentRoads.getOrNull(currentRoadIndex) ?: return
                    val index = road.episodes.indexOfFirst { it.url == currentEpisode?.url }
                    val next = road.episodes.getOrNull(index + 1) ?: return
                    playEpisode(next)
                }
            })
            built.prepare()
            built.playWhenReady = true
            player = built
            trackSelector = selector
            built
        } catch (t: Throwable) {
            playerError = t.message ?: "播放器初始化失败"
            null
        }
        if (exo == null) return@LaunchedEffect
    }

    val activePlayer = player
    DisposableEffect(activePlayer) {
        onDispose { activePlayer?.release() }
    }

    fun applyQuality(option: VideoQualityOption?) {
        val selector = trackSelector ?: return
        val builder = selector.buildUponParameters()
            .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
            .setForceHighestSupportedBitrate(false)
        if (option != null) {
            builder.setOverrideForType(TrackSelectionOverride(option.group, option.trackIndex))
        }
        selector.setParameters(builder.build())
        qualityLabel = option?.label ?: autoQualityLabel
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { nav.popBackStack() }) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.bangumi_detail_back),
                )
            }
            Text(
                subject?.title ?: stringResource(R.string.anime_player_title),
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            TextButton(onClick = { ruleDialog = true }) {
                Text(stringResource(R.string.anime_player_switch_source))
            }
        }

        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            when {
                player != null -> AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            layoutParams = android.view.ViewGroup.LayoutParams(
                                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            useController = true
                        }
                    },
                    update = { view -> view.player = player },
                    modifier = Modifier.fillMaxSize(),
                )
                resolving -> Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(color = Color.White)
                    Text(
                        stringResource(R.string.anime_player_resolving),
                        color = Color.White,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                else -> Text(
                    if (selectedEpisode == null) stringResource(R.string.anime_player_select_source)
                    else stringResource(R.string.anime_player_resolving),
                    color = Color.White.copy(alpha = 0.8f),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (resolving && selectedEpisode != null) {
                AnimeVideoResolver(
                    episodeUrl = selectedEpisode!!.url,
                    onResolved = { resolved: ResolvedVideo ->
                        videoUrl = resolved.url
                        videoMime = resolved.mimeType
                        resolving = false
                    },
                    onError = { message ->
                        resolveError = message
                        resolving = false
                    },
                )
            }
            downloadResolveEpisode?.let { episode ->
                val current = episode
                AnimeVideoResolver(
                    episodeUrl = current.url,
                    onResolved = { resolved: ResolvedVideo ->
                        if (downloadResolveEpisode?.url == current.url) {
                            AnimeDownloadManager.enqueue(
                                subjectId = subjectId,
                                subjectTitle = subject?.title.orEmpty(),
                                episodeName = current.name,
                                url = resolved.url,
                                mimeType = resolved.mimeType,
                                referer = current.url,
                            )
                            advanceDownloadResolve()
                        }
                    },
                    onError = { message ->
                        if (downloadResolveEpisode?.url == current.url) {
                            Toast.makeText(
                                context,
                                context.getString(R.string.anime_download_resolve_failed, message),
                                Toast.LENGTH_SHORT,
                            ).show()
                            advanceDownloadResolve()
                        }
                    },
                )
            }
        }

        if (playerError != null || resolveError != null) {
            Text(
                playerError ?: resolveError.orEmpty(),
                Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        LazyColumn(
            Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            item {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.anime_player_source) + "：" +
                            (selectedRule?.name ?: if (autoMode) autoSourceLabel else "—"),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (videoUrl != null) {
                        TextButton(onClick = { qualityDialog = true }) {
                            Text(
                                stringResource(R.string.anime_player_quality) + "：" +
                                    qualityLabel,
                            )
                        }
                    }
                }
            }
            if (selectedEpisode != null) {
                item {
                    Text(
                        stringResource(
                            R.string.anime_player_now_playing,
                            selectedEpisode?.name.orEmpty(),
                        ),
                        Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            downloadResolveEpisode?.let { episode ->
                item {
                    Text(
                        stringResource(
                            R.string.anime_download_resolving,
                            episode.name,
                            downloadResolveQueue.size,
                        ),
                        Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
            }
            if (rulesLoading) {
                item { LoadingRow(stringResource(R.string.anime_player_loading_rules)) }
            }
            rulesError?.let { message ->
                item { ErrorRow(message) { rulesNonce++ } }
            }
            if (selectedResult == null) {
                if (autoMode) {
                    if (combinedLoading) {
                        item {
                            LoadingRow(
                                stringResource(
                                    R.string.anime_player_auto_searching,
                                    combinedDone,
                                    combinedTotal,
                                ),
                            )
                        }
                    }
                    combinedError?.let { message ->
                        item { ErrorRow(message) { autoNonce++ } }
                    }
                    if (!combinedLoading && combinedError == null && combinedHits.isEmpty()) {
                        item {
                            Text(
                                stringResource(R.string.anime_player_auto_empty),
                                Modifier.padding(16.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (!combinedLoading) {
                        items(combinedHits) { hit ->
                            CombinedHitRow(hit) { selectCombinedHit(hit) }
                        }
                    }
                } else if (selectedRule == null && !rulesLoading) {
                    item {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { ruleDialog = true }
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                stringResource(R.string.anime_player_select_source),
                                Modifier.weight(1f),
                            )
                            Icon(
                                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = null,
                            )
                        }
                    }
                } else if (manualSearchActive) {
                    if (searchLoading) {
                        item { LoadingRow(stringResource(R.string.anime_player_searching)) }
                    }
                    searchError?.let { message ->
                        item { ErrorRow(message) { searchNonce++ } }
                    }
                    if (!searchLoading && searchError == null) {
                        if (searchResults.isEmpty()) {
                            item {
                                Text(
                                    stringResource(R.string.anime_player_no_results),
                                    Modifier.padding(16.dp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else {
                            items(searchResults) { item ->
                                SearchResultRow(item) { selectResult(item) }
                            }
                        }
                    }
                }
            }
            if (selectedResult != null) {
                val result = selectedResult!!
                item {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                result.name,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val meta = listOf(
                                selectedRule?.name.orEmpty(),
                                result.year,
                                result.remarks,
                            ).filter { it.isNotBlank() }.joinToString(" · ")
                            if (meta.isNotBlank()) {
                                Text(
                                    meta,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        TextButton(onClick = { backToResults() }) {
                            Text(stringResource(R.string.anime_player_back_results))
                        }
                    }
                }
                if (roadsLoading) {
                    item { LoadingRow(stringResource(R.string.anime_player_loading_chapters)) }
                }
                roadsError?.let { message ->
                    item { ErrorRow(message) { chapterNonce++ } }
                }
                if (roadsLoading.not() && roadsError == null && roads.isEmpty()) {
                    item {
                        Text(
                            stringResource(R.string.anime_player_no_playable),
                            Modifier.padding(16.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (roads.isNotEmpty()) {
                    val road = roads.getOrNull(roadIndex.coerceIn(0, roads.lastIndex))
                    item {
                        LazyRow(
                            Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(roads.indices.toList(), key = { it }) { index ->
                                FilterChip(
                                    selected = index == roadIndex,
                                    onClick = {
                                        roadIndex = index
                                        selectedEpisode = null
                                        videoUrl = null
                                        resolving = false
                                        resolveError = null
                                        playerError = null
                                        clearEpisodeSelection()
                                    },
                                    label = { Text(roads[index].name) },
                                )
                            }
                        }
                    }
                    if (road != null) {
                        val selectedCount = road.episodes.indices.count {
                            "$roadIndex:$it" in selectedEpisodeKeys
                        }
                        val allSelected = road.episodes.isNotEmpty() && selectedCount == road.episodes.size
                        if (episodeSelecting) {
                            item {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        stringResource(R.string.anime_download_selected, selectedCount),
                                        Modifier.weight(1f),
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                    TextButton(onClick = {
                                        selectedEpisodeKeys = if (allSelected) {
                                            emptySet()
                                        } else {
                                            road.episodes.indices
                                                .map { "$roadIndex:$it" }
                                                .toSet()
                                        }
                                    }) {
                                        Text(
                                            stringResource(
                                                if (allSelected) R.string.anime_download_none
                                                else R.string.anime_download_all,
                                            ),
                                        )
                                    }
                                    TextButton(
                                        enabled = selectedCount > 0,
                                        onClick = { downloadSelectedEpisodes() },
                                    ) {
                                        Text(stringResource(R.string.anime_download_start))
                                    }
                                    TextButton(onClick = { clearEpisodeSelection() }) {
                                        Text(stringResource(R.string.anime_download_cancel))
                                    }
                                }
                            }
                        } else {
                            item {
                                Text(
                                    stringResource(R.string.anime_download_long_press),
                                    Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        itemsIndexed(road.episodes) { index, episode ->
                            val key = "$roadIndex:$index"
                            EpisodeRow(
                                episode = episode,
                                selected = selectedEpisode?.url == episode.url,
                                selecting = episodeSelecting,
                                checked = key in selectedEpisodeKeys,
                                onClick = {
                                    if (episodeSelecting) {
                                        toggleEpisodeSelection(index)
                                    } else {
                                        playEpisode(episode)
                                    }
                                },
                                onLongClick = {
                                    if (!episodeSelecting) {
                                        episodeSelecting = true
                                        selectedEpisodeKeys = setOf(key)
                                    } else {
                                        toggleEpisodeSelection(index)
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    if (ruleDialog) {
        AlertDialog(
            onDismissRequest = { ruleDialog = false },
            title = { Text(stringResource(R.string.anime_player_select_source)) },
            text = {
                LazyColumn(Modifier.heightIn(max = 400.dp)) {
                    if (rulesLoading) {
                        item { LoadingRow(stringResource(R.string.anime_player_loading_rules)) }
                    }
                    rulesError?.let { message ->
                        item { ErrorRow(message) { rulesNonce++ } }
                    }
                    item {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { startAutoSearch() }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                stringResource(R.string.anime_player_auto_search),
                                Modifier.weight(1f),
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Icon(
                                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    items(rules, key = { it.name }) { rule ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selectRule(rule)
                                    ruleDialog = false
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(rule.name, Modifier.weight(1f))
                            if (!store.isRuleEnabled(rule.name)) {
                                Text(
                                    stringResource(R.string.bangumi_settings_rules_disabled),
                                    Modifier.padding(horizontal = 6.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                            if (rule.requiresCaptcha) {
                                Text(
                                    stringResource(R.string.anime_player_rule_requires_captcha),
                                    Modifier.padding(horizontal = 6.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                            Text(
                                "v" + rule.version,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { rulesNonce++ }) {
                    Text(stringResource(R.string.bangumi_settings_rules_refresh))
                }
            },
            dismissButton = {
                TextButton(onClick = { ruleDialog = false }) {
                    Text(stringResource(R.string.set_cancel))
                }
            },
        )
    }

    if (qualityDialog) {
        AlertDialog(
            onDismissRequest = { qualityDialog = false },
            title = { Text(stringResource(R.string.anime_player_quality)) },
            text = {
                Column {
                    QualityRow(autoQualityLabel, selected = qualityLabel == autoQualityLabel) {
                        qualityDialog = false
                        applyQuality(null)
                    }
                    if (qualityOptions.isEmpty()) {
                        Text(
                            stringResource(R.string.anime_player_quality_unavailable),
                            Modifier.padding(vertical = 8.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        qualityOptions.forEach { option ->
                            QualityRow(option.label, selected = qualityLabel == option.label) {
                                qualityDialog = false
                                applyQuality(option)
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { qualityDialog = false }) {
                    Text(stringResource(R.string.set_cancel))
                }
            },
        )
    }
}

private fun buildQualityOptions(tracks: Tracks): List<VideoQualityOption> {
    val out = ArrayList<VideoQualityOption>()
    val seen = HashSet<Int>()
    for (group in tracks.groups) {
        if (group.type != C.TRACK_TYPE_VIDEO) continue
        for (i in 0 until group.length) {
            val format = group.getTrackFormat(i)
            val height = format.height
            if (height <= 0) continue
            if (!seen.add(height)) continue
            out.add(
                VideoQualityOption(
                    label = "${height}p",
                    group = group.mediaTrackGroup,
                    trackIndex = i,
                    height = height,
                ),
            )
        }
    }
    return out.sortedByDescending { it.height }
}

@Composable
private fun SearchResultRow(item: RuleSearchItem, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(item.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val meta = listOf(item.year, item.remarks).filter { it.isNotBlank() }.joinToString(" · ")
            if (meta.isNotBlank()) {
                Text(
                    meta,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun CombinedHitRow(hit: CombinedHit, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(hit.item.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val meta = listOf(
                hit.rule.name,
                hit.item.year,
                hit.item.remarks,
            ).filter { it.isNotBlank() }.joinToString(" · ")
            if (meta.isNotBlank()) {
                Text(
                    meta,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EpisodeRow(
    episode: AnimeEpisode,
    selected: Boolean,
    selecting: Boolean,
    checked: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selecting) {
            Checkbox(
                checked = checked,
                onCheckedChange = { onClick() },
                modifier = Modifier.size(24.dp),
            )
        } else {
            Icon(
                Icons.Filled.PlayArrow,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            episode.name,
            Modifier.weight(1f).padding(start = 8.dp),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun LoadingRow(text: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        Text(text, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ErrorRow(message: String, onRetry: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            message,
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
        TextButton(onClick = onRetry) { Text(stringResource(R.string.anime_player_retry)) }
    }
}

@Composable
private fun QualityRow(label: String, selected: Boolean, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            if (selected) "✓ $label" else label,
            Modifier.fillMaxWidth(),
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
    }
}
