package me.weishu.kernelsu.ui.component.coui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.topappbar.CouiCollapsingAppBarDefaults
import com.itos.coui.topappbar.CouiTopAppBarDefaults
import com.itos.coui.topappbar.CouiTopAppBarScrollBehavior
import com.itos.coui.topappbar.LargeTopAppBar
import com.itos.coui.topappbar.TopAppBar as CouiTopAppBar

internal val CompactSearchListSpacing = CouiPageDefaults.groupSpacing / 2
// The COUI large title's blur extends below the measured top bar.
internal val LargeTopBarContentSpacing = 8.dp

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
        )
    }
}
