package me.weishu.kernelsu.ui.component.material

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FabPosition
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Scaffold as CouiScaffold
import com.itos.coui.theme.LocalCouiDarkTheme
import me.weishu.kernelsu.data.model.UiSkin
import me.weishu.kernelsu.ui.LocalUiSkin
import me.weishu.kernelsu.ui.coui.LocalCouiPageColors
import me.weishu.kernelsu.wallpaper.LocalFolkWallpaperTokens

@Composable
fun ExpressiveScaffold(
    modifier: Modifier = Modifier,
    topBar: @Composable () -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    snackbarHost: @Composable () -> Unit = {},
    floatingActionButton: @Composable () -> Unit = {},
    floatingActionButtonPosition: FabPosition = FabPosition.End,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    contentColor: Color = contentColorFor(containerColor),
    contentWindowInsets: WindowInsets = ScaffoldDefaults.contentWindowInsets,
    content: @Composable (PaddingValues) -> Unit,
) {
    if (LocalUiSkin.current == UiSkin.COUI) {
        val colors = CouiPageDefaults.themeColors(LocalCouiDarkTheme.current == true)
        val wallpaperActive = LocalFolkWallpaperTokens.current != null
        Box(modifier.fillMaxSize()) {
            CouiScaffold(
                modifier = Modifier.fillMaxSize(),
                topBar = topBar,
                bottomBar = bottomBar,
                containerColor = if (wallpaperActive) Color.Transparent else colors.background,
                windowInsets = contentWindowInsets,
                floatingActionButton = {
                    Box(
                        Modifier
                            .align(
                                when (floatingActionButtonPosition) {
                                    FabPosition.Start -> Alignment.BottomStart
                                    FabPosition.Center -> Alignment.BottomCenter
                                    else -> Alignment.BottomEnd
                                }
                            )
                            .padding(16.dp)
                    ) {
                        floatingActionButton()
                    }
                },
                content = { padding ->
                    CompositionLocalProvider(LocalCouiPageColors provides colors) {
                        content(padding)
                    }
                },
            )
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
            ) {
                snackbarHost()
            }
        }
        return
    }

    // In wallpaper mode the page canvas is transparent so the wallpaper stays continuous, while the
    // bars draw their own reading platform (chrome) with a soft outer edge.
    val wallpaperActive = LocalFolkWallpaperTokens.current != null
    Scaffold(
        modifier = modifier,
        topBar = {
            if (wallpaperActive) WallpaperChromeZone(ChromeEdge.Top) { topBar() } else topBar()
        },
        bottomBar = {
            if (wallpaperActive) WallpaperChromeZone(ChromeEdge.Bottom) { bottomBar() } else bottomBar()
        },
        snackbarHost = snackbarHost,
        floatingActionButton = floatingActionButton,
        floatingActionButtonPosition = floatingActionButtonPosition,
        containerColor = if (wallpaperActive) Color.Transparent else containerColor,
        contentColor = if (wallpaperActive) MaterialTheme.colorScheme.onSurface else contentColor,
        contentWindowInsets = contentWindowInsets,
        content = content,
    )
}

@Composable
fun expressiveTopAppBarColors(
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    scrolledContainerColor: Color = containerColor,
): TopAppBarColors {
    // Wallpaper mode draws the bar platform in WallpaperChromeZone, so the bar itself is transparent
    // and only needs its content colors.
    val tokens = LocalFolkWallpaperTokens.current
    if (tokens != null) {
        return TopAppBarDefaults.topAppBarColors(
            containerColor = Color.Transparent,
            scrolledContainerColor = Color.Transparent,
            titleContentColor = tokens.chrome.contentColor,
            navigationIconContentColor = tokens.chrome.contentColor,
            actionIconContentColor = tokens.chrome.contentColor,
        )
    }
    return TopAppBarDefaults.topAppBarColors(
        containerColor = containerColor,
        scrolledContainerColor = scrolledContainerColor,
    )
}
