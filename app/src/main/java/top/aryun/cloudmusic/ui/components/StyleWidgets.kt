package top.aryun.cloudmusic.ui.components

import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.aryun.cloudmusic.ui.theme.AppTheme
import top.aryun.cloudmusic.ui.theme.IosGreen
import top.aryun.cloudmusic.ui.theme.IosOffTrackDark
import top.aryun.cloudmusic.ui.theme.IosOffTrackLight
import top.aryun.cloudmusic.ui.theme.liquidGlassBorderBrush

/**
 * 跟随 UI 风格（Miuix / Material）的开关。
 * Miuix 模式用澎湃 OS 风格的大圆角胶囊滑块，Material 模式用原生 Material3 Switch。
 */
@Composable
fun AppSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    if (!AppTheme.isMiuix && !AppTheme.isLiquidGlass) {
        Switch(checked = checked, onCheckedChange = onCheckedChange, modifier = modifier)
        return
    }
    val onColor = if (AppTheme.isLiquidGlass) IosGreen else MaterialTheme.colorScheme.primary
    val offColor = when {
        AppTheme.isLiquidGlass -> if (AppTheme.isDark()) IosOffTrackDark else IosOffTrackLight
        else -> MaterialTheme.colorScheme.surfaceContainerHighest
    }
    val trackColor by animateColorAsState(
        targetValue = if (checked) onColor else offColor,
        label = "styleSwitchTrack",
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 23.dp else 2.dp,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "miuixSwitchThumb",
    )
    Box(
        modifier = modifier
            .width(52.dp)
            .height(31.dp)
            .clip(RoundedCornerShape(50))
            .background(trackColor)
            .then(
                if (onCheckedChange != null) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onCheckedChange(checked.not()) }
                } else Modifier
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .offset(x = thumbOffset)
                .size(27.dp)
                .shadow(elevation = 2.dp, shape = RoundedCornerShape(50))
                .clip(RoundedCornerShape(50))
                .background(MaterialTheme.colorScheme.surface),
        )
    }
}

/** 底部导航项数据（App.kt 的 TopTab 与自定义 Miuix 底栏共用）。 */
data class StyleNavItem(
    val route: String,
    @StringRes val label: Int,
    val icon: ImageVector,
)

/**
 * Miuix 风格底部导航：悬浮圆角胶囊条 + 柔和圆角选中底色 + 紧凑图文。
 * Material 模式仍走 App.kt 里的原生 NavigationBar / NavigationBarItem。
 */
@Composable
fun MiuixBottomBar(
    items: List<StyleNavItem>,
    selectedRoute: String?,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
        shadowElevation = 12.dp,
        tonalElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier
                .height(64.dp)
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEach { item ->
                MiuixBottomBarItem(
                    item = item,
                    selected = item.route == selectedRoute,
                    onClick = { onSelect(item.route) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun RowScope.MiuixBottomBarItem(
    item: StyleNavItem,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bgColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.11f) else MaterialTheme.colorScheme.surface.copy(alpha = 0f),
        label = "miuixTabBg",
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        label = "miuixTabColor",
    )
    Box(
        modifier = modifier
            .padding(horizontal = 2.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(bgColor)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(vertical = 5.dp),
        ) {
            Icon(
                imageVector = item.icon,
                contentDescription = stringResource(item.label),
                tint = contentColor,
                modifier = Modifier.size(22.dp),
            )
            Text(
                text = stringResource(item.label),
                color = contentColor,
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1,
            )
        }
    }
}

/**
 * iOS 26 液态玻璃底部导航：全胶囊磨砂玻璃悬浮条 + 高光边缘 + 圆润选中胶囊。
 */
@Composable
fun LiquidGlassBottomBar(
    items: List<StyleNavItem>,
    selectedRoute: String?,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val dark = AppTheme.isDark()
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = if (dark) Color(0xB81E2026) else Color(0xD6FFFFFF),
        border = BorderStroke(1.dp, liquidGlassBorderBrush(dark)),
        shadowElevation = 14.dp,
        tonalElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier
                .height(62.dp)
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEach { item ->
                val selected = item.route == selectedRoute
                val bgColor by animateColorAsState(
                    targetValue = if (selected) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                    } else Color.Transparent,
                    label = "lgTabBg",
                )
                val contentColor by animateColorAsState(
                    targetValue = if (selected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    label = "lgTabColor",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 2.dp, vertical = 6.dp)
                        .clip(RoundedCornerShape(50))
                        .background(bgColor)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { onSelect(item.route) },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.padding(vertical = 5.dp),
                    ) {
                        Icon(
                            imageVector = item.icon,
                            contentDescription = stringResource(item.label),
                            tint = contentColor,
                            modifier = Modifier.size(22.dp),
                        )
                        Text(
                            text = stringResource(item.label),
                            color = contentColor,
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}
