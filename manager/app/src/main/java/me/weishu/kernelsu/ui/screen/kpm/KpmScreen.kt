package me.weishu.kernelsu.ui.screen.kpm

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import me.weishu.kernelsu.R
import me.weishu.kernelsu.ui.component.material.ExpressiveScaffold
import me.weishu.kernelsu.ui.component.material.SnackBarHost
import me.weishu.kernelsu.ui.component.material.TopBarBackButton
import me.weishu.kernelsu.ui.component.material.expressiveTopAppBarColors
import me.weishu.kernelsu.ui.navigation3.LocalNavigator
import me.weishu.kernelsu.ui.util.execKsudResult
import org.json.JSONObject
import java.io.File

/** Where `ksud kpm` keeps modules; the same path the KPatch-Next module used. */
private const val KPM_DIR = "/data/adb/kp-next/kpm"

internal data class KpmStatus(
    val patched: Boolean = false,
    val loaded: Int = 0,
    val stored: List<String> = emptyList(),
)

internal fun parseKpmStatus(output: String): KpmStatus? {
    val json = runCatching { JSONObject(output.trim()) }.getOrNull() ?: return null
    val stored = buildList {
        val array = json.optJSONArray("stored") ?: return@buildList
        for (index in 0 until array.length()) {
            array.optString(index).takeIf { it.isNotBlank() }?.let(::add)
        }
    }
    return KpmStatus(
        patched = json.optBoolean("patched", false),
        loaded = json.optInt("loaded", 0),
        stored = stored,
    )
}

private fun moduleName(path: String): String = path.substringAfterLast('/')

private fun loadCommand(name: String): String = "kpm load '$KPM_DIR/${moduleName(name)}'"

private fun unloadCommand(name: String): String = "kpm unload '${moduleName(name).removeSuffix(".kpm")}'"

private fun removeCommand(name: String): String = "kpm remove '${moduleName(name).removeSuffix(".kpm")}'"

private fun displayName(context: Context, uri: Uri): String? =
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KpmScreen() {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())

    var status by remember { mutableStateOf<KpmStatus?>(null) }
    var busy by remember { mutableStateOf(false) }
    var pendingRemoval by rememberSaveable { mutableStateOf<String?>(null) }

    // showSnackbar suspends until the bar is dismissed, so never await it from a
    // command coroutine: the next action would block until the toast expires.
    fun notify(message: String) {
        scope.launch { snackbar.showSnackbar(message) }
    }

    suspend fun run(command: String): Pair<Boolean, String> {
        val result = execKsudResult(command)
        val text = (result.out + result.err).joinToString("\n").trim()
        return result.isSuccess to text
    }

    suspend fun refresh() {
        val (ok, text) = run("kpm status")
        val parsed = if (ok) parseKpmStatus(text) else null
        if (parsed != null) {
            status = parsed
        } else if (text.isNotEmpty()) {
            notify(text)
        }
    }

    suspend fun act(command: String, successMessage: String) {
        busy = true
        val (ok, text) = run(command)
        busy = false
        notify(if (ok) successMessage else text.ifEmpty { context.getString(R.string.kpm_failed) })
        refresh()
    }

    LaunchedEffect(Unit) { refresh() }
    LifecycleResumeEffect(Unit) {
        scope.launch { refresh() }
        onPauseOrDispose { }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val name = displayName(context, uri)?.substringAfterLast('/')
                ?.replace(Regex("[^A-Za-z0-9._-]"), "_")
                ?.takeIf { it.endsWith(".kpm", ignoreCase = true) }
            if (name == null) {
                notify(context.getString(R.string.kpm_not_kpm))
                return@launch
            }
            val target = File(File(context.cacheDir, "kpm"), name)
            target.parentFile?.mkdirs()
            val copied = runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                }
            }.isSuccess
            if (!copied) {
                notify(context.getString(R.string.kpm_copy_failed))
                return@launch
            }
            busy = true
            val (ok, text) = run("kpm install '${target.absolutePath}'")
            busy = false
            target.delete()
            notify(
                if (ok) context.getString(R.string.kpm_installed, name) else text.ifEmpty {
                    context.getString(R.string.kpm_failed)
                },
            )
            refresh()
        }
    }

    pendingRemoval?.let { name ->
        AlertDialog(
            onDismissRequest = { pendingRemoval = null },
            title = { Text(stringResource(R.string.kpm_remove_title, moduleName(name))) },
            text = { Text(stringResource(R.string.kpm_remove_message)) },
            confirmButton = {
                TextButton(onClick = {
                    pendingRemoval = null
                    scope.launch { act(removeCommand(name), context.getString(R.string.kpm_removed, moduleName(name))) }
                }) { Text(stringResource(R.string.kpm_remove)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemoval = null }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }

    ExpressiveScaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(stringResource(R.string.kpm_title)) },
                navigationIcon = { TopBarBackButton(onClick = { navigator.pop() }) },
                actions = {
                    IconButton(enabled = !busy, onClick = { scope.launch { refresh() } }) {
                        Icon(Icons.Filled.Refresh, stringResource(R.string.kpm_refresh))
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
                .widthIn(max = 720.dp)
                .padding(horizontal = 16.dp),
        ) {
            if (busy) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp))
                    Text(stringResource(R.string.kpm_working), style = MaterialTheme.typography.bodyMedium)
                }
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    val current = status
                    Card(colors = CardDefaults.cardColors(
                        containerColor = if (current?.patched == true) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.errorContainer
                        },
                    )) {
                        Column(Modifier.fillMaxWidth().padding(16.dp)) {
                            Text(
                                text = stringResource(
                                    if (current?.patched == true) R.string.kpm_patched else R.string.kpm_not_patched,
                                ),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = if (current?.patched == true) {
                                    stringResource(R.string.kpm_loaded_count, current.loaded)
                                } else {
                                    stringResource(R.string.kpm_not_patched_hint)
                                },
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
                item {
                    FilledTonalButton(
                        onClick = { picker.launch(arrayOf("*/*")) },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
                        Spacer(Modifier.size(8.dp))
                        Text(stringResource(R.string.kpm_install))
                    }
                }
                item {
                    Text(
                        text = stringResource(R.string.kpm_stored_title),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                val stored = status?.stored.orEmpty()
                if (stored.isEmpty()) {
                    item {
                        Text(
                            text = stringResource(R.string.kpm_empty),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                items(stored) { name ->
                    Card {
                        ListItem(
                            headlineContent = {
                                Text(moduleName(name), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            },
                            supportingContent = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            trailingContent = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        enabled = !busy && status?.patched == true,
                                        onClick = {
                                            scope.launch {
                                                act(loadCommand(name), context.getString(R.string.kpm_loaded_one, moduleName(name)))
                                            }
                                        },
                                    ) {
                                        Icon(Icons.Filled.PlayArrow, stringResource(R.string.kpm_load))
                                    }
                                    IconButton(
                                        enabled = !busy && status?.patched == true,
                                        onClick = {
                                            scope.launch {
                                                act(unloadCommand(name), context.getString(R.string.kpm_unloaded, moduleName(name)))
                                            }
                                        },
                                    ) {
                                        Icon(Icons.Filled.Stop, stringResource(R.string.kpm_unload))
                                    }
                                    IconButton(enabled = !busy, onClick = { pendingRemoval = name }) {
                                        Icon(Icons.Filled.Delete, stringResource(R.string.kpm_remove))
                                    }
                                }
                            },
                        )
                    }
                }
                item {
                    Text(
                        text = stringResource(R.string.kpm_autoload_hint),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        }
    }
}
