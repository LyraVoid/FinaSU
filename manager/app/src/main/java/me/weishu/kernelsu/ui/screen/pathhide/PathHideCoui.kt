package me.weishu.kernelsu.ui.screen.pathhide

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.FolderOff
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.itos.coui.button.Button as CouiButton
import com.itos.coui.button.CouiButtonStyle
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.Dialog as CouiDialog
import com.itos.coui.menu.rememberCouiWindowBackdrop
import com.itos.coui.textfield.UnderlinedTextField
import com.itos.coui.theme.CouiTheme
import me.weishu.kernelsu.R
import me.weishu.kernelsu.data.pathhide.PATH_HIDE_MAX_PATHS
import me.weishu.kernelsu.data.pathhide.PathHideInputs
import me.weishu.kernelsu.data.pathhide.PathHideInputError
import me.weishu.kernelsu.data.pathhide.PathHideStatus
import me.weishu.kernelsu.ui.component.coui.ManagerPageScaffold
import me.weishu.kernelsu.ui.component.coui.SegmentedColumn
import me.weishu.kernelsu.ui.component.coui.SegmentedListItem
import me.weishu.kernelsu.ui.component.coui.SegmentedSwitchItem
import me.weishu.kernelsu.ui.component.coui.TopBarBackButton
import me.weishu.kernelsu.ui.component.material.SnackBarHost
import me.weishu.kernelsu.ui.navigation3.LocalNavigator
import me.weishu.kernelsu.ui.viewmodel.PathHideUiState
import me.weishu.kernelsu.ui.viewmodel.PathHideViewModel

@Composable
internal fun PathHideCoui(state: PathHideUiState, viewModel: PathHideViewModel) {
    val navigator = LocalNavigator.current
    val snackbar = remember { SnackbarHostState() }
    val showAdd = rememberSaveable { mutableStateOf(false) }
    val showBatch = rememberSaveable { mutableStateOf(false) }
    var editingPath by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingPath by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    val status = state.status
    val canEdit = state.hasLoaded && status.supported && !state.busy
    val canClear = !state.busy && (
        status.configured || status.saved.paths.isNotEmpty() || status.kernel.enabled ||
            status.pendingReboot || status.configError != null || status.kernelError != null ||
            status.errors.isNotEmpty()
        )

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.clearMessage()
        }
    }

    PathDialogCoui(
        visible = showAdd.value,
        original = null,
        existing = status.saved.paths,
        onDismiss = { showAdd.value = false },
        onSave = {
            showAdd.value = false
            viewModel.addPaths(listOf(it))
        },
    )
    PathDialogCoui(
        visible = editingPath != null,
        original = editingPath,
        existing = status.saved.paths,
        onDismiss = { editingPath = null },
        onSave = {
            val expected = editingPath
            editingPath = null
            if (expected != null) viewModel.replacePath(expected, it)
        },
    )
    BatchPathDialogCoui(
        visible = showBatch.value,
        existing = status.saved.paths,
        onDismiss = { showBatch.value = false },
        onAdd = {
            showBatch.value = false
            viewModel.addPaths(it)
        },
    )
    deletingPath?.let { path ->
        PathHideConfirmDialogCoui(
            title = stringResource(R.string.path_hide_remove_title),
            message = "$path\n\n${stringResource(R.string.path_hide_remove_confirm)}",
            confirm = stringResource(R.string.path_hide_remove),
            onConfirm = {
                deletingPath = null
                viewModel.removePath(path)
            },
            onDismiss = { deletingPath = null },
        )
    }
    if (confirmClear) {
        PathHideConfirmDialogCoui(
            title = stringResource(R.string.path_hide_clear),
            message = stringResource(R.string.path_hide_clear_confirm),
            confirm = stringResource(R.string.path_hide_clear),
            onConfirm = {
                confirmClear = false
                viewModel.clear()
            },
            onDismiss = { confirmClear = false },
        )
    }

    ManagerPageScaffold(
        title = stringResource(R.string.path_hide_title),
        navigationIcon = { TopBarBackButton(onClick = { navigator.pop() }) },
        snackbarHost = { SnackBarHost(hostState = snackbar) },
    ) { modifier ->
        Column(modifier = modifier.padding(horizontal = 16.dp)) {
            if (state.loading && !state.hasLoaded) {
                Text(
                    text = stringResource(R.string.path_hide_loading),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            SegmentedColumn {
                item {
                    SegmentedSwitchItem(
                        icon = Icons.Filled.FolderOff,
                        title = stringResource(R.string.path_hide_enable),
                        summary = enableSummary(status),
                        checked = status.saved.enabled,
                        enabled = canEdit && (!status.susfsBlocked || status.saved.enabled),
                        onCheckedChange = viewModel::setEnabled,
                    )
                }
                item {
                    SegmentedListItem(
                        headlineContent = { Text(stringResource(R.string.path_hide_backend)) },
                        supportingContent = { Text(stringResource(R.string.path_hide_backend_summary)) },
                        leadingContent = { Icon(Icons.Filled.Info, null) },
                    )
                }
                item {
                    SegmentedListItem(
                        headlineContent = { Text(stringResource(R.string.path_hide_kernel_state)) },
                        supportingContent = { Text(kernelStateSummary(status)) },
                        leadingContent = { Icon(Icons.Filled.Info, null) },
                    )
                }
                item(visible = status.pendingReboot) {
                    SegmentedListItem(
                        headlineContent = { Text(stringResource(R.string.path_hide_pending_reboot)) },
                        leadingContent = { Icon(Icons.Filled.Warning, null) },
                    )
                }
            }

            errorLines(status).takeIf { it.isNotEmpty() }?.let { lines ->
                Text(
                    text = lines.joinToString("\n"),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }

            Spacer(Modifier.height(16.dp))
            SegmentedColumn(
                title = stringResource(
                    R.string.path_hide_saved_paths,
                    status.saved.paths.size,
                    PATH_HIDE_MAX_PATHS,
                ),
            ) {
                item {
                    SegmentedListItem(
                        headlineContent = { Text(stringResource(R.string.path_hide_add)) },
                        supportingContent = { Text(stringResource(R.string.path_hide_add_summary)) },
                        leadingContent = { Icon(Icons.Filled.Add, null) },
                        enabled = canEdit,
                        onClick = { showAdd.value = true },
                    )
                }
                item {
                    SegmentedListItem(
                        headlineContent = { Text(stringResource(R.string.path_hide_batch_add)) },
                        supportingContent = { Text(stringResource(R.string.path_hide_batch_add_summary)) },
                        leadingContent = { Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, null) },
                        enabled = canEdit,
                        onClick = { showBatch.value = true },
                    )
                }
                if (status.saved.paths.isEmpty()) {
                    item {
                        SegmentedListItem(
                            headlineContent = { Text(stringResource(R.string.path_hide_no_paths)) },
                            leadingContent = { Icon(Icons.Filled.FolderOff, null) },
                            enabled = false,
                        )
                    }
                } else {
                    status.saved.paths.forEach { path ->
                        item(key = path) {
                            SegmentedListItem(
                                headlineContent = { Text(path) },
                                leadingContent = { Icon(Icons.Filled.FolderOff, null) },
                                trailingContent = {
                                    CouiButton(
                                        text = stringResource(R.string.path_hide_remove),
                                        onClick = { deletingPath = path },
                                        enabled = canEdit,
                                        style = CouiButtonStyle.Secondary,
                                    )
                                },
                                enabled = canEdit,
                                onClick = { editingPath = path },
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            SegmentedColumn {
                item(visible = status.configured) {
                    SegmentedListItem(
                        headlineContent = { Text(stringResource(R.string.path_hide_apply_saved)) },
                        supportingContent = { Text(stringResource(R.string.path_hide_apply_saved_summary)) },
                        leadingContent = { Icon(Icons.Filled.Refresh, null) },
                        enabled = canEdit && !status.susfsBlocked,
                        onClick = viewModel::apply,
                    )
                }
                item(visible = canClear) {
                    SegmentedListItem(
                        headlineContent = { Text(stringResource(R.string.path_hide_clear)) },
                        supportingContent = { Text(stringResource(R.string.path_hide_clear_summary)) },
                        leadingContent = { Icon(Icons.Filled.DeleteSweep, null) },
                        enabled = canClear,
                        onClick = { confirmClear = true },
                    )
                }
            }

            val compatNote = if (status.supported && !status.compatSupported) {
                stringResource(R.string.path_hide_compat_note)
            } else {
                null
            }
            Text(
                text = listOfNotNull(
                    stringResource(R.string.path_hide_visibility_note),
                    stringResource(R.string.path_hide_scope_note, stringResource(R.string.profile_umount_modules)),
                    stringResource(R.string.path_hide_version_note),
                    compatNote,
                ).joinToString("\n\n"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
    }
}

@Composable
private fun PathHideConfirmDialogCoui(
    title: String,
    message: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    CouiDialog(
        visible = true,
        onDismissRequest = onDismiss,
        title = title,
        message = message,
        confirmAction = CouiDialogAction(text = confirm, onClick = onConfirm),
        dismissAction = CouiDialogAction(
            text = stringResource(android.R.string.cancel),
            onClick = onDismiss,
        ),
        dark = CouiTheme.isDark,
    ) {}
}

@Composable
private fun PathHideFormDialogCoui(
    visible: Boolean,
    title: String,
    valid: Boolean,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val backdrop = rememberCouiWindowBackdrop()
    val scroll = rememberScrollState()
    LaunchedEffect(visible) {
        if (visible) scroll.scrollTo(0)
    }
    CouiDialog(
        visible = visible,
        onDismissRequest = onDismiss,
        title = title,
        confirmAction = CouiDialogAction(stringResource(R.string.path_hide_save), onSave, enabled = valid),
        dismissAction = CouiDialogAction(stringResource(android.R.string.cancel), onDismiss),
        backdrop = backdrop,
        material = if (backdrop != null && CouiDialogDefaults.isMaterialSupported()) {
            CouiDialogDefaults.material(CouiTheme.isDark)
        } else {
            null
        },
    ) {
        Column(
            Modifier
                .padding(horizontal = CouiDialogDefaults.contentPadding)
                .heightIn(max = 360.dp)
                .verticalScroll(scroll),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Composable
private fun PathDialogCoui(
    visible: Boolean,
    original: String?,
    existing: List<String>,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var path by remember { mutableStateOf("") }
    LaunchedEffect(visible, original) {
        if (visible) path = original.orEmpty()
    }
    val invalid = path.isNotEmpty() && !PathHideInputs.validPath(path)
    val duplicate = path != original && path in existing
    val valid = PathHideInputs.validPath(path) && !duplicate
    PathHideFormDialogCoui(
        visible = visible,
        title = stringResource(
            if (original == null) R.string.path_hide_add_title else R.string.path_hide_edit_title,
        ),
        valid = valid,
        onSave = { onSave(path) },
        onDismiss = onDismiss,
    ) {
        UnderlinedTextField(
            value = path,
            onValueChange = { path = it },
            modifier = Modifier.fillMaxWidth(),
            title = stringResource(R.string.path_hide_path_label),
            placeholder = stringResource(R.string.path_hide_path_placeholder),
            clearable = false,
            minLines = 1,
            maxLines = 1,
        )
        when {
            duplicate -> Text(
                stringResource(R.string.path_hide_path_exists),
                modifier = Modifier.padding(horizontal = 16.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            invalid -> Text(
                stringResource(R.string.path_hide_path_invalid),
                modifier = Modifier.padding(horizontal = 16.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            else -> Text(
                stringResource(R.string.path_hide_scope_note, stringResource(R.string.profile_umount_modules)),
                modifier = Modifier.padding(horizontal = 16.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun BatchPathDialogCoui(
    visible: Boolean,
    existing: List<String>,
    onDismiss: () -> Unit,
    onAdd: (List<String>) -> Unit,
) {
    var text by remember { mutableStateOf("") }
    LaunchedEffect(visible) {
        if (visible) text = ""
    }
    val parsed = remember(text) { runCatching { PathHideInputs.batchPaths(text) } }
    val merged = remember(parsed, existing) { parsed.mapCatching { PathHideInputs.addPaths(existing, it) } }
    val valid = parsed.isSuccess && merged.isSuccess
    val error = merged.exceptionOrNull().takeUnless { text.isBlank() }?.let {
        stringResource((it as? PathHideInputError)?.messageRes ?: R.string.path_hide_invalid_path)
    }
    PathHideFormDialogCoui(
        visible = visible,
        title = stringResource(R.string.path_hide_batch_title),
        valid = valid,
        onSave = { onAdd(parsed.getOrThrow()) },
        onDismiss = onDismiss,
    ) {
        UnderlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth(),
            title = stringResource(R.string.path_hide_batch_label),
            placeholder = "/data/local/tmp/example\n/system/example",
            clearable = false,
            minLines = 5,
        )
        when {
            error != null -> Text(
                stringResource(R.string.path_hide_batch_invalid, error),
                modifier = Modifier.padding(horizontal = 16.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            parsed.isSuccess -> Text(
                stringResource(R.string.path_hide_batch_count, parsed.getOrThrow().size),
                modifier = Modifier.padding(horizontal = 16.dp),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Text(
            stringResource(R.string.path_hide_batch_hint),
            modifier = Modifier.padding(horizontal = 16.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
