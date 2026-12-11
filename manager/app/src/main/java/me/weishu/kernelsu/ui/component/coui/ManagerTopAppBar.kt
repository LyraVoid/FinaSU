package me.weishu.kernelsu.ui.component.coui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.itos.coui.backdrop.CouiBackdrop
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.topappbar.CouiCollapsingAppBarDefaults
import com.itos.coui.topappbar.CouiTopAppBarDefaults
import com.itos.coui.topappbar.CouiTopAppBarScrollBehavior
import com.itos.coui.topappbar.LargeTopAppBar
import com.itos.coui.topappbar.TopAppBarSurface
import com.itos.coui.topappbar.TopAppBar as CouiTopAppBar
import me.weishu.kernelsu.wallpaper.LocalFolkWallpaperTokens

internal val CompactSearchListSpacing = CouiPageDefaults.groupSpacing / 2
// The COUI large title's blur extends below the measured top bar.
internal val LargeTopBarContentSpacing = 8.dp

@Composable
internal fun ManagerCouiCompactHeader(
    backdrop: CouiBackdrop,
    title: @Composable () -> Unit,
    navigationIcon: @Composable () -> Unit,
    actions: @Composable RowScope.() -> Unit,
    windowInsets: WindowInsets = CouiTopAppBarDefaults.windowInsets,
    height: Dp = CouiTopAppBarDefaults.height,
    alignHomeTitle: Boolean = false,
    belowTitle: @Composable () -> Unit,
) {
    val colors = managerTopAppBarColors()
    TopAppBarSurface(
        modifier = Modifier.fillMaxWidth(),
        backdrop = backdrop,
        referenceBlurRadius = with(LocalDensity.current) { 30f.toDp() },
        bottomExtension = CompactSearchListSpacing - 2.dp,
        gradientSpeed = 3f,
        gradientColor = colors.backgroundColor,
    ) {
        Column {
            CompositionLocalProvider(LocalManagerCouiToolbar provides true) {
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .windowInsetsPadding(windowInsets)
                        .then(if (alignHomeTitle) Modifier.clipToBounds() else Modifier)
                        .height(height)
                        .padding(start = if (alignHomeTitle) 0.dp else 12.dp, end = if (alignHomeTitle) 4.dp else 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CompositionLocalProvider(LocalContentColor provides colors.navigationIconColor) {
                        if (alignHomeTitle) {
                            Box(Modifier.widthIn(min = 12.dp).padding(start = 4.dp)) { navigationIcon() }
                        } else {
                            navigationIcon()
                        }
                    }
                    Box(
                        Modifier.weight(1f)
                            .padding(start = if (alignHomeTitle) 4.dp else 8.dp, end = if (alignHomeTitle) 4.dp else 8.dp)
                            .semantics { heading() },
                    ) {
                        CompositionLocalProvider(LocalContentColor provides colors.titleColor) {
                            ProvideTextStyle(CouiTopAppBarDefaults.titleTextStyle(), title)
                        }
                    }
                    CompositionLocalProvider(LocalContentColor provides colors.actionIconColor) { actions() }
                }
            }
            belowTitle()
        }
    }
}

class ManagerTopBarScrollBehavior internal constructor(
    internal val coui: CouiTopAppBarScrollBehavior,
    internal val sharedSearchSurface: Boolean = false,
    private val offsetScale: Float = 1f,
) {
    val nestedScrollConnection: NestedScrollConnection = if (sharedSearchSurface) {
        // The standalone COUI state travels the search title's full height. Map it
        // to the manager's shorter title travel while keeping COUI's spring and snap.
        val connection = coui.nestedScrollConnection
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource) =
                connection.onPreScroll(available / offsetScale, source) * offsetScale

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) =
                connection.onPostScroll(consumed / offsetScale, available / offsetScale, source) * offsetScale

            override suspend fun onPostFling(consumed: Velocity, available: Velocity) =
                connection.onPostFling(consumed / offsetScale, available / offsetScale) * offsetScale
        }
    } else {
        coui.nestedScrollConnection
    }

    internal fun contentPadding(padding: PaddingValues, density: Density): PaddingValues {
        val state = coui.state
        if (!sharedSearchSurface) {
            val adjusted = state.contentPadding(padding, density)
            return object : PaddingValues by adjusted {
                override fun calculateTopPadding() = adjusted.calculateTopPadding() + LargeTopBarContentSpacing
            }
        }
        return object : PaddingValues by padding {
            override fun calculateTopPadding() = (padding.calculateTopPadding() +
                CompactSearchListSpacing +
                with(density) { (state.contentTranslationY * offsetScale).toDp() }).coerceAtLeast(0.dp)
        }
    }
}

@Composable
fun rememberManagerTopBarScrollBehavior(sharedSearchSurface: Boolean = false): ManagerTopBarScrollBehavior {
    val behavior = CouiTopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val scale = with(LocalDensity.current) {
        (CouiTopAppBarDefaults.expandedHeight.roundToPx() - CouiTopAppBarDefaults.collapsedHeight.roundToPx()) /
            CouiCollapsingAppBarDefaults.titleHeight.roundToPx().toFloat()
    }
    return remember(behavior, sharedSearchSurface, scale) {
        ManagerTopBarScrollBehavior(behavior, sharedSearchSurface, scale)
    }
}

@Composable
fun ManagerLargeTopAppBar(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    windowInsets: WindowInsets = TopAppBarDefaults.windowInsets,
    scrollBehavior: ManagerTopBarScrollBehavior? = null,
    collapsedHeight: Dp = CouiTopAppBarDefaults.collapsedHeight,
    collapsedTitleStyle: TextStyle = TextStyle.Default,
) {
    val backdrop = checkNotNull(LocalManagerCouiBodyBackdrop.current)
    CompositionLocalProvider(LocalManagerCouiToolbar provides true) {
        LargeTopAppBar(
            modifier = modifier,
            title = title,
            navigationIcon = navigationIcon,
            actions = actions,
            windowInsets = windowInsets,
            backdrop = backdrop,
            scrollBehavior = scrollBehavior?.coui,
            collapsedHeight = collapsedHeight,
            collapsedTitleStyle = collapsedTitleStyle,
            colors = managerTopAppBarColors(),
        )
    }
}

@Composable
fun ManagerTopAppBar(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    windowInsets: WindowInsets = TopAppBarDefaults.windowInsets,
) {
    val backdrop = checkNotNull(LocalManagerCouiBodyBackdrop.current)
    CompositionLocalProvider(LocalManagerCouiToolbar provides true) {
        CouiTopAppBar(
            modifier = modifier,
            title = title,
            navigationIcon = navigationIcon,
            actions = actions,
            windowInsets = windowInsets,
            backdrop = backdrop,
            colors = managerTopAppBarColors(),
        )
    }
}

@Composable
private fun managerTopAppBarColors() = CouiTopAppBarDefaults.colors(
    backgroundColor = LocalFolkWallpaperTokens.current?.chrome?.fill ?: Color.Unspecified,
)
