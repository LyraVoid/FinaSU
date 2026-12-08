package me.weishu.kernelsu.ui.component.bottombar.coui

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itos.coui.effect.couiNavigationFeedback
import com.itos.coui.theme.CouiTheme
import me.weishu.kernelsu.ui.LocalMainPagerState
import me.weishu.kernelsu.ui.component.MorphDigits
import me.weishu.kernelsu.ui.component.bottombar.BadgeTone
import me.weishu.kernelsu.ui.component.bottombar.BottomBarDestination
import me.weishu.kernelsu.ui.component.bottombar.NavBadge
import me.weishu.kernelsu.ui.component.bottombar.NavBarIcon
import me.weishu.kernelsu.ui.component.bottombar.NavigationBadgeState
import me.weishu.kernelsu.ui.component.bottombar.badgeFor
import me.weishu.kernelsu.ui.coui.CouiIconMapping
import me.weishu.kernelsu.ui.util.useFullFeaturedLayout

val CouiFloatingBarReservedHeight: Dp = 88.dp

@Composable
internal fun CouiFloatingBar(
    navigationBadge: NavigationBadgeState,
    onUserInteraction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!useFullFeaturedLayout()) return
    val mainPagerState = LocalMainPagerState.current
    val destinations = mainPagerState.destinations
    if (destinations.isEmpty()) return
    Box(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(
                WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
            )
            .padding(horizontal = 16.dp, vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth().height(56.dp),
            shape = CircleShape,
            color = CouiTheme.colorScheme.container,
        ) {
            CouiNavRow(
                destinations = destinations,
                selectedIndex = mainPagerState.selectedPage,
                navigationBadge = navigationBadge,
                itemHeight = 48.dp,
                onSelect = { destination ->
                    if (destination == mainPagerState.selectedDestination) return@CouiNavRow
                    onUserInteraction()
                    mainPagerState.animateToDestination(destination)
                    me.weishu.kernelsu.media.MediaFeedback.navigation()
                },
            )
        }
    }
}

@Composable
internal fun CouiFixedBar(
    navigationBadge: NavigationBadgeState,
    modifier: Modifier = Modifier,
) {
    if (!useFullFeaturedLayout()) return
    val mainPagerState = LocalMainPagerState.current
    val destinations = mainPagerState.destinations
    if (destinations.isEmpty()) return
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        color = CouiTheme.colorScheme.container,
    ) {
        CouiNavRow(
            destinations = destinations,
            selectedIndex = mainPagerState.selectedPage,
            navigationBadge = navigationBadge,
            itemHeight = 64.dp,
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(
                    WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
                ),
            onSelect = { destination ->
                if (destination == mainPagerState.selectedDestination) return@CouiNavRow
                mainPagerState.animateToDestination(destination)
                me.weishu.kernelsu.media.MediaFeedback.navigation()
            },
        )
    }
}

@Composable
private fun CouiNavRow(
    destinations: List<BottomBarDestination>,
    selectedIndex: Int,
    navigationBadge: NavigationBadgeState,
    itemHeight: Dp,
    onSelect: (BottomBarDestination) -> Unit,
    modifier: Modifier = Modifier,
) {
    val dark = CouiTheme.isDark
    val selectedColor = (if (dark) Color.White else Color.Black).copy(alpha = 230f / 255f)
    val unselectedColor = (if (dark) Color.White else Color.Black).copy(alpha = 184f / 255f)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(itemHeight)
            .selectableGroup()
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        destinations.forEachIndexed { index, destination ->
            val selected = index == selectedIndex
            val tint = if (selected) selectedColor else unselectedColor
            val interactionSource = remember { MutableInteractionSource() }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .height(itemHeight - 8.dp)
                    .selectable(
                        selected = selected,
                        interactionSource = interactionSource,
                        indication = null,
                        role = Role.Tab,
                        onClick = { onSelect(destination) },
                    )
                    .couiNavigationFeedback(dark, interactionSource)
                    .padding(top = 4.dp, start = 2.dp, end = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Top,
            ) {
                Box(Modifier.size(24.dp)) {
                    NavBarIcon(destination, selected, tint = tint)
                    badgeFor(destination, navigationBadge)?.let { badge ->
                        CouiNavBadge(
                            badge = badge,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = 8.dp, y = (-4).dp),
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(destination.label),
                    color = tint,
                    fontSize = 10.sp,
                    lineHeight = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun CouiNavBadge(badge: NavBadge, modifier: Modifier = Modifier) {
    val containerColor = when (badge.tone) {
        BadgeTone.Alert -> MaterialTheme.colorScheme.error
        BadgeTone.Accent -> CouiTheme.colorScheme.accent
    }
    val contentColor = when (badge.tone) {
        BadgeTone.Alert -> MaterialTheme.colorScheme.onError
        BadgeTone.Accent -> CouiTheme.colorScheme.onAccent
    }
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 16.dp, minHeight = 16.dp)
            .clip(CircleShape)
            .background(containerColor)
            .padding(horizontal = 4.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        MorphDigits(
            value = badge.count.toString(),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 10.sp),
            color = contentColor,
        )
    }
}

@Composable
internal fun couiNavIcon(destination: BottomBarDestination, selected: Boolean): ImageVector = when (destination) {
    BottomBarDestination.SuperUser -> CouiIconMapping.shieldUser
    BottomBarDestination.Setting -> if (selected) CouiIconMapping.setting else CouiIconMapping.settingOutlined
    else -> if (selected) destination.iconSelected else destination.iconNotSelected
}
