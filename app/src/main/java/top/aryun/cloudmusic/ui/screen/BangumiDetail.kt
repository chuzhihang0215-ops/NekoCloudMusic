package top.aryun.cloudmusic.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import coil3.compose.AsyncImage
import top.aryun.cloudmusic.R
import top.aryun.cloudmusic.ui.Routes
import top.aryun.cloudmusic.core.AppGraph
import top.aryun.cloudmusic.core.bangumi.BangumiApi
import top.aryun.cloudmusic.core.bangumi.BangumiStatus
import top.aryun.cloudmusic.core.bangumi.BangumiSubject
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BangumiDetailScreen(nav: NavController, id: Int) {
    val store = AppGraph.bangumiStore
    val uriHandler = LocalUriHandler.current
    var subject by remember(id) { mutableStateOf<BangumiSubject?>(null) }
    var loading by remember(id) { mutableStateOf(true) }
    var error by remember(id) { mutableStateOf<String?>(null) }
    var status by remember(id) { mutableStateOf(store.status(id)) }

    LaunchedEffect(id) {
        loading = true
        error = null
        runCatching { BangumiApi.detail(id) }
            .onSuccess {
                subject = it
                if (it == null) error = "Not found"
            }
            .onFailure { error = it.message ?: "Bangumi" }
        loading = false
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        subject?.title ?: stringResource(R.string.bangumi_home_title),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = { nav.popBackStack() }) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.bangumi_detail_back),
                        )
                    }
                },
            )
        },
    ) { padding ->
        when {
            loading -> Box(
                Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center,
            ) { CircularProgressIndicator() }
            subject == null -> Column(
                Modifier.fillMaxSize().padding(padding),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    stringResource(R.string.bangumi_error, error.orEmpty()),
                    color = MaterialTheme.colorScheme.error,
                )
            }
            else -> {
                val item = subject!!
                LazyColumn(
                    Modifier.fillMaxSize().padding(padding),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 220.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            Box(
                                Modifier
                                    .width(124.dp)
                                    .height(176.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (item.cover.isNotBlank()) {
                                    AsyncImage(
                                        model = item.cover,
                                        contentDescription = item.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else {
                                    Icon(
                                        Icons.Filled.Tv,
                                        contentDescription = null,
                                        modifier = Modifier.size(48.dp),
                                    )
                                }
                            }
                            Column(
                                Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    item.title,
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                )
                                if (item.name.isNotBlank() && item.name != item.nameCn) {
                                    Text(
                                        item.name,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Text(
                                    buildString {
                                        if (item.metaLine.isNotBlank()) append(item.metaLine)
                                        if (item.date.isNotBlank()) {
                                            if (isNotEmpty()) append(" · ")
                                            append(item.date)
                                        }
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (item.ratingScore > 0.0) {
                                    Text(
                                        "${stringResource(R.string.bangumi_detail_rating)} " +
                                            String.format(Locale.US, "%.1f", item.ratingScore) +
                                            if (item.ratingTotal > 0) " · ${item.ratingTotal}" else "",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    }
                    item {
                        Button(
                            onClick = { nav.navigate(Routes.animePlay(item.id)) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.bangumi_detail_play))
                        }
                    }
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                stringResource(R.string.bangumi_detail_status),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                BangumiStatus.choices.forEach { choice ->
                                    FilterChip(
                                        selected = status == choice,
                                        onClick = {
                                            status = choice
                                            store.setStatus(item, choice)
                                        },
                                        label = {
                                            Text(
                                                when (choice) {
                                                    BangumiStatus.WISH -> stringResource(R.string.bangumi_status_wish)
                                                    BangumiStatus.WATCHING -> stringResource(R.string.bangumi_status_watching)
                                                    BangumiStatus.DONE -> stringResource(R.string.bangumi_status_done)
                                                    BangumiStatus.ON_HOLD -> stringResource(R.string.bangumi_status_on_hold)
                                                    else -> stringResource(R.string.bangumi_status_dropped)
                                                },
                                            )
                                        },
                                    )
                                }
                            }
                            if (status != null) {
                                TextButton(onClick = {
                                    status = null
                                    store.setStatus(item, null)
                                }) {
                                    Text(stringResource(R.string.bangumi_detail_remove))
                                }
                            }
                        }
                    }
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            InfoLine(R.string.bangumi_detail_type, item.typeLabel.ifBlank { "—" })
                            InfoLine(R.string.bangumi_detail_country, item.country.ifBlank { "—" })
                            InfoLine(R.string.bangumi_detail_episodes, item.episodesLabel.ifBlank { "—" })
                            InfoLine(R.string.bangumi_detail_date, item.date.ifBlank { "—" })
                        }
                    }
                    if (item.summary.isNotBlank()) {
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    stringResource(R.string.bangumi_detail_summary),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Text(item.summary, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                    if (item.tags.isNotEmpty()) {
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    stringResource(R.string.bangumi_detail_tags),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    item.tags.take(20).forEach { tag ->
                                        Text(
                                            tag,
                                            Modifier
                                                .clip(RoundedCornerShape(50))
                                                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                                                .padding(horizontal = 10.dp, vertical = 4.dp),
                                            style = MaterialTheme.typography.labelMedium,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { uriHandler.openUri("https://bgm.tv/subject/${item.id}") }) {
                                Text(stringResource(R.string.bangumi_detail_open))
                            }
                            Spacer(Modifier.weight(1f))
                            if (status != null) {
                                Text(
                                    when (status) {
                                        BangumiStatus.WISH -> stringResource(R.string.bangumi_status_wish)
                                        BangumiStatus.WATCHING -> stringResource(R.string.bangumi_status_watching)
                                        BangumiStatus.DONE -> stringResource(R.string.bangumi_status_done)
                                        BangumiStatus.ON_HOLD -> stringResource(R.string.bangumi_status_on_hold)
                                        else -> stringResource(R.string.bangumi_status_dropped)
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InfoLine(label: Int, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(label),
            Modifier.width(86.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}
