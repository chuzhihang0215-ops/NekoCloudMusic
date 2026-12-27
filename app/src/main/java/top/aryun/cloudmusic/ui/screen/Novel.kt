package top.aryun.cloudmusic.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.navigation.NavController
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import top.aryun.cloudmusic.core.ext.ExtPrefs
import top.aryun.cloudmusic.core.novel.NovelApi
import top.aryun.cloudmusic.ui.Routes
import top.aryun.cloudmusic.ui.theme.AppTheme

@Composable
private fun BookCoverThumb(
    cover: String,
    title: String,
    widthDp: Int,
    heightDp: Int,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(width = widthDp.dp, height = heightDp.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            title.take(1),
            fontSize = 22.sp,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold,
        )
        if (cover.isNotBlank()) {
            AsyncImage(
                model = cover,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NovelHomeScreen(nav: NavController) {
    val keyboard = LocalSoftwareKeyboardController.current
    var query by remember { mutableStateOf("") }
    var submitted by remember { mutableStateOf("") }
    var searchMode by remember { mutableStateOf(false) }
    var catIndex by remember { mutableIntStateOf(0) }
    var page by remember { mutableIntStateOf(1) }
    var books by remember { mutableStateOf<List<NovelApi.NovelBook>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var resumeTick by remember { mutableIntStateOf(0) }
    var reloadTick by remember { mutableIntStateOf(0) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) resumeTick++
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    LaunchedEffect(searchMode, submitted, catIndex, page, reloadTick) {
        if (searchMode && submitted.isBlank()) {
            books = emptyList()
            loading = false
            return@LaunchedEffect
        }
        loading = true
        error = null
        runCatching {
            if (searchMode) NovelApi.search(submitted) else NovelApi.recommend(catIndex + 1, page)
        }.onSuccess {
            books = it
            loading = false
            NovelApi.enrichCovers(it) { partial -> books = partial }
        }.onFailure {
            error = it.message ?: "加载失败，请重试"
        }
        loading = false
    }

    val lastRead = remember(resumeTick, books) { ExtPrefs.lastReadNovel() }
    val shelf = remember(resumeTick) { ExtPrefs.novelShelf() }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("搜索书名或作者…") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        if (query.isNotBlank()) {
                            searchMode = true
                            submitted = query.trim()
                        }
                        keyboard?.hide()
                    }),
                    trailingIcon = {
                        Row {
                            if (query.isNotEmpty()) {
                                IconButton(onClick = { query = "" }) {
                                    Icon(Icons.Filled.Close, contentDescription = "清空")
                                }
                            }
                            IconButton(onClick = {
                                if (query.isNotBlank()) {
                                    searchMode = true
                                    submitted = query.trim()
                                }
                                keyboard?.hide()
                            }) {
                                Icon(Icons.Filled.Search, contentDescription = "搜索")
                            }
                        }
                    },
                )
            },
        )

        if (searchMode) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (submitted.isBlank()) "输入关键词搜索小说" else "搜索「$submitted」的结果（${books.size}）",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = {
                    searchMode = false
                    error = null
                }) { Text("返回推荐") }
            }
        } else {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(NovelApi.categories.size) { i ->
                    FilterChip(
                        selected = catIndex == i,
                        onClick = {
                            catIndex = i
                            page = 1
                        },
                        label = { Text(NovelApi.categories[i].second) },
                    )
                }
            }
        }

        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 220.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!searchMode) {
                if (lastRead != null) {
                    item(key = "continue_read") {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                            modifier = Modifier.fillMaxWidth().clickable {
                                nav.navigate(Routes.novelReader(lastRead.bookId, lastRead.chapterIndex))
                            },
                        ) {
                            Row(
                                Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                BookCoverThumb(lastRead.cover, lastRead.title, 42, 56)
                                Column(Modifier.weight(1f)) {
                                    Text("继续阅读", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                    Text(lastRead.title, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("上次读到第 ${lastRead.chapterIndex + 1} 章附近", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text("接着读 ›", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
                if (shelf.isNotEmpty()) {
                    item(key = "shelf_title") {
                        Text("我的书架（${shelf.size}）", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
                    }
                    item(key = "shelf_row") {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(shelf, key = { "shelf_" + it.optString("id") }) { o ->
                                val b = NovelApi.NovelBook(
                                    id = o.optString("id"), title = o.optString("title"),
                                    author = o.optString("author"), cover = o.optString("cover"),
                                )
                                Column(
                                    Modifier.width(74.dp).clickable { nav.navigate(Routes.novelBook(b.id)) },
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    BookCoverThumb(b.cover, b.title, 74, 100)
                                    Spacer(Modifier.height(4.dp))
                                    Text(b.title, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
                item(key = "rec_header") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "精选小说 · ${NovelApi.categories[catIndex].second}（第 $page 批）",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { page = if (page >= 3) 1 else page + 1 }) { Text("换一批") }
                    }
                }
            }

            when {
                loading && books.isEmpty() -> item {
                    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp)
                            if (searchMode) {
                                Spacer(Modifier.height(8.dp))
                                Text("搜索中（书源限流时需等待几秒冷却）…", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
                error != null && books.isEmpty() -> item {
                    Column(
                        Modifier.fillMaxWidth().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = { reloadTick++ }) { Text("重试") }
                    }
                }
                books.isEmpty() -> item {
                    Text(
                        if (searchMode && submitted.isNotBlank()) "没有找到「$submitted」相关的小说" else "暂无推荐内容",
                        Modifier.fillMaxWidth().padding(24.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                else -> {
                    items(books, key = { "book_" + it.id }) { book ->
                        NovelBookRow(book = book, onClick = { nav.navigate(Routes.novelBook(book.id)) })
                    }
                    if (loading) {
                        item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    }
                }
            }
        }
    }
}

@Composable
private fun NovelBookRow(book: NovelApi.NovelBook, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    ) {
        Row(
            Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BookCoverThumb(book.cover, book.title, 56, 76)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(book.title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    buildString {
                        if (book.author.isNotBlank()) append(book.author)
                        if (book.category.isNotBlank()) append("  ·  ${book.category}")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (book.latestChapter.isNotBlank()) {
                    Text("最新：${book.latestChapter}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NovelBookDetailScreen(nav: NavController, bookId: String) {
    var book by remember { mutableStateOf<NovelApi.NovelBook?>(null) }
    var chapters by remember { mutableStateOf<List<NovelApi.NovelChapter>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf("") }
    var expandIntro by remember { mutableStateOf(false) }
    var inShelf by remember(bookId) { mutableStateOf(ExtPrefs.isInNovelShelf(bookId)) }
    var shelfTick by remember { mutableIntStateOf(0) }
    var resumeTick by remember { mutableIntStateOf(0) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) resumeTick++
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    LaunchedEffect(bookId, shelfTick) {
        loading = true
        error = null
        runCatching { NovelApi.detail(bookId) }
            .onSuccess { (b, ch) ->
                book = b
                chapters = ch
            }
            .onFailure { error = it.message ?: "加载失败" }
        loading = false
    }

    val savedIdx = remember(resumeTick, bookId) { ExtPrefs.novelProgressIndex(bookId) }
    val filtered = remember(chapters, filter) {
        val q = filter.trim()
        if (q.isBlank()) chapters else chapters.withIndex().filter { (i, c) ->
            c.title.contains(q, ignoreCase = true) || (q.all { it.isDigit() } && (i + 1).toString() == q)
        }.map { it.value }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(book?.title ?: "书籍详情", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = { nav.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { pad ->
        when {
            loading && book == null -> Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            error != null && book == null -> Column(
                Modifier.fillMaxSize().padding(pad).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(10.dp))
                Button(onClick = { shelfTick++ }) { Text("重试") }
            }
            else -> {
                val b = book
                LazyColumn(
                    Modifier.fillMaxSize().padding(pad),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (b != null) {
                        item(key = "info_card") {
                            Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                        BookCoverThumb(b.cover, b.title, 84, 114)
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                            Text(b.title, fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 2)
                                            Text("作者：${b.author.ifBlank { "未知" }}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            if (b.category.isNotBlank()) {
                                                Text("${b.category}  ${if (b.status.isNotBlank()) "· ${b.status}" else ""}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                            }
                                            if (b.latestChapter.isNotBlank()) {
                                                Text("最新：${b.latestChapter}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Button(
                                            onClick = {
                                                val idx = savedIdx.coerceIn(0, maxOf(0, chapters.size - 1))
                                                nav.navigate(Routes.novelReader(bookId, idx))
                                            },
                                            enabled = chapters.isNotEmpty(),
                                            modifier = Modifier.weight(1f),
                                        ) { Text(if (savedIdx > 0) "继续阅读（第${savedIdx + 1}章）" else "开始阅读") }
                                        OutlinedButton(
                                            onClick = {
                                                if (inShelf) ExtPrefs.removeNovelShelf(bookId)
                                                else ExtPrefs.addNovelShelf(b.toJson(), bookId)
                                                inShelf = !inShelf
                                                shelfTick++
                                            },
                                        ) { Text(if (inShelf) "移出书架" else "加入书架") }
                                    }
                                    if (b.intro.isNotBlank()) {
                                        Text(
                                            b.intro,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = if (expandIntro) Int.MAX_VALUE else 4,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.clickable { expandIntro = !expandIntro },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    item(key = "toc_header") {
                        Text("全部目录（${chapters.size} 章）", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 6.dp))
                    }
                    item(key = "toc_filter") {
                        OutlinedTextField(
                            value = filter,
                            onValueChange = { filter = it },
                            placeholder = { Text("筛选章节名，或直接输入章节序号…") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    itemsIndexed(filtered, key = { _, c -> "ch_${c.url}" }) { _, c ->
                        val realIdx = chapters.indexOfFirst { it.url == c.url }.coerceAtLeast(0)
                        Text(
                            c.title,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (realIdx == savedIdx && savedIdx > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth()
                                .clickable { nav.navigate(Routes.novelReader(bookId, realIdx)) }
                                .padding(vertical = 10.dp, horizontal = 4.dp),
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NovelReaderScreen(nav: NavController, bookId: String, startIndex: Int) {
    val defaultNight = AppTheme.isDark()
    var night by remember { mutableStateOf(defaultNight) }
    var fontSize by remember { mutableFloatStateOf(19f) }
    var bookTitle by remember { mutableStateOf("") }
    var bookCover by remember { mutableStateOf("") }
    var chapters by remember { mutableStateOf<List<NovelApi.NovelChapter>>(emptyList()) }
    var index by remember { mutableIntStateOf(startIndex.coerceAtLeast(0)) }
    var chTitle by remember { mutableStateOf("") }
    var paragraphs by remember { mutableStateOf<List<String>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var tocOpen by remember { mutableStateOf(false) }
    var tocLoadTick by remember { mutableIntStateOf(0) }
    var bodyRetryTick by remember { mutableIntStateOf(0) }

    val bgColor = if (night) Color(0xFF17191F) else Color(0xFFF6F1E7)
    val fgColor = if (night) Color(0xFFD8D6D0) else Color(0xFF2E2C28)
    val subColor = if (night) Color(0xFF8E929C) else Color(0xFF7A776F)
    val scrollState = rememberScrollState()

    LaunchedEffect(bookId, tocLoadTick) {
        if (chapters.isNotEmpty()) return@LaunchedEffect
        runCatching { NovelApi.detail(bookId) }
            .onSuccess { (b, ch) ->
                bookTitle = b.title
                bookCover = b.cover
                chapters = ch
            }
            .onFailure { error = it.message ?: "目录加载失败" }
    }

    LaunchedEffect(chapters, index, bodyRetryTick) {
        if (chapters.isEmpty()) return@LaunchedEffect
        val target = index.coerceIn(0, chapters.lastIndex)
        if (target != index) {
            index = target
            return@LaunchedEffect
        }
        loading = true
        error = null
        scrollState.scrollTo(0)
        val ch = chapters[target]
        runCatching { NovelApi.chapterText(ch.url) }
            .onSuccess { ct ->
                chTitle = ct.title.ifBlank { ch.title }
                paragraphs = ct.paragraphs
                ExtPrefs.saveNovelProgress(bookId, target, chTitle, bookTitle, bookCover)
            }
            .onFailure { e ->
                error = e.message ?: "正文加载失败"
                paragraphs = emptyList()
            }
        loading = false
    }

    if (tocOpen) {
        AlertDialog(
            onDismissRequest = { tocOpen = false },
            title = { Text("选择章节（共 ${chapters.size} 章）") },
            text = {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                    itemsIndexed(chapters) { i, ch ->
                        Text(
                            ch.title,
                            color = if (i == index) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            fontWeight = if (i == index) FontWeight.Bold else FontWeight.Normal,
                            modifier = Modifier.fillMaxWidth()
                                .clickable {
                                    tocOpen = false
                                    index = i
                                }
                                .padding(vertical = 10.dp, horizontal = 6.dp),
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { tocOpen = false }) { Text("关闭") } },
        )
    }

    Column(Modifier.fillMaxSize().background(bgColor).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { nav.popBackStack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = fgColor)
            }
            Column(Modifier.weight(1f)) {
                Text(bookTitle.ifBlank { "小说阅读" }, color = fgColor, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (chapters.isEmpty()) "正在加载目录…" else "第 ${index.coerceAtMost(maxOf(0, chapters.size - 1)) + 1} / ${chapters.size} 章",
                    color = subColor,
                    fontSize = 12.sp,
                )
            }
            TextButton(onClick = { fontSize = (fontSize - 1f).coerceAtLeast(14f) }) {
                Text("A-", color = fgColor, fontWeight = FontWeight.Bold)
            }
            TextButton(onClick = { fontSize = (fontSize + 1f).coerceAtMost(28f) }) {
                Text("A+", color = fgColor, fontWeight = FontWeight.Bold)
            }
            TextButton(onClick = { tocOpen = true }) { Text("目录", color = fgColor) }
            IconButton(onClick = { night = !night }) {
                Icon(if (night) Icons.Rounded.LightMode else Icons.Rounded.DarkMode, contentDescription = "切换日间/夜间", tint = fgColor)
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                loading && paragraphs.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                error != null && paragraphs.isEmpty() -> Column(
                    Modifier.fillMaxSize().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(error.orEmpty(), color = if (night) Color(0xFFFF8A80) else Color(0xFFD32F2F))
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { bodyRetryTick++ }) { Text("重新加载本章") }
                }
                else -> SelectionContainer(
                    Modifier.fillMaxSize().verticalScroll(scrollState),
                ) {
                    Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                        Text(chTitle, fontSize = (fontSize + 2f).sp, fontWeight = FontWeight.Bold, color = fgColor, modifier = Modifier.padding(bottom = 18.dp))
                        paragraphs.forEach { p ->
                            Text(
                                "　　$p",
                                fontSize = fontSize.sp,
                                lineHeight = (fontSize * 1.68f).sp,
                                color = fgColor,
                                modifier = Modifier.padding(bottom = 14.dp),
                            )
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = subColor.copy(alpha = 0.25f))
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(
                onClick = { if (index > 0) index-- },
                enabled = index > 0 && !loading,
                modifier = Modifier.weight(1f),
            ) { Text("上一章", color = if (index > 0) fgColor else subColor) }
            Button(
                onClick = { if (chapters.isNotEmpty() && index < chapters.lastIndex) index++ },
                enabled = chapters.isNotEmpty() && index < chapters.lastIndex && !loading,
                modifier = Modifier.weight(1f),
            ) { Text("下一章") }
        }
    }
}
