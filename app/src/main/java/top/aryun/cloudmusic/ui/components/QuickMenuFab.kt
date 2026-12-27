package top.aryun.cloudmusic.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DynamicFeed
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import top.aryun.cloudmusic.R
import top.aryun.cloudmusic.core.AppGraph
import top.aryun.cloudmusic.ui.Routes
import top.aryun.cloudmusic.ui.theme.AppTheme
import top.aryun.cloudmusic.ui.theme.liquidGlassBorderBrush
import kotlin.math.roundToInt

private data class QuickFabAction(
    val route: String,
    val labelRes: Int,
    val icon: ImageVector,
)

/**
 * 右下角悬浮功能球：
 *  - 点按：图标弹性旋转 135°（+ 变 ×）并展开「动态 / 历史 / 搜索」功能菜单；
 *  - 长按拖动：拖到屏幕任意位置，松手按屏幕比例持久化位置（默认右下角，避开底栏与迷你播放条）；
 *  - 菜单自动根据所在半屏向上或向下展开，点击外部遮罩或返回键收起。
 */
@Composable
fun QuickMenuFab(
    nav: NavController,
    currentRoute: String?,
    bottomBarHeightPx: Int,
    modifier: Modifier = Modifier,
) {
    val store = AppGraph.store
    // 订阅设置修订号：底栏净化开关、悬浮球开关变化时立即重算
    val navRevision by store.navSettingsRevision.collectAsStateWithLifecycle()
    val isMiuix = AppTheme.isMiuix
    val visibleActions = remember(navRevision) {
        buildList {
            if (!store.hideNavDynamic) {
                add(QuickFabAction(Routes.DYNAMICS, R.string.app_tab_dynamics, Icons.Rounded.DynamicFeed))
            }
            if (!store.hideNavLibrary) {
                add(QuickFabAction(Routes.LIBRARY, R.string.app_tab_library, Icons.Rounded.History))
            }
            if (!store.hideNavSearch) {
                add(QuickFabAction(Routes.SEARCH, R.string.app_tab_search, Icons.Rounded.Search))
            }
            add(QuickFabAction(Routes.SCHEDULE, R.string.app_tab_schedule, Icons.Rounded.CalendarMonth))
            add(QuickFabAction(Routes.settings("ACCOUNTS"), R.string.fab_account_manage, Icons.Rounded.AccountCircle))
        }
    }

    if (!store.showFab || visibleActions.isEmpty()) return

    var expanded by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(currentRoute) { expanded = false }
    BackHandler(enabled = expanded) { expanded = false }

    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val fabSizeDp = 56.dp
        val fabPx = with(density) { fabSizeDp.toPx() }
        val marginPx = with(density) { 20.dp.toPx() }
        val statusTopPx = WindowInsets.statusBars.getTop(density).toFloat()
        val navBottomPx = WindowInsets.navigationBars.getBottom(density).toFloat()
        val topLimit = statusTopPx + with(density) { 8.dp.toPx() }

        // 默认右下角：紧贴底部导航栏正上方（底栏高度由 App 根布局实测传入）
        val defaultBottomClearance = if (bottomBarHeightPx > 0) {
            bottomBarHeightPx.toFloat() + with(density) { 10.dp.toPx() }
        } else {
            navBottomPx + with(density) { 88.dp.toPx() }
        }

        val maxX = (constraints.maxWidth - fabPx).coerceAtLeast(0f)
        val maxY = (constraints.maxHeight - fabPx).coerceAtLeast(0f)
        val travelY = (maxY - topLimit).coerceAtLeast(1f)

        var fabOffset by remember { mutableStateOf<IntOffset?>(null) }
        // 是否为用户拖动过的自定义位置（未拖过时始终贴实测底栏正上方，首次实测高度回填后自动贴合）
        var hasCustomPosition by remember {
            mutableStateOf(store.fabPosX >= 0f && store.fabPosY >= 0f)
        }

        LaunchedEffect(constraints.maxWidth, constraints.maxHeight, defaultBottomClearance) {
            val current = fabOffset
            if (!hasCustomPosition || current == null) {
                val sx = store.fabPosX
                val sy = store.fabPosY
                val x = if (hasCustomPosition && sx >= 0f) sx.coerceIn(0f, 1f) * maxX else maxX - marginPx
                val y = if (hasCustomPosition && sy >= 0f) {
                    topLimit + sy.coerceIn(0f, 1f) * travelY
                } else {
                    maxY - defaultBottomClearance
                }
                fabOffset = IntOffset(x.coerceIn(0f, maxX).roundToInt(), y.coerceIn(topLimit, maxY).roundToInt())
            } else {
                // 旋转屏幕 / 缩放界面后把悬浮球收回可视范围
                fabOffset = IntOffset(
                    current.x.coerceIn(0, maxX.toInt()),
                    current.y.coerceIn(topLimit.toInt(), maxY.toInt()),
                )
            }
        }

        val pos = fabOffset ?: return@BoxWithConstraints

        val rotation by animateFloatAsState(
            targetValue = if (expanded) 135f else 0f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMediumLow,
            ),
            label = "quickFabRotation",
        )
        val scale by animateFloatAsState(
            targetValue = if (dragging) 1.12f else 1f,
            animationSpec = spring(stiffness = Spring.StiffnessMedium),
            label = "quickFabScale",
        )

        val expandUp = pos.y > maxY * 0.42f
        val menuGapPx = with(density) { 12.dp.toPx() }
        var menuSize by remember { mutableStateOf(IntSize.Zero) }

        // 展开时的半透明遮罩（点击收起）
        if (expanded) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.22f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { expanded = false },
            )
        }

        // 功能选择菜单：图标右缘与主球对齐，根据半屏位置向上或向下弹出
        Box(
            modifier = Modifier.offset {
                IntOffset(
                    x = (pos.x + fabPx - menuSize.width).roundToInt(),
                    y = (if (expandUp) pos.y - menuSize.height - menuGapPx else pos.y + fabPx + menuGapPx).roundToInt(),
                )
            },
        ) {
            AnimatedVisibility(
                visible = expanded,
                enter = fadeIn(tween(160)) +
                    scaleIn(
                        initialScale = 0.72f,
                        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
                        transformOrigin = TransformOrigin(1f, if (expandUp) 1f else 0f),
                    ) +
                    slideInVertically(tween(180)) { if (expandUp) it / 5 else -it / 5 },
                exit = fadeOut(tween(120)) + scaleOut(targetScale = 0.75f) +
                    slideOutVertically(tween(140)) { if (expandUp) it / 5 else -it / 5 },
            ) {
                Column(
                    modifier = Modifier
                        .onSizeChanged { menuSize = it },
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    visibleActions.forEach { action ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(if (isMiuix) 14.dp else 20.dp),
                                color = MaterialTheme.colorScheme.surface,
                                shadowElevation = 4.dp,
                                modifier = Modifier.clickable {
                                    expanded = false
                                    nav.navigate(action.route) { launchSingleTop = true }
                                },
                            ) {
                                Text(
                                    text = stringResource(action.labelRes),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                )
                            }
                            Surface(
                                shape = if (isMiuix) RoundedCornerShape(18.dp) else CircleShape,
                                color = MaterialTheme.colorScheme.surface,
                                shadowElevation = 6.dp,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clickable {
                                        expanded = false
                                        nav.navigate(action.route) { launchSingleTop = true }
                                    },
                            ) {
                                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                    Icon(
                                        imageVector = action.icon,
                                        contentDescription = stringResource(action.labelRes),
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(24.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 主悬浮按钮：长按拖动 + 点按旋转展开
        Surface(
            modifier = Modifier
                .offset { pos }
                .size(fabSizeDp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .pointerInput(Unit) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            dragging = true
                            expanded = false
                        },
                        onDrag = { change, dragAmount: Offset ->
                            change.consume()
                            val cur = fabOffset ?: IntOffset.Zero
                            fabOffset = IntOffset(
                                (cur.x + dragAmount.x).roundToInt().coerceIn(0, maxX.toInt()),
                                (cur.y + dragAmount.y).roundToInt().coerceIn(topLimit.toInt(), maxY.toInt()),
                            )
                        },
                        onDragEnd = {
                            dragging = false
                            val cur = fabOffset
                            if (cur != null) {
                                hasCustomPosition = true
                                store.fabPosX = (cur.x / maxX.coerceAtLeast(1f)).coerceIn(0f, 1f)
                                store.fabPosY = ((cur.y - topLimit) / travelY).coerceIn(0f, 1f)
                            }
                        },
                        onDragCancel = {
                            dragging = false
                            val cur = fabOffset
                            if (cur != null) {
                                hasCustomPosition = true
                                store.fabPosX = (cur.x / maxX.coerceAtLeast(1f)).coerceIn(0f, 1f)
                                store.fabPosY = ((cur.y - topLimit) / travelY).coerceIn(0f, 1f)
                            }
                        },
                    )
                }
                .pointerInput(Unit) {
                    detectTapGestures(onTap = { expanded = !expanded })
                },
            shape = if (AppTheme.isLiquidGlass) CircleShape else if (isMiuix) RoundedCornerShape(20.dp) else CircleShape,
            color = if (AppTheme.isLiquidGlass) {
                if (AppTheme.isDark()) Color(0xF6232838) else Color(0xFCF8FCFF)
            } else MaterialTheme.colorScheme.primary,
            contentColor = if (AppTheme.isLiquidGlass) {
                MaterialTheme.colorScheme.primary
            } else MaterialTheme.colorScheme.onPrimary,
            border = if (AppTheme.isLiquidGlass) {
                BorderStroke(1.2.dp, liquidGlassBorderBrush(AppTheme.isDark()))
            } else null,
            shadowElevation = if (dragging) 18.dp else if (AppTheme.isLiquidGlass) 12.dp else 8.dp,
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                if (AppTheme.isLiquidGlass) {
                    androidx.compose.foundation.layout.Box(
                        Modifier
                            .align(Alignment.TopStart)
                            .padding(top = 10.dp, start = 14.dp)
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (AppTheme.isDark()) Color.White.copy(alpha = 0.35f) else Color.White)
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = stringResource(R.string.fab_quick_menu_desc),
                    modifier = Modifier
                        .size(30.dp)
                        .graphicsLayer { rotationZ = rotation },
                )
            }
        }
    }
}
