package me.weishu.kernelsu.ui.component.material

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import me.weishu.kernelsu.ui.theme.FolkShape
import me.weishu.kernelsu.wallpaper.LocalFolkWallpaperTokens

object FolkDialogDefaults {
    val Shape = FolkShape.Dialog
    val MaxBodyHeight: Dp = 360.dp
    val MinBodyHeight: Dp = 160.dp

    @Composable
    fun bodyMaxHeight(): Dp = folkDialogBodyMaxHeight(LocalConfiguration.current.screenHeightDp.dp)
}

internal fun folkDialogBodyMaxHeight(screenHeight: Dp): Dp =
    (screenHeight - 200.dp).coerceIn(FolkDialogDefaults.MinBodyHeight, FolkDialogDefaults.MaxBodyHeight)

@Composable
fun FolkAlertDialog(
    title: String? = null,
    onDismissRequest: () -> Unit,
    confirmText: String? = null,
    onConfirm: (() -> Unit)? = null,
    dismissText: String? = null,
    onDismiss: (() -> Unit)? = null,
    message: String? = null,
    confirmEnabled: Boolean = true,
    dismissEnabled: Boolean = true,
    busy: Boolean = false,
    destructive: Boolean = false,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val bodyMaxHeight = FolkDialogDefaults.bodyMaxHeight()
    CompositionLocalProvider(LocalFolkWallpaperTokens provides null) {
        AlertDialog(
            onDismissRequest = { if (!busy) onDismissRequest() },
            title = title?.takeIf { it.isNotBlank() }?.let {
                { Text(text = it, style = MaterialTheme.typography.headlineSmall) }
            },
            text = if (message != null || content != null) {
                {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = bodyMaxHeight)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (message != null) {
                            Text(text = message, style = MaterialTheme.typography.bodyMedium)
                        }
                        content?.invoke(this)
                    }
                }
            } else {
                null
            },
            confirmButton = {
                if (confirmText != null) {
                    FolkTextButton(
                        onClick = { onConfirm?.invoke() },
                        enabled = confirmEnabled && !busy,
                        colors = if (destructive) {
                            ButtonDefaults.textButtonColors(
                                contentColor = MaterialTheme.colorScheme.error,
                            )
                        } else {
                            ButtonDefaults.textButtonColors()
                        },
                    ) {
                        Text(confirmText)
                    }
                }
            },
            dismissButton = dismissText?.let {
                {
                    FolkTextButton(
                        onClick = onDismiss ?: onDismissRequest,
                        enabled = dismissEnabled && !busy,
                    ) {
                        Text(it)
                    }
                }
            },
            shape = FolkDialogDefaults.Shape,
        )
    }
}
