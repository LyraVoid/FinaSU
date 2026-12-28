package me.weishu.kernelsu.ui.screen.install

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.Dialog as CouiDialog
import com.itos.coui.menu.rememberCouiWindowBackdrop
import com.itos.coui.textfield.UnderlinedTextField
import com.itos.coui.theme.CouiTheme
import me.weishu.kernelsu.R
import me.weishu.kernelsu.data.model.UiSkin
import me.weishu.kernelsu.ui.LocalUiSkin
import me.weishu.kernelsu.ui.component.material.FolkAlertDialog

@Composable
internal fun BlockModulesDialog(
    visible: Boolean,
    editing: Boolean,
    value: String,
    onValueChange: (String) -> Unit,
    invalid: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    if (!visible) return
    val title = stringResource(
        if (editing) R.string.install_block_modules_list else R.string.install_block_modules_confirm_title,
    )
    val message = stringResource(
        if (editing) R.string.install_block_modules_warning else R.string.install_block_modules_confirm_message,
    )
    val label = stringResource(R.string.install_block_modules_list)
    val helper = stringResource(
        if (invalid) R.string.install_block_modules_invalid else R.string.install_block_modules_summary,
    )
    val confirmLabel = stringResource(
        if (editing) R.string.confirm else R.string.install_block_modules_confirm_ok,
    )
    val dismissLabel = stringResource(android.R.string.cancel)

    if (LocalUiSkin.current == UiSkin.COUI) {
        val backdrop = rememberCouiWindowBackdrop()
        CouiDialog(
            visible = true,
            onDismissRequest = onDismiss,
            title = title,
            message = message,
            confirmAction = CouiDialogAction(confirmLabel, onConfirm, enabled = !invalid),
            dismissAction = CouiDialogAction(dismissLabel, onDismiss),
            backdrop = backdrop,
            material = if (backdrop != null && CouiDialogDefaults.isMaterialSupported()) {
                CouiDialogDefaults.material(CouiTheme.isDark)
            } else {
                null
            },
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                UnderlinedTextField(
                    value = value,
                    onValueChange = onValueChange,
                    modifier = Modifier.fillMaxWidth(),
                    title = label,
                    clearable = false,
                    minLines = 1,
                    maxLines = 1,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
                )
                Text(
                    text = helper,
                    modifier = Modifier.padding(horizontal = 16.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (invalid) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        return
    }

    FolkAlertDialog(
        title = title,
        onDismissRequest = onDismiss,
        message = message,
        confirmText = confirmLabel,
        onConfirm = onConfirm,
        confirmEnabled = !invalid,
        dismissText = dismissLabel,
        content = {
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                label = { Text(label) },
                singleLine = true,
                isError = invalid,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
                supportingText = {
                    Text(
                        text = helper,
                        color = if (invalid) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            )
        },
    )
}
