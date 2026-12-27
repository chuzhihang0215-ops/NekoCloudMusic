package top.aryun.cloudmusic.ui.screen

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Pages
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material.icons.outlined.Update
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import kotlinx.coroutines.launch
import top.aryun.cloudmusic.R
import top.aryun.cloudmusic.core.AppGraph
import top.aryun.cloudmusic.core.anime.AnimeRule
import top.aryun.cloudmusic.core.anime.AnimeRuleRepository
import top.aryun.cloudmusic.core.bangumi.BangumiApi
import top.aryun.cloudmusic.core.update.UpdateCheckOutcome
import top.aryun.cloudmusic.core.update.UpdateChecker
import top.aryun.cloudmusic.core.update.UpdateRelease
import top.aryun.cloudmusic.ui.components.UpdateDialog
import top.aryun.cloudmusic.ui.theme.AppTheme

private enum class BangumiPage(
    val title: Int,
    val desc: Int,
    val icon: ImageVector,
) {
    PLAY(R.string.bangumi_settings_play_title, R.string.bangumi_settings_play_desc, Icons.Outlined.PlayCircle),
    DANMAKU(R.string.bangumi_settings_danmaku_title, R.string.bangumi_settings_danmaku_desc, Icons.Outlined.Subtitles),
    CONTROLS(R.string.bangumi_settings_controls_title, R.string.bangumi_settings_controls_desc, Icons.Outlined.Keyboard),
    RULES(R.string.bangumi_settings_rules_title, R.string.bangumi_settings_rules_desc, Icons.Outlined.Extension),
    DOWNLOAD(R.string.bangumi_settings_download_title, R.string.bangumi_settings_download_desc, Icons.Outlined.Download),
    APPEARANCE(R.string.bangumi_settings_appearance_title, R.string.bangumi_settings_appearance_desc, Icons.Outlined.Palette),
    INTERFACE(R.string.bangumi_settings_interface_title, R.string.bangumi_settings_interface_desc, Icons.Outlined.Pages),
    SYNC(R.string.bangumi_settings_sync_title, R.string.bangumi_settings_sync_desc, Icons.Outlined.Cloud),
    NETWORK(R.string.bangumi_settings_network_title, R.string.bangumi_settings_network_desc, Icons.Outlined.Language),
    UPDATE(R.string.bangumi_settings_update_title, R.string.bangumi_settings_update_desc, Icons.Outlined.Update),
    STORAGE(R.string.bangumi_settings_storage_title, R.string.bangumi_settings_storage_desc, Icons.Outlined.Storage),
}

private data class BangumiPageGroup(val title: Int, val pages: List<BangumiPage>)

private val bangumiPageGroups = listOf(
    BangumiPageGroup(R.string.bangumi_settings_group_play, listOf(BangumiPage.PLAY, BangumiPage.DANMAKU, BangumiPage.CONTROLS)),
    BangumiPageGroup(R.string.bangumi_settings_group_resource, listOf(BangumiPage.RULES, BangumiPage.DOWNLOAD)),
    BangumiPageGroup(R.string.bangumi_settings_group_app, listOf(BangumiPage.APPEARANCE, BangumiPage.INTERFACE, BangumiPage.SYNC, BangumiPage.NETWORK)),
    BangumiPageGroup(R.string.bangumi_settings_group_other, listOf(BangumiPage.UPDATE, BangumiPage.STORAGE)),
)

@Composable
fun BangumiSettingsSection() {
    val context = LocalContext.current
    val store = AppGraph.bangumiStore
    val textColor = if (AppTheme.isDark()) Color.White else Color.Black
    var pageName by rememberSaveable { mutableStateOf<String?>(null) }
    val page = pageName?.let { name -> BangumiPage.values().firstOrNull { it.name == name } }

    if (page == null) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            SettingsGroupCard {
                SectionIntro(
                    stringResource(R.string.set_sec_bangumi_title),
                    stringResource(R.string.bangumi_settings_playback_note),
                )
            }
            bangumiPageGroups.forEach { group ->
                Text(
                    stringResource(group.title),
                    Modifier.padding(start = 6.dp, top = 4.dp),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                SettingsGroupCard {
                    group.pages.forEachIndexed { index, item ->
                        BangumiNavRow(item, textColor) { pageName = item.name }
                        if (index != group.pages.lastIndex) GroupDivider()
                    }
                }
            }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { pageName = null }) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.bangumi_settings_back),
                    )
                }
                Column {
                    Text(
                        stringResource(page.title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = textColor,
                    )
                    Text(
                        stringResource(page.desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            when (page) {
                BangumiPage.PLAY -> PlaySettings()
                BangumiPage.DANMAKU -> DanmakuSettings()
                BangumiPage.CONTROLS -> ControlSettings()
                BangumiPage.RULES -> RuleSettings()
                BangumiPage.DOWNLOAD -> DownloadSettings()
                BangumiPage.APPEARANCE -> AppearanceSettings()
                BangumiPage.INTERFACE -> InterfaceSettings()
                BangumiPage.SYNC -> SyncSettings()
                BangumiPage.NETWORK -> NetworkSettings()
                BangumiPage.UPDATE -> UpdateSettings()
                BangumiPage.STORAGE -> StorageSettings()
            }
        }
    }
}

@Composable
private fun BangumiNavRow(page: BangumiPage, textColor: Color, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 76.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(Modifier.width(42.dp), contentAlignment = Alignment.Center) {
            Icon(
                page.icon,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.9f),
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(stringResource(page.title), style = MaterialTheme.typography.bodyLarge, color = textColor)
            Text(
                stringResource(page.desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        Icon(
            Icons.AutoMirrored.Outlined.KeyboardArrowRight,
            contentDescription = null,
            modifier = Modifier.size(24.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.64f),
        )
    }
}

@Composable
private fun PlaySettings() {
    val store = AppGraph.bangumiStore
    val settingsRev by store.settingsRevision.collectAsStateWithLifecycle()
    val autoPlay = remember(settingsRev) { store.autoPlay }
    val rememberProgress = remember(settingsRev) { store.rememberProgress }
    val textColor = if (AppTheme.isDark()) Color.White else Color.Black
    SettingsGroupCard {
        Column(Modifier.padding(vertical = 6.dp)) {
            SwitchRow(
                title = R.string.bangumi_settings_autoplay,
                desc = R.string.bangumi_settings_autoplay_desc,
                checked = autoPlay,
                textColor = textColor,
            ) { store.autoPlay = it }
            SwitchRow(
                title = R.string.bangumi_settings_remember_progress,
                desc = R.string.bangumi_settings_remember_progress_desc,
                checked = rememberProgress,
                textColor = textColor,
            ) { store.rememberProgress = it }
        }
    }
}

@Composable
private fun DanmakuSettings() {
    val store = AppGraph.bangumiStore
    val settingsRev by store.settingsRevision.collectAsStateWithLifecycle()
    val showDanmaku = remember(settingsRev) { store.showDanmaku }
    val textColor = if (AppTheme.isDark()) Color.White else Color.Black
    var opacity by remember { mutableStateOf(store.danmakuOpacity) }
    SettingsGroupCard {
        Column(Modifier.padding(vertical = 6.dp)) {
            SwitchRow(
                title = R.string.bangumi_settings_show_danmaku,
                desc = R.string.bangumi_settings_show_danmaku_desc,
                checked = showDanmaku,
                textColor = textColor,
            ) { store.showDanmaku = it }
            Text(
                stringResource(R.string.bangumi_settings_danmaku_opacity) + " " + "%.0f".format(opacity * 100) + "%",
                Modifier.padding(start = 18.dp, top = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = textColor,
            )
            Slider(
                value = opacity,
                onValueChange = { opacity = it },
                valueRange = 0.2f..1f,
                onValueChangeFinished = { store.danmakuOpacity = opacity },
                modifier = Modifier.padding(horizontal = 18.dp),
            )
        }
    }
}

@Composable
private fun ControlSettings() {
    val store = AppGraph.bangumiStore
    val settingsRev by store.settingsRevision.collectAsStateWithLifecycle()
    val gestureSeek = remember(settingsRev) { store.gestureSeek }
    val longPressSpeed = remember(settingsRev) { store.longPressSpeed }
    val textColor = if (AppTheme.isDark()) Color.White else Color.Black
    SettingsGroupCard {
        Column(Modifier.padding(vertical = 6.dp)) {
            SwitchRow(
                title = R.string.bangumi_settings_gesture_seek,
                desc = R.string.bangumi_settings_gesture_seek_desc,
                checked = gestureSeek,
                textColor = textColor,
            ) { store.gestureSeek = it }
            SwitchRow(
                title = R.string.bangumi_settings_long_press_speed,
                desc = R.string.bangumi_settings_long_press_speed_desc,
                checked = longPressSpeed,
                textColor = textColor,
            ) { store.longPressSpeed = it }
        }
    }
}

@Composable
private fun RuleSettings() {
    val context = LocalContext.current
    val store = AppGraph.bangumiStore
    val textColor = if (AppTheme.isDark()) Color.White else Color.Black
    val settingsRev by store.settingsRevision.collectAsStateWithLifecycle()
    val disabled = remember(settingsRev) { store.disabledRules }
    var url by remember { mutableStateOf(store.rulesUrl) }
    var rules by remember { mutableStateOf<List<AnimeRule>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var nonce by remember { mutableStateOf(0) }
    var query by remember { mutableStateOf("") }

    LaunchedEffect(nonce) {
        loading = true
        error = null
        runCatching { AnimeRuleRepository.load(force = nonce > 0) }
            .onSuccess { rules = it }
            .onFailure { error = it.message ?: "规则加载失败" }
        loading = false
    }

    val enabledCount = rules.count { it.name !in disabled }
    val filtered = rules.filter { query.isBlank() || it.name.contains(query, ignoreCase = true) }

    SettingsGroupCard {
        Column(
            Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                stringResource(R.string.bangumi_settings_rules_url),
                style = MaterialTheme.typography.bodyMedium,
                color = textColor,
            )
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(R.string.bangumi_settings_rules_url_hint)) },
                singleLine = true,
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(onClick = {
                    store.rulesUrl = url
                    nonce++
                    Toast.makeText(
                        context,
                        context.getString(R.string.bangumi_settings_rules_saved),
                        Toast.LENGTH_SHORT,
                    ).show()
                }) { Text(stringResource(R.string.bangumi_settings_rules_save)) }
                TextButton(
                    enabled = !loading,
                    onClick = { nonce++ },
                ) { Text(stringResource(R.string.bangumi_settings_rules_refresh)) }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    enabled = rules.isNotEmpty(),
                    onClick = { store.disabledRules = emptySet() },
                ) { Text(stringResource(R.string.bangumi_settings_rules_all_on)) }
                TextButton(
                    enabled = rules.isNotEmpty(),
                    onClick = { store.disabledRules = rules.map { it.name }.toSet() },
                ) { Text(stringResource(R.string.bangumi_settings_rules_all_off)) }
            }
            if (loading) {
                Text(
                    stringResource(R.string.anime_player_loading_rules),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            error?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            Text(
                stringResource(R.string.bangumi_settings_rules_count, rules.size),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                stringResource(R.string.bangumi_settings_rules_enabled, enabledCount, rules.size),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(R.string.bangumi_settings_rules_filter)) },
                singleLine = true,
            )
            Text(
                stringResource(R.string.bangumi_settings_rules_captcha_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            filtered.forEach { rule ->
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        rule.name,
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                        color = textColor,
                    )
                    if (rule.requiresCaptcha) {
                        Text(
                            stringResource(R.string.bangumi_settings_rules_captcha),
                            Modifier.padding(end = 6.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Text(
                        "v" + rule.version,
                        Modifier.padding(end = 6.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Switch(
                        checked = rule.name !in disabled,
                        onCheckedChange = { store.setRuleEnabled(rule.name, it) },
                    )
                }
            }
        }
    }
}

@Composable
private fun DownloadSettings() {
    val store = AppGraph.bangumiStore
    val settingsRev by store.settingsRevision.collectAsStateWithLifecycle()
    val wifiOnly = remember(settingsRev) { store.wifiOnlyDownload }
    val threads = remember(settingsRev) { store.downloadThreads }
    val textColor = if (AppTheme.isDark()) Color.White else Color.Black
    SettingsGroupCard {
        Column(Modifier.padding(vertical = 6.dp)) {
            SwitchRow(
                title = R.string.bangumi_settings_wifi_only,
                desc = R.string.bangumi_settings_wifi_only_desc,
                checked = wifiOnly,
                textColor = textColor,
            ) { store.wifiOnlyDownload = it }
            Text(
                stringResource(R.string.bangumi_settings_download_threads) + "：${threads}",
                Modifier.padding(start = 18.dp, top = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = textColor,
            )
            Row(
                Modifier.padding(horizontal = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (n in 1..5) {
                    FilterChip(
                        selected = threads == n,
                        onClick = { store.downloadThreads = n },
                        label = { Text(n.toString()) },
                    )
                }
            }
        }
    }
}

@Composable
private fun AppearanceSettings() {
    val store = AppGraph.bangumiStore
    val settingsRev by store.settingsRevision.collectAsStateWithLifecycle()
    val showRating = remember(settingsRev) { store.showRating }
    val gridColumns = remember(settingsRev) { store.gridColumns }
    val textColor = if (AppTheme.isDark()) Color.White else Color.Black
    SettingsGroupCard {
        Column(Modifier.padding(vertical = 6.dp)) {
            SwitchRow(
                title = R.string.bangumi_settings_show_rating,
                desc = R.string.bangumi_settings_show_rating_desc,
                checked = showRating,
                textColor = textColor,
            ) { store.showRating = it }
            Text(
                stringResource(R.string.bangumi_settings_columns),
                Modifier.padding(start = 18.dp, top = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = textColor,
            )
            Row(
                Modifier.padding(horizontal = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (n in 2..3) {
                    FilterChip(
                        selected = gridColumns == n,
                        onClick = { store.gridColumns = n },
                        label = { Text("$n") },
                    )
                }
            }
        }
    }
}

@Composable
private fun InterfaceSettings() {
    val store = AppGraph.bangumiStore
    val settingsRev by store.settingsRevision.collectAsStateWithLifecycle()
    val openOnStart = remember(settingsRev) { store.openAnimeOnStart }
    val textColor = if (AppTheme.isDark()) Color.White else Color.Black
    SettingsGroupCard {
        Column(Modifier.padding(vertical = 6.dp)) {
            SwitchRow(
                title = R.string.bangumi_settings_open_on_start,
                desc = R.string.bangumi_settings_open_on_start_desc,
                checked = openOnStart,
                textColor = textColor,
            ) { store.openAnimeOnStart = it }
        }
    }
}

@Composable
private fun NetworkSettings() {
    val store = AppGraph.bangumiStore
    val settingsRev by store.settingsRevision.collectAsStateWithLifecycle()
    val mirror = remember(settingsRev) { store.mirrorEnabled }
    val textColor = if (AppTheme.isDark()) Color.White else Color.Black
    SettingsGroupCard {
        Column(Modifier.padding(vertical = 6.dp)) {
            SwitchRow(
                title = R.string.bangumi_settings_mirror,
                desc = R.string.bangumi_settings_mirror_desc,
                checked = mirror,
                textColor = textColor,
            ) { store.mirrorEnabled = it }
        }
    }
}

@Composable
private fun SyncSettings() {
    val context = LocalContext.current
    val store = AppGraph.bangumiStore
    val scope = rememberCoroutineScope()
    val textColor = if (AppTheme.isDark()) Color.White else Color.Black
    var username by remember { mutableStateOf(store.syncUsername) }
    var token by remember { mutableStateOf(store.syncToken) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var showClear by remember { mutableStateOf(false) }

    SettingsGroupCard {
        Column(
            Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                stringResource(R.string.bangumi_settings_sync_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = username,
                onValueChange = { username = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.bangumi_settings_sync_username)) },
                singleLine = true,
            )
            OutlinedTextField(
                value = token,
                onValueChange = { token = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.bangumi_settings_sync_token)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
            )
            Button(
                enabled = !busy,
                onClick = {
                    store.syncUsername = username
                    store.syncToken = token
                    busy = true
                    error = null
                    scope.launch {
                        runCatching { BangumiApi.userCollections(username, token) }
                            .onSuccess { entries ->
                                if (entries.isEmpty()) {
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.bangumi_settings_sync_empty),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                } else {
                                    store.replaceCollections(entries)
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.bangumi_settings_sync_success, entries.size),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            }
                            .onFailure {
                                error = it.message ?: "Bangumi"
                                Toast.makeText(
                                    context,
                                    context.getString(
                                        R.string.bangumi_settings_sync_failed,
                                        error.orEmpty(),
                                    ),
                                    Toast.LENGTH_LONG,
                                ).show()
                            }
                        busy = false
                    }
                },
            ) {
                Text(
                    if (busy) stringResource(R.string.bangumi_loading)
                    else stringResource(R.string.bangumi_settings_sync_button),
                )
            }
            error?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            Text(
                "${stringResource(R.string.bangumi_collection_search)}: ${store.collectionCount()}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = { showClear = true }) {
                Text(stringResource(R.string.bangumi_settings_clear))
            }
        }
    }
    if (showClear) {
        AlertDialog(
            onDismissRequest = { showClear = false },
            title = { Text(stringResource(R.string.bangumi_settings_clear)) },
            text = { Text(stringResource(R.string.bangumi_settings_clear_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    store.clearCollections()
                    showClear = false
                    Toast.makeText(
                        context,
                        context.getString(R.string.bangumi_settings_clear_done),
                        Toast.LENGTH_SHORT,
                    ).show()
                }) { Text(stringResource(R.string.bangumi_detail_remove)) }
            },
            dismissButton = {
                TextButton(onClick = { showClear = false }) {
                    Text(stringResource(R.string.bangumi_detail_back))
                }
            },
        )
    }
}

@Composable
private fun UpdateSettings() {
    val context = LocalContext.current
    val store = AppGraph.store
    val scope = rememberCoroutineScope()
    val textColor = if (AppTheme.isDark()) Color.White else Color.Black
    var auto by remember { mutableStateOf(store.updateReminderEnabled) }
    var checking by remember { mutableStateOf(false) }
    var release by remember { mutableStateOf<UpdateRelease?>(null) }
    release?.let {
        UpdateDialog(
            release = it,
            onDismiss = { release = null },
            onNever = { release = null },
            isAuto = false,
        )
    }
    SettingsGroupCard {
        Column(Modifier.padding(vertical = 6.dp)) {
            SwitchRow(
                title = R.string.bangumi_settings_auto_update,
                desc = R.string.bangumi_settings_auto_update_desc,
                checked = auto,
                textColor = textColor,
            ) {
                auto = it
                store.updateReminderEnabled = it
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !checking) {
                        checking = true
                        scope.launch {
                            when (val result = runCatching { UpdateChecker.check(manual = true) }.getOrNull()) {
                                is UpdateCheckOutcome.Available -> release = result.release
                                UpdateCheckOutcome.UpToDate -> Toast.makeText(
                                    context,
                                    context.getString(R.string.update_up_to_date),
                                    Toast.LENGTH_SHORT,
                                ).show()
                                else -> Toast.makeText(
                                    context,
                                    context.getString(R.string.update_check_failed),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                            checking = false
                        }
                    }
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.bangumi_settings_check_update),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = textColor,
                )
                if (checking) {
                    Text(stringResource(R.string.update_checking), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun StorageSettings() {
    val context = LocalContext.current
    val store = AppGraph.bangumiStore
    var showClear by remember { mutableStateOf(false) }
    SettingsGroupCard {
        Column(
            Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                stringResource(R.string.bangumi_settings_storage_help),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                stringResource(R.string.bangumi_collection_search) + ": " + store.collectionCount(),
                style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(onClick = { showClear = true }) {
                Text(stringResource(R.string.bangumi_settings_clear))
            }
        }
    }
    if (showClear) {
        AlertDialog(
            onDismissRequest = { showClear = false },
            title = { Text(stringResource(R.string.bangumi_settings_clear)) },
            text = { Text(stringResource(R.string.bangumi_settings_clear_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    store.clearCollections()
                    showClear = false
                    Toast.makeText(
                        context,
                        context.getString(R.string.bangumi_settings_clear_done),
                        Toast.LENGTH_SHORT,
                    ).show()
                }) { Text(stringResource(R.string.bangumi_detail_remove)) }
            },
            dismissButton = {
                TextButton(onClick = { showClear = false }) {
                    Text(stringResource(R.string.bangumi_detail_back))
                }
            },
        )
    }
}
