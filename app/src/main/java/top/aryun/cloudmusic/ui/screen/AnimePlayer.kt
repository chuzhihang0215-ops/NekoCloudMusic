package top.aryun.cloudmusic.ui.screen

import android.webkit.CookieManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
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
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.PlayerView
import androidx.navigation.NavController
import top.aryun.cloudmusic.R
import top.aryun.cloudmusic.core.AppGraph
import top.aryun.cloudmusic.core.bangumi.BangumiApi
import top.aryun.cloudmusic.core.bangumi.BangumiSubject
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

/**
 * 在线播放页：规则源 → 搜索番剧 → 选集 → WebView 解析 → ExoPlayer。
 * 播放器下方的剧集列表始终可见，清晰度从 ExoPlayer 的实际视频轨道生成。
 */
@Composable
fun AnimePlayerScreen(nav: NavController, subjectId: Int) {
    val context = LocalContext.current
    val autoQualityLabel = stringResource(R.string.anime_player_quality_auto)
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

    fun selectRule(rule: AnimeRule?) {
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

    fun selectResult(item: RuleSearchItem) {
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
                val preferred = list.firstOrNull { it.name.equals("lzizy", ignoreCase = true) }
                    ?: list.firstOrNull { !it.requiresCaptcha }
                    ?: list.firstOrNull()
                if (current == null) {
                    selectRule(preferred)
                } else if (list.none { it.name == current.name }) {
                    selectRule(preferred)
                }
            }
            .onFailure { rulesError = it.message ?: "规则加载失败" }
        rulesLoading = false
    }

    LaunchedEffect(selectedRule, searchNonce, subject) {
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
        val selector = DefaultTrackSelector(context)
        val exo = ExoPlayer.Builder(context).setTrackSelector(selector).build()
        val headers = HashMap<String, String>()
        headers["User-Agent"] = AnimeRuleEngine.DEFAULT_UA
        selectedEpisode?.url?.let { headers["Referer"] = it }
        val cookie = listOfNotNull(
            runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull(),
            selectedEpisode?.url?.let {
                runCatching { CookieManager.getInstance().getCookie(it) }.getOrNull()
            },
        ).filter { it.isNotBlank() }.distinct().joinToString("; ")
        if (cookie.isNotBlank()) headers["Cookie"] = cookie
        val dataSource = DefaultHttpDataSource.Factory()
            .setUserAgent(AnimeRuleEngine.DEFAULT_UA)
            .setDefaultRequestProperties(headers)
            .setAllowCrossProtocolRedirects(true)
        val mediaItem = MediaItem.Builder().setUri(url).apply {
            videoMime?.takeIf { it.isNotBlank() }?.let { setMimeType(it) }
        }.build()
        exo.setMediaSource(DefaultMediaSourceFactory(dataSource).createMediaSource(mediaItem))
        exo.addListener(object : Player.Listener {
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
        exo.prepare()
        exo.playWhenReady = true
        player = exo
        trackSelector = selector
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
                        stringResource(R.string.anime_player_source) + "：" + (selectedRule?.name ?: "—"),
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
            if (rulesLoading) {
                item { LoadingRow(stringResource(R.string.anime_player_loading_rules)) }
            }
            rulesError?.takeIf { selectedRule == null }?.let { message ->
                item { ErrorRow(message) { rulesNonce++ } }
            }
            if (selectedRule == null && !rulesLoading && rulesError == null) {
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
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                    }
                }
            }
            if (selectedRule != null) {
                if (searchLoading) {
                    item { LoadingRow(stringResource(R.string.anime_player_searching)) }
                }
                searchError?.let { message ->
                    item { ErrorRow(message) { searchNonce++ } }
                }
                if (!searchLoading && searchError == null && selectedResult == null) {
                    if (searchResults.isEmpty()) {
                        item {
                            Text(
                                stringResource(R.string.anime_player_no_results),
                                Modifier.padding(16.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        items(searchResults, key = { it.src + it.name }) { item ->
                            SearchResultRow(item) { selectResult(item) }
                        }
                    }
                }
            }
            if (selectedResult != null) {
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
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp, vertical = 4.dp),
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
                                    },
                                    label = { Text(roads[index].name) },
                                )
                            }
                        }
                    }
                    if (road != null) {
                        items(road.episodes, key = { it.url + it.name }) { episode ->
                            EpisodeRow(
                                episode = episode,
                                selected = selectedEpisode?.url == episode.url,
                                onClick = { playEpisode(episode) },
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
        Text(item.name, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun EpisodeRow(episode: AnimeEpisode, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Filled.PlayArrow,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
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
