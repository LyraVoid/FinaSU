package me.weishu.kernelsu.data.pathhide

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import me.weishu.kernelsu.R
import me.weishu.kernelsu.ksuApp
import me.weishu.kernelsu.ui.util.RootShell
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

const val PATH_HIDE_MAX_PATHS = 256
private const val PATH_HIDE_MAX_PATH_BYTES = 1024

private fun JSONObject.nullableString(key: String): String? =
    if (!has(key) || isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }

data class PathHideError(
    val path: String,
    val message: String,
)

data class PathHideSaved(
    val enabled: Boolean = false,
    val paths: List<String> = emptyList(),
)

data class PathHideKernel(
    val enabled: Boolean = false,
    val ruleCount: Int = 0,
    val maxRules: Int = 0,
)

data class PathHideStatus(
    val supported: Boolean = false,
    val susfsBlocked: Boolean = false,
    val compatSupported: Boolean = false,
    val configured: Boolean = false,
    val state: String = "unavailable",
    val pendingReboot: Boolean = false,
    val saved: PathHideSaved = PathHideSaved(),
    val kernel: PathHideKernel = PathHideKernel(),
    val errors: List<PathHideError> = emptyList(),
    val configError: String? = null,
    val kernelError: String? = null,
) {
    val isApplied: Boolean get() = state == "applied"
    val isFailed: Boolean get() = state == "failed"
    val isUnavailable: Boolean get() = state == "unavailable"

    companion object {
        fun parse(text: String): PathHideStatus {
            val json = JSONObject(text)
            val saved = json.optJSONObject("saved")
            val kernel = json.optJSONObject("kernel")
            val pathArray = saved?.optJSONArray("paths") ?: JSONArray()
            val errorArray = json.optJSONArray("errors") ?: JSONArray()
            return PathHideStatus(
                supported = json.optBoolean("supported"),
                susfsBlocked = json.optBoolean("susfs_blocked"),
                compatSupported = json.optBoolean("compat_supported"),
                configured = json.optBoolean("configured"),
                state = json.nullableString("state") ?: "unavailable",
                pendingReboot = json.optBoolean("pending_reboot"),
                saved = PathHideSaved(
                    enabled = saved?.optBoolean("enabled") ?: false,
                    paths = List(pathArray.length()) { pathArray.getString(it) },
                ),
                kernel = PathHideKernel(
                    enabled = kernel?.optBoolean("enabled") ?: false,
                    ruleCount = kernel?.optInt("rule_count") ?: 0,
                    maxRules = kernel?.optInt("max_rules") ?: 0,
                ),
                errors = List(errorArray.length()) { index ->
                    val error = errorArray.getJSONObject(index)
                    PathHideError(
                        path = error.nullableString("path") ?: "",
                        message = error.nullableString("message") ?: "",
                    )
                },
                configError = json.nullableString("config_error"),
                kernelError = json.nullableString("kernel_error"),
            )
        }
    }
}

class PathHideInputError(val messageRes: Int) : IllegalArgumentException()

object PathHideInputs {
    fun validPath(value: String): Boolean {
        if (value.isEmpty() || !value.startsWith("/") || value == "/" || value.endsWith("/")) {
            return false
        }
        if (value.contains('\u0000') || value.toByteArray(Charsets.UTF_8).size >= PATH_HIDE_MAX_PATH_BYTES) {
            return false
        }
        val components = value.substring(1).split('/')
        return components.all { component ->
            component.isNotEmpty() && component != "." && component != ".." &&
                component.toByteArray(Charsets.UTF_8).size <= 255
        }
    }

    fun batchPaths(text: String): List<String> {
        val lines = text.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
        if (lines.isEmpty()) throw PathHideInputError(R.string.path_hide_enter_path)
        if (lines.size > PATH_HIDE_MAX_PATHS) throw PathHideInputError(R.string.path_hide_batch_hint)
        val seen = mutableSetOf<String>()
        lines.forEach { path ->
            if (!validPath(path)) throw PathHideInputError(R.string.path_hide_path_invalid)
            if (!seen.add(path)) throw PathHideInputError(R.string.path_hide_path_exists)
        }
        return lines
    }

    fun addPaths(existing: List<String>, additions: List<String>): List<String> {
        if (existing.size + additions.size > PATH_HIDE_MAX_PATHS) {
            throw PathHideInputError(R.string.path_hide_batch_hint)
        }
        val merged = existing.toMutableSet()
        additions.forEach { path ->
            if (!validPath(path)) throw PathHideInputError(R.string.path_hide_path_invalid)
            if (!merged.add(path)) throw PathHideInputError(R.string.path_hide_path_exists)
        }
        return merged.sorted()
    }

    fun replacePath(existing: List<String>, original: String, replacement: String): List<String> {
        if (original !in existing) throw PathHideInputError(R.string.path_hide_operation_failed)
        if (!validPath(replacement)) throw PathHideInputError(R.string.path_hide_path_invalid)
        if (replacement != original && replacement in existing) {
            throw PathHideInputError(R.string.path_hide_path_exists)
        }
        return existing.map { if (it == original) replacement else it }.distinct().sorted()
    }

    fun removePath(existing: List<String>, path: String): List<String> {
        if (path !in existing) throw PathHideInputError(R.string.path_hide_operation_failed)
        return existing.filterNot { it == path }
    }
}

interface PathHideDataSource {
    suspend fun status(): PathHideStatus
    suspend fun setEnabled(enabled: Boolean)
    suspend fun addPaths(paths: List<String>)
    suspend fun replacePath(original: String, replacement: String)
    suspend fun removePath(path: String)
    suspend fun apply()
    suspend fun clear()
}

class PathHideRepository(
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : PathHideDataSource {
    private suspend fun command(action: String, input: String? = null): String =
        withContext(dispatcher) {
            require(action in setOf("status", "add", "remove", "replace", "enable", "disable", "apply", "clear"))
            require(input == null || input.toByteArray().size <= 2 * 1024 * 1024)
            val shell = try {
                withTimeout(15_000L) { RootShell.awaitRoot() }
            } catch (error: TimeoutCancellationException) {
                throw IllegalStateException(
                    "Root shell is unavailable; retry after authorization",
                    error,
                )
            }
            val path = ksuApp.applicationInfo.nativeLibraryDir + "/libksud.so"
            fun quote(value: String) = "'" + value.replace("'", "'\\''") + "'"
            val output = mutableListOf<String>()
            val errors = mutableListOf<String>()
            val invocation = "${quote(path)} path-hide $action"
            val job = shell.newJob().add(
                if (input == null) invocation else "printf '%s' ${quote(input)} | $invocation",
            )
            val future = job.to(output, errors).enqueue()
            val result = try {
                future.get(20, TimeUnit.SECONDS)
            } finally {
                if (!future.isDone) future.cancel(false)
            }
            check(result.isSuccess) {
                errors.joinToString("\n").ifEmpty {
                    "Path hiding command failed (${result.code})"
                }
            }
            output.joinToString("\n")
        }

    override suspend fun status(): PathHideStatus = PathHideStatus.parse(command("status"))

    override suspend fun setEnabled(enabled: Boolean) {
        command(if (enabled) "enable" else "disable")
    }

    override suspend fun addPaths(paths: List<String>) {
        if (paths.isEmpty()) throw PathHideInputError(R.string.path_hide_enter_path)
        PathHideInputs.addPaths(emptyList(), paths)
        val array = JSONArray()
        paths.forEach { array.put(it) }
        command("add", JSONObject().put("paths", array).toString())
    }

    override suspend fun replacePath(original: String, replacement: String) {
        if (!PathHideInputs.validPath(original) || !PathHideInputs.validPath(replacement)) {
            throw PathHideInputError(R.string.path_hide_path_invalid)
        }
        command(
            "replace",
            JSONObject()
                .put("old", original)
                .put("new", replacement)
                .toString(),
        )
    }

    override suspend fun removePath(path: String) {
        if (!PathHideInputs.validPath(path)) throw PathHideInputError(R.string.path_hide_path_invalid)
        command("remove", JSONObject().put("path", path).toString())
    }

    override suspend fun apply() {
        command("apply")
    }

    override suspend fun clear() {
        command("clear")
    }
}
