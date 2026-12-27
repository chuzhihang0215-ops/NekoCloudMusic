package top.aryun.cloudmusic.ui.screen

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavController
import coil3.compose.AsyncImage
import top.aryun.cloudmusic.R
import top.aryun.cloudmusic.core.model.Source
import top.aryun.cloudmusic.core.net.BiliApi
import top.aryun.cloudmusic.core.net.BiliDynamicItem
import top.aryun.cloudmusic.ui.Routes
import top.aryun.cloudmusic.ui.components.BiliDynamicCard
import top.aryun.cloudmusic.ui.components.LoginPromptCard
import top.aryun.cloudmusic.ui.components.formatCount

/**
 * 底部「动态」：B 站关注动态流，参考 PiliPlus 的 dynamics 页。
 * 未登录时只显示登录卡片，登录后滚动到底继续翻页。
 */
@Composable
fun DynamicsScreen(nav: NavController) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var loggedIn by remember { mutableStateOf(BiliApi.isLoggedIn) }
    var items by remember { mutableStateOf<List<BiliDynamicItem>>(emptyList()) }
    var offset by remember { mutableStateOf("") }
    var hasMore by remember { mutableStateOf(true) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshTick by remember { mutableIntStateOf(0) }
    val listState = rememberLazyListState()

    suspend fun load(nextOffset: String, append: Boolean) {
        if (loading || (append && !hasMore)) return
        if (!BiliApi.isLoggedIn) {
            loggedIn = false
            return
        }
        loading = true
        runCatching { BiliApi.followingDynamics(nextOffset) }
            .onSuccess { page ->
                loggedIn = true
                items = if (append) items + page.items else page.items
                offset = page.offset
                hasMore = page.hasMore
                error = null
            }
            .onFailure {
                if (!BiliApi.isLoggedIn) loggedIn = false
                error = it.message ?: context.getString(R.string.bili_up_load_fail)
            }
        loading = false
    }

    // 从登录页回来时，页面可能还在返回栈里；重新读一次登录态并自动补拉。
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val nowLoggedIn = BiliApi.isLoggedIn
                if (nowLoggedIn != loggedIn) {
                    loggedIn = nowLoggedIn
                    if (nowLoggedIn) refreshTick++
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(loggedIn, refreshTick) {
        if (loggedIn) {
            items = emptyList()
            offset = ""
            hasMore = true
            error = null
            load("", append = false)
        } else {
            items = emptyList()
            error = null
        }
    }

    val shouldLoadMore by remember {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            listState.layoutInfo.totalItemsCount > 0 && last >= listState.layoutInfo.totalItemsCount - 4
        }
    }
    LaunchedEffect(shouldLoadMore, loggedIn) {
        if (shouldLoadMore && loggedIn && hasMore && items.isNotEmpty() && !loading) {
            load(offset, append = true)
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { nav.popBackStack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.srch_back))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.app_tab_dynamics),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    stringResource(R.string.bili_dyn_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (loggedIn) {
                IconButton(onClick = { refreshTick++ }) {
                    Icon(
                        Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.lib_refresh),
                    )
                }
            }
        }

        if (!loggedIn) {
            Box(
                Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 28.dp),
                contentAlignment = Alignment.TopCenter,
            ) {
                LoginPromptCard(
                    icon = Icons.Outlined.AccountCircle,
                    title = stringResource(R.string.bili_dyn_login_title),
                    description = stringResource(R.string.bili_dyn_login_desc),
                    buttonText = stringResource(R.string.lib_go_login),
                    onClick = {
                        nav.navigate(Routes.loginSource(Source.BILIBILI)) { launchSingleTop = true }
                    },
                )
            }
            return@Column
        }

        LazyColumn(
            Modifier.fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 220.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (items.isEmpty() && loading) {
                item {
                    Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    }
                }
            }
            if (items.isEmpty() && !loading && error == null) {
                item {
                    Text(
                        stringResource(R.string.bili_dyn_empty),
                        Modifier.fillMaxWidth().padding(vertical = 48.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            error?.let { message ->
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            message,
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        TextButton(onClick = { refreshTick++ }) {
                            Text(stringResource(R.string.bili_retry))
                        }
                    }
                }
            }

            items(items, key = { it.id }) { item ->
                BiliDynamicCard(item = item, nav = nav)
            }
            if (items.isNotEmpty() && loading) {
                item {
                    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    }
                }
            }
        }
    }
}
