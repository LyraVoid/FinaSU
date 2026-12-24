package me.weishu.kernelsu.ui.screen.pathhide

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.FolderOff
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import me.weishu.kernelsu.R
import me.weishu.kernelsu.data.model.UiSkin
import me.weishu.kernelsu.data.pathhide.PATH_HIDE_MAX_PATHS
import me.weishu.kernelsu.data.pathhide.PathHideInputs
import me.weishu.kernelsu.data.pathhide.PathHideInputError
import me.weishu.kernelsu.data.pathhide.PathHideStatus
import me.weishu.kernelsu.ui.LocalUiSkin
import me.weishu.kernelsu.ui.component.material.ExpressiveScaffold
import me.weishu.kernelsu.ui.component.material.FolkAlertDialog
import me.weishu.kernelsu.ui.component.material.SegmentedColumn
import me.weishu.kernelsu.ui.component.material.SegmentedListItem
import me.weishu.kernelsu.ui.component.material.SegmentedSwitchItem
import me.weishu.kernelsu.ui.component.material.SnackBarHost
import me.weishu.kernelsu.ui.component.material.TopBarBackButton
import me.weishu.kernelsu.ui.component.material.expressiveTopAppBarColors
import me.weishu.kernelsu.ui.navigation3.LocalNavigator
import me.weishu.kernelsu.ui.viewmodel.PathHideUiState
import me.weishu.kernelsu.ui.viewmodel.PathHideViewModel

@Composable
fun PathHideScreen() {
    val viewModel = viewModel<PathHideViewModel>()
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose { }
    }

    if (LocalUiSkin.current == UiSkin.COUI) {
        PathHideCoui(state = state, viewModel = viewModel)
        return
    }

    PathHideMaterial(state = state, viewModel = viewModel)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PathHideMaterial(state: PathHideUiState, viewModel: PathHideViewModel) {
    val navigator = LocalNavigator.current
    val snackbar = remember { SnackbarHostState() }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    var showAdd by rememberSaveable { mutableStateOf(false) }
    var showBatch by rememberSaveable { mutableStateOf(false) }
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

    if (showAdd) {
        PathDialog(
            original = null,
            existing = status.saved.paths,
            onDismiss = { showAdd = false },
            onSave = {
                showAdd = false
                viewModel.addPaths(listOf(it))
            },
        )
    }
    editingPath?.let { original ->
        PathDialog(
            original = original,
            existing = status.saved.paths,
            onDismiss = { editingPath = null },
            onSave = {
                editingPath = null
                viewModel.replacePath(original, it)
            },
        )
    }
    if (showBatch) {
        BatchPathDialog(
            existing = status.saved.paths,
            onDismiss = { showBatch = false },
            onAdd = {
                showBatch = false
                viewModel.addPaths(it)
            },
        )
    }
    deletingPath?.let { path ->
        FolkAlertDialog(
            title = stringResource(R.string.path_hide_remove_title),
            onDismissRequest = { deletingPath = null },
            confirmText = stringResource(R.string.path_hide_remove),
            onConfirm = {
                deletingPath = null
                viewModel.removePath(path)
            },
            confirmEnabled = canEdit,
            dismissText = stringResource(android.R.string.cancel),
            destructive = true,
            content = {
                SelectionContainer {
                    Text(path, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
                }
                Text(stringResource(R.string.path_hide_remove_confirm))
            },
        )
    }
    if (confirmClear) {
        FolkAlertDialog(
            title = stringResource(R.string.path_hide_clear),
            onDismissRequest = { confirmClear = false },
            message = stringResource(R.string.path_hide_clear_confirm),
            confirmText = stringResource(R.string.path_hide_clear),
            onConfirm = {
                confirmClear = false
                viewModel.clear()
            },
            destructive = true,
            dismissText = stringResource(android.R.string.cancel),
        )
    }

    ExpressiveScaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(stringResource(R.string.path_hide_title)) },
                navigationIcon = { TopBarBackButton(onClick = { navigator.pop() }) },
                actions = {
                    TextButton(onClick = viewModel::refresh, enabled = !state.busy) {
                        Icon(Icons.Filled.Refresh, contentDescription = null)
                    }
                },
                colors = expressiveTopAppBarColors(),
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = { SnackBarHost(hostState = snackbar) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(scrollBehavior.nestedScrollConnection)
                .padding(innerPadding)
                .wrapContentWidth(Alignment.CenterHorizontally)
                .widthIn(max = 720.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            if (state.loading && !state.hasLoaded) {
                Text(
                    text = stringResource(R.string.path_hide_loading),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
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
                Spacer(Modifier.height(8.dp))
                Text(
                    text = lines.joinToString("\n"),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp),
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
                        onClick = { showAdd = true },
                    )
                }
                item {
                    SegmentedListItem(
                        headlineContent = { Text(stringResource(R.string.path_hide_batch_add)) },
                        supportingContent = { Text(stringResource(R.string.path_hide_batch_add_summary)) },
                        leadingContent = { Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, null) },
                        enabled = canEdit,
                        onClick = { showBatch = true },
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
                                    TextButton(
                                        enabled = canEdit,
                                        onClick = { deletingPath = path },
                                    ) {
                                        Text(stringResource(R.string.path_hide_remove))
                                    }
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
internal fun pathHideStateLabel(state: String): String = stringResource(
    when (state) {
        "applied" -> R.string.path_hide_state_applied
        "blocked" -> R.string.path_hide_state_blocked
        "failed" -> R.string.path_hide_state_failed
        "unavailable" -> R.string.path_hide_state_unavailable
        else -> R.string.path_hide_state_saved
    },
)

@Composable
internal fun enableSummary(status: PathHideStatus): String {
    val stateLabel = pathHideStateLabel(status.state)
    val kernelText = when {
        status.susfsBlocked -> stringResource(R.string.path_hide_susfs_blocked)
        !status.supported -> stringResource(R.string.path_hide_unavailable_summary)
        status.pendingReboot -> stringResource(R.string.path_hide_summary_pending)
        !status.saved.enabled -> stringResource(R.string.path_hide_summary_disabled)
        status.kernel.enabled -> stringResource(
            R.string.path_hide_summary_kernel,
            status.kernel.ruleCount,
            status.kernel.maxRules,
        )
        else -> stringResource(R.string.path_hide_summary_kernel_disabled)
    }
    return stringResource(R.string.path_hide_state_summary, stateLabel, kernelText)
}

@Composable
internal fun kernelStateSummary(status: PathHideStatus): String = when {
    !status.supported -> stringResource(R.string.path_hide_unavailable_summary)
    status.kernel.enabled -> stringResource(
        R.string.path_hide_kernel_state_value,
        status.kernel.ruleCount,
        status.kernel.maxRules,
    )
    else -> stringResource(R.string.path_hide_kernel_disabled)
}

@Composable
internal fun errorLines(status: PathHideStatus): List<String> = buildList {
    status.configError?.let { add(stringResource(R.string.path_hide_error_global, it)) }
    status.kernelError?.let { add(stringResource(R.string.path_hide_error_global, it)) }
    status.errors.forEach { error ->
        add(
            if (error.path.isEmpty()) {
                stringResource(R.string.path_hide_error_global, error.message)
            } else {
                stringResource(R.string.path_hide_error_item, error.path, error.message)
            },
        )
    }
}

@Composable
private fun PathDialog(
    original: String?,
    existing: List<String>,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var path by remember(original) { mutableStateOf(original.orEmpty()) }
    val invalid = path.isNotEmpty() && !PathHideInputs.validPath(path)
    val duplicate = path != original && path in existing
    val valid = PathHideInputs.validPath(path) && !duplicate
    FolkAlertDialog(
        title = stringResource(
            if (original == null) R.string.path_hide_add_title else R.string.path_hide_edit_title,
        ),
        onDismissRequest = onDismiss,
        confirmText = stringResource(R.string.path_hide_save),
        onConfirm = { onSave(path) },
        confirmEnabled = valid,
        dismissText = stringResource(android.R.string.cancel),
        content = {
            OutlinedTextField(
                value = path,
                onValueChange = { path = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(stringResource(R.string.path_hide_path_label)) },
                placeholder = { Text(stringResource(R.string.path_hide_path_placeholder)) },
                isError = invalid || duplicate,
            )
            when {
                duplicate -> Text(
                    stringResource(R.string.path_hide_path_exists),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
                invalid -> Text(
                    stringResource(R.string.path_hide_path_invalid),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
                else -> Text(
                    stringResource(R.string.path_hide_scope_note, stringResource(R.string.profile_umount_modules)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    )
}

@Composable
private fun BatchPathDialog(
    existing: List<String>,
    onDismiss: () -> Unit,
    onAdd: (List<String>) -> Unit,
) {
    var text by remember { mutableStateOf("") }
    val parsed = remember(text) { runCatching { PathHideInputs.batchPaths(text) } }
    val merged = remember(parsed, existing) { parsed.mapCatching { PathHideInputs.addPaths(existing, it) } }
    val valid = parsed.isSuccess && merged.isSuccess
    val error = merged.exceptionOrNull().takeUnless { text.isBlank() }?.let {
        stringResource((it as? PathHideInputError)?.messageRes ?: R.string.path_hide_invalid_path)
    }
    FolkAlertDialog(
        title = stringResource(R.string.path_hide_batch_title),
        onDismissRequest = onDismiss,
        confirmText = stringResource(R.string.path_hide_save),
        onConfirm = { onAdd(parsed.getOrThrow()) },
        confirmEnabled = valid,
        dismissText = stringResource(android.R.string.cancel),
        content = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth(),
                minLines = 5,
                label = { Text(stringResource(R.string.path_hide_batch_label)) },
                placeholder = { Text("/data/local/tmp/example\n/system/example") },
                isError = error != null,
            )
            when {
                error != null -> Text(
                    stringResource(R.string.path_hide_batch_invalid, error),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
                parsed.isSuccess -> Text(
                    stringResource(R.string.path_hide_batch_count, parsed.getOrThrow().size),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(
                stringResource(R.string.path_hide_batch_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
    )
}
