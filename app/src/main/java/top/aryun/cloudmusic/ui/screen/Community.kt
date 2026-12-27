package top.aryun.cloudmusic.ui.screen

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.aryun.cloudmusic.core.community.YunyiApi
import top.aryun.cloudmusic.core.ext.ExtPrefs
import top.aryun.cloudmusic.ui.Routes
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ==================== 远程公告 + 用户反馈 ====================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoticeFeedbackScreen(nav: NavController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var notice by remember { mutableStateOf(ExtPrefs.cachedNotice) }
    var noticeLoading by remember { mutableStateOf(true) }
    var noticeTime by remember { mutableStateOf("") }
    var noticeReload by remember { mutableIntStateOf(0) }

    var title by remember { mutableStateOf("") }
    var content by remember { mutableStateOf("") }
    var contact by remember { mutableStateOf("") }
    var submitting by remember { mutableStateOf(false) }
    var submitMsg by remember { mutableStateOf("") }
    var submitOk by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf(ExtPrefs.feedbackRecords()) }

    LaunchedEffect(noticeReload) {
        noticeLoading = true
        runCatching { YunyiApi.fetchNotice() }
            .onSuccess { n ->
                notice = n
                noticeTime = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date())
                if (n.isNotBlank()) ExtPrefs.readNoticeHash = n.hashCode().toString()
            }
        noticeLoading = false
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("公告与反馈") },
                navigationIcon = {
                    IconButton(onClick = { nav.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = { noticeReload++ }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "刷新公告")
                    }
                },
            )
        },
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "notice_card") {
                Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Campaign, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(8.dp))
                            Text("远程公告", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                            if (noticeTime.isNotBlank()) {
                                Text(noticeTime, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (noticeLoading && notice.isBlank()) {
                            Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.dp)
                            }
                        } else if (notice.isBlank()) {
                            Text(
                                "暂无远程公告内容。\n（管理员可在云逸后台 → 远程公告中发布内容，发布后这里会自动显示。）",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            SelectionContainer {
                                Text(notice, style = MaterialTheme.typography.bodyMedium, lineHeight = 23.sp)
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Forum, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(6.dp))
                            Text("想和大家交流？去聊天室逛逛", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { nav.navigate(Routes.CHAT) }) { Text("进入聊天室 ›") }
                        }
                    }
                }
            }

            item(key = "feedback_form") {
                Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("用户反馈", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                        Text("反馈会直接提交到作者后台（请勿包含违法或广告内容）。", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedTextField(
                            value = title,
                            onValueChange = { title = it.take(60) },
                            label = { Text("反馈标题") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = content,
                            onValueChange = { content = it.take(2900) },
                            label = { Text("详细描述（建议 / Bug / 需求）") },
                            minLines = 4,
                            maxLines = 8,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = contact,
                            onValueChange = { contact = it.take(60) },
                            label = { Text("联系方式或 QQ（选填，方便回复你）") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (submitMsg.isNotBlank()) {
                            Text(
                                submitMsg,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (submitOk) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                            )
                        }
                        Button(
                            onClick = {
                                scope.launch {
                                    submitting = true
                                    submitMsg = ""
                                    val r = YunyiApi.submitFeedback(title, content, contact)
                                    submitting = false
                                    if (r.isSuccess) {
                                        submitOk = true
                                        submitMsg = r.getOrNull() ?: "提交成功"
                                        Toast.makeText(context, "反馈已提交，感谢支持！", Toast.LENGTH_SHORT).show()
                                        title = ""
                                        content = ""
                                        history = ExtPrefs.feedbackRecords()
                                    } else {
                                        submitOk = false
                                        submitMsg = r.exceptionOrNull()?.message ?: "提交失败"
                                    }
                                }
                            },
                            enabled = !submitting && title.isNotBlank() && content.isNotBlank(),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(if (submitting) "正在提交…" else "提交反馈") }
                    }
                }
            }

            if (history.isNotEmpty()) {
                item(key = "history_title") {
                    Text("本机提交记录（${history.size}）", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 4.dp))
                }
                items(history, key = { "fb_${it.optString("id")}_${it.optLong("time")}" }) { item ->
                    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("#${item.optString("id")}  ${item.optString("title")}", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(item.optLong("time", 0L))),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(item.optString("content"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

// ==================== 聊天室大厅（群列表 + 自建群） ====================

@Composable
fun ChatRoomListScreen(nav: NavController) {
    // 固定为唯一聊天室，直接进入会话页，不再显示群列表与建群入口
    ChatRoomDetailScreen(nav, YunyiApi.FIXED_ROOM)
}

// ==================== 群聊会话页 ====================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatRoomDetailScreen(nav: NavController, room: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var messages by remember { mutableStateOf<List<YunyiApi.YunyiMsg>>(emptyList()) }
    var input by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var loadingFirst by remember { mutableStateOf(true) }
    var membersOpen by remember { mutableStateOf(false) }
    var members by remember { mutableStateOf<List<YunyiApi.YunyiMember>>(emptyList()) }
    var membersLoading by remember { mutableStateOf(false) }
    var initStatus by remember { mutableStateOf("") }
    var initRetry by remember { mutableIntStateOf(0) }
    var accountOpen by remember { mutableStateOf(false) }
    var loginUser by remember { mutableStateOf(ExtPrefs.y11User) }
    var loginPass by remember { mutableStateOf(ExtPrefs.y11Pass) }
    var authBusy by remember { mutableStateOf(false) }
    var authMsg by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(room, initRetry) {
        initStatus = "正在准备默认聊天账号…"
        if (ExtPrefs.y11User.isBlank() || ExtPrefs.y11Pass.isBlank()) {
            val r = YunyiApi.ensureAccount()
            if (r.isFailure) {
                initStatus = (r.exceptionOrNull()?.message ?: "自动创建账号失败") + "\n可点右上角「账号」手动登录或重试。"
            }
        }
        if (ExtPrefs.y11User.isNotBlank()) {
            val fr = YunyiApi.ensureFixedRoom()
            if (fr.isSuccess) {
                initStatus = ""
            } else {
                initStatus = "聊天室准备中：${fr.exceptionOrNull()?.message ?: "稍后自动重试"}"
            }
            YunyiApi.joinRoom(room)
        }
        while (true) {
            val list = runCatching { YunyiApi.fetchMessages(room, 50) }.getOrNull()
            if (list != null) {
                messages = list
                loadingFirst = false
            }
            delay(3500)
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.scrollToItem(messages.lastIndex)
        }
    }

    if (accountOpen) {
        AlertDialog(
            onDismissRequest = { if (!authBusy) accountOpen = false },
            title = { Text("聊天账号") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("当前账号：${ExtPrefs.y11User.ifBlank { "尚未创建/登录" }}", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                    OutlinedTextField(value = loginUser, onValueChange = { loginUser = it }, label = { Text("账号") }, singleLine = true)
                    OutlinedTextField(value = loginPass, onValueChange = { loginPass = it }, label = { Text("密码") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                    TextButton(
                        enabled = !authBusy,
                        onClick = {
                            scope.launch {
                                authBusy = true
                                authMsg = "正在创建默认账号…"
                                val r = YunyiApi.registerGuest()
                                authBusy = false
                                if (r.isSuccess) {
                                    loginUser = ExtPrefs.y11User
                                    loginPass = ExtPrefs.y11Pass
                                    accountOpen = false
                                    initRetry++
                                } else {
                                    authMsg = r.exceptionOrNull()?.message ?: "注册失败"
                                }
                            }
                        },
                    ) { Text("自动创建一个新账号") }
                    if (authMsg.isNotBlank()) Text(authMsg, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                Button(
                    enabled = !authBusy,
                    onClick = {
                        scope.launch {
                            authBusy = true
                            val r = YunyiApi.login(loginUser, loginPass)
                            authBusy = false
                            if (r.isSuccess) {
                                accountOpen = false
                                initRetry++
                            } else {
                                authMsg = r.exceptionOrNull()?.message ?: "登录失败"
                            }
                        }
                    },
                ) { Text("登录") }
            },
            dismissButton = { TextButton(onClick = { accountOpen = false }) { Text("关闭") } },
        )
    }

    if (membersOpen) {
        AlertDialog(
            onDismissRequest = { membersOpen = false },
            title = { Text("群成员（${members.size}）") },
            text = {
                if (membersLoading) {
                    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                } else {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp)) {
                        items(members) { m ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(m.name, fontWeight = FontWeight.Medium)
                                    Text(m.user, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                val roleText = when (m.role) {
                                    "owner" -> "群主"
                                    "admin" -> "管理"
                                    else -> ""
                                }
                                if (roleText.isNotEmpty()) Text(roleText, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { membersOpen = false }) { Text("关闭") } },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(room, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = { nav.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    TextButton(onClick = {
                        membersOpen = true
                        membersLoading = true
                        scope.launch {
                            members = YunyiApi.fetchMembers(room)
                            membersLoading = false
                        }
                    }) { Text("成员") }
                    TextButton(onClick = {
                        loginUser = ExtPrefs.y11User
                        loginPass = ExtPrefs.y11Pass
                        authMsg = ""
                        accountOpen = true
                    }) { Text("账号") }
                },
            )
        },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surface) {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        placeholder = { Text("输入聊天消息…", fontSize = 14.sp) },
                        maxLines = 4,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        enabled = input.isNotBlank() && !sending,
                        onClick = {
                            if (ExtPrefs.y11User.isBlank() || ExtPrefs.y11Pass.isBlank()) {
                                loginUser = ExtPrefs.y11User
                                loginPass = ExtPrefs.y11Pass
                                authMsg = "请先登录聊天账号（登录已有账号不受每天注册次数限制）"
                                accountOpen = true
                                return@Button
                            }
                            val toSend = input
                            scope.launch {
                                sending = true
                                val r = YunyiApi.sendMessage(room, toSend)
                                sending = false
                                if (r.isSuccess) {
                                    input = ""
                                    runCatching { YunyiApi.fetchMessages(room, 50) }.onSuccess { messages = it }
                                } else {
                                    Toast.makeText(context, r.exceptionOrNull()?.message ?: "发送失败", Toast.LENGTH_LONG).show()
                                }
                            }
                        },
                    ) { Text(if (sending) "…" else "发送") }
                }
            }
        },
    ) { pad ->
        if (loadingFirst && messages.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().padding(pad),
                contentPadding = PaddingValues(vertical = 10.dp),
            ) {
                if (initStatus.isNotBlank()) {
                    item(key = "init_status_banner") {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(initStatus, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                                TextButton(onClick = {
                                    loginUser = ExtPrefs.y11User
                                    loginPass = ExtPrefs.y11Pass
                                    authMsg = ""
                                    accountOpen = true
                                }) { Text("登录", fontSize = 12.sp) }
                                TextButton(onClick = { initRetry++ }) { Text("重试", fontSize = 12.sp) }
                            }
                        }
                    }
                }
                if (messages.isEmpty()) {
                    item { Text("还没有消息，来说第一句吧～", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.fillMaxWidth().padding(24.dp)) }
                }
                items(messages, key = { it.id }) { msg ->
                    val isMine = msg.user == ExtPrefs.y11User || msg.name == ExtPrefs.y11User
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                        horizontalAlignment = if (isMine) Alignment.End else Alignment.Start,
                    ) {
                        Text(
                            "${msg.name.ifBlank { msg.user }} · ${msg.time}",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                        )
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (isMine) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = if (isMine) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.widthIn(max = 300.dp),
                        ) {
                            Text(
                                msg.message,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            }
        }
    }
}
