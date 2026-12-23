package me.weishu.kernelsu.ui.component.dialog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.itos.coui.button.CouiButtonStyle
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.Dialog as CouiDialog
import com.itos.coui.menu.rememberCouiWindowBackdrop
import com.itos.coui.text.CouiTextKind
import com.itos.coui.theme.CouiTheme
import me.weishu.kernelsu.R
import me.weishu.kernelsu.data.model.UiSkin
import me.weishu.kernelsu.ui.LocalUiSkin
import me.weishu.kernelsu.ui.component.coui.CouiLinearProgressIndicator
import me.weishu.kernelsu.ui.component.coui.rememberCouiTextStyle
import me.weishu.kernelsu.ui.component.markdown.MarkdownContent
import me.weishu.kernelsu.ui.component.material.FolkAlertDialog

@Composable
fun ManagerUpdateDialog(
    versionName: String,
    changelog: String,
    busy: Boolean,
    progress: Int,
    onUpdate: () -> Unit,
    onBrowser: () -> Unit,
    onDismiss: () -> Unit,
) {
    if (LocalUiSkin.current == UiSkin.COUI) {
        ManagerUpdateDialogCoui(versionName, changelog, busy, progress, onUpdate, onBrowser, onDismiss)
    } else {
        ManagerUpdateDialogMaterial(versionName, changelog, busy, progress, onUpdate, onBrowser, onDismiss)
    }
}

@Composable
private fun ManagerUpdateDialogMaterial(
    versionName: String,
    changelog: String,
    busy: Boolean,
    progress: Int,
    onUpdate: () -> Unit,
    onBrowser: () -> Unit,
    onDismiss: () -> Unit,
) {
    val content: (@Composable ColumnScope.() -> Unit)? = when {
        busy -> {
            {
                UpdateProgress(progress) { fraction ->
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                }
            }
        }
        changelog.isNotBlank() -> {
            {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                ) {
                    MarkdownContent(content = changelog, isMarkdown = true)
                }
            }
        }
        else -> null
    }
    FolkAlertDialog(
        title = stringResource(R.string.manager_update_title, versionName),
        onDismissRequest = onDismiss,
        confirmText = if (busy) null else stringResource(R.string.manager_update_in_app),
        onConfirm = onUpdate,
        extraActionText = if (busy) null else stringResource(R.string.manager_update_browser),
        onExtraAction = onBrowser,
        dismissText = stringResource(if (busy) R.string.manager_update_hide else android.R.string.cancel),
        onDismiss = onDismiss,
        content = content,
    )
}

@Composable
private fun ManagerUpdateDialogCoui(
    versionName: String,
    changelog: String,
    busy: Boolean,
    progress: Int,
    onUpdate: () -> Unit,
    onBrowser: () -> Unit,
    onDismiss: () -> Unit,
) {
    val backdrop = rememberCouiWindowBackdrop()
    val contentPadding = Modifier.padding(
        horizontal = CouiDialogDefaults.contentPadding,
    ).padding(top = CouiDialogDefaults.titleBottom, bottom = CouiDialogDefaults.messageBottom)
    CouiDialog(
        visible = true,
        onDismissRequest = onDismiss,
        title = stringResource(R.string.manager_update_title, versionName),
        confirmAction = if (busy) {
            CouiDialogAction(
                text = stringResource(R.string.manager_update_hide),
                onClick = onDismiss,
            )
        } else {
            CouiDialogAction(
                text = stringResource(R.string.manager_update_in_app),
                onClick = onUpdate,
                style = CouiButtonStyle.Primary,
            )
        },
        dismissAction = if (busy) null else CouiDialogAction(
            text = stringResource(R.string.manager_update_browser),
            onClick = onBrowser,
        ),
        backdrop = backdrop,
        material = if (backdrop != null && CouiDialogDefaults.isMaterialSupported()) {
            CouiDialogDefaults.material(CouiTheme.isDark)
        } else null,
    ) {
        when {
            busy -> UpdateProgress(
                progress = progress,
                modifier = contentPadding,
                style = rememberCouiTextStyle(CouiTextKind.ItemSummary),
                color = CouiTheme.colorScheme.onSurfaceVariant,
            ) { fraction ->
                CouiLinearProgressIndicator(progress = fraction)
            }
            changelog.isNotBlank() -> Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = CouiDialogDefaults.maxHeight - 160.dp)
                    .then(contentPadding),
            ) {
                MarkdownContent(content = changelog, isMarkdown = true)
            }
        }
    }
}

@Composable
private fun UpdateProgress(
    progress: Int,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyMedium,
    color: Color = Color.Unspecified,
    indicator: @Composable (Float) -> Unit,
) {
    val value = progress.coerceIn(0, 100)
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        indicator(value / 100f)
        Text(
            text = if (value >= 100) {
                stringResource(R.string.manager_update_installing)
            } else {
                stringResource(R.string.manager_update_downloading, value)
            },
            style = style,
            color = color,
        )
    }
}
