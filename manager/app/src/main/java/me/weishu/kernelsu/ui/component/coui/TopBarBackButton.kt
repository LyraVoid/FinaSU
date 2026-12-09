package me.weishu.kernelsu.ui.component.coui

import android.os.Build
import android.util.Log
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.itos.coui.effect.CouiFloatingRenderer
import com.itos.coui.effect.couiButtonFeedback
import com.itos.coui.theme.CouiTheme
import com.itos.coui.topappbar.CouiTopAppBarButtonDefaults
import com.itos.coui.topappbar.TopAppBarButton
import me.weishu.kernelsu.R

internal val LocalManagerCouiToolbar = staticCompositionLocalOf { false }
internal val ManagerTopBarIconSize = 22.dp

@Composable
fun ManagerTopBarButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    if (Build.VERSION.SDK_INT >= 34 && LocalManagerCouiToolbar.current) {
        val renderer = remember {
            runCatching { CouiFloatingRenderer.standalone() }.getOrElse { error ->
                Log.w("ManagerTopBarButton", "Unable to initialize the COUI toolbar renderer", error)
                null
            }
        }
        if (renderer != null) {
            TopAppBarButton(
                modifier = modifier,
                onClick = onClick,
                enabled = enabled,
                renderer = renderer,
                style = CouiTopAppBarButtonDefaults.style(CouiTheme.isDark),
            ) {
                Box(Modifier.size(ManagerTopBarIconSize), contentAlignment = Alignment.Center, content = { content() })
            }
            return
        }
    }

    ManagerCircleButton(onClick = onClick, modifier = modifier, enabled = enabled) {
        Box(Modifier.size(ManagerTopBarIconSize), contentAlignment = Alignment.Center, content = { content() })
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ManagerCircleButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val theme = CouiTheme.colorScheme
    val clickModifier = if (onLongClick == null) {
        Modifier.clickable(source, null, enabled, role = Role.Button, onClick = onClick)
    } else {
        Modifier.combinedClickable(
            interactionSource = source,
            indication = null,
            enabled = enabled,
            role = Role.Button,
            onClick = onClick,
            onLongClick = onLongClick,
        )
    }
    Box(
        modifier = modifier.size(48.dp).then(clickModifier),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier.size(40.dp).clip(CircleShape).background(theme.container)
                .couiButtonFeedback(interactionSource = source, enabled = enabled),
            contentAlignment = Alignment.Center,
        ) {
            CompositionLocalProvider(
                LocalContentColor provides if (enabled) theme.onSurface else theme.onSurface.copy(alpha = 0.38f),
                content = {
                    Box(
                        Modifier.size(ManagerTopBarIconSize),
                        contentAlignment = Alignment.Center,
                        content = { content() },
                    )
                },
            )
        }
    }
}

@Composable
fun TopBarBackButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
) {
    ManagerTopBarButton(onClick = onClick, modifier = modifier) {
        Icon(painterResource(R.drawable.manager_coui_back), contentDescription)
    }
}
