package me.weishu.kernelsu.ui.screen

import android.content.pm.ApplicationInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.weishu.kernelsu.data.model.AppInfo
import me.weishu.kernelsu.data.susfs.SusfsInputs
import me.weishu.kernelsu.ui.util.RootShell
import me.weishu.kernelsu.ui.viewmodel.SuperUserViewModel
import org.json.JSONObject

internal data class SusfsAppPaths(val apps: List<AppInfo>, val cgroups: Map<Int, String>) {
    fun rules(selected: Set<String>, config: JSONObject?): List<JSONObject> {
        val saved = config?.optJSONArray("rules")
        val paths = (0 until (saved?.length() ?: 0)).mapNotNull { index ->
            saved?.optJSONObject(index)?.takeIf { it.optString("kind") == "path" }?.optString("path")
        }.toSet()
        return apps.filter { it.packageName in selected }.flatMap { app ->
            SusfsInputs.appPathRules(app.packageName, cgroups[app.uid]?.takeUnless { it in paths })
        }.distinctBy { it.getString("path") }
    }
}

internal suspend fun susfsAppPathApps(existing: Set<String>): SusfsAppPaths {
    val loader = SuperUserViewModel()
    loader.fetchAppList()
    loader.uiState.value.error?.let { throw it }
    return withContext(Dispatchers.IO) {
        val output = mutableListOf<String>()
        val shell = RootShell.awaitRoot()
        val result = shell.newJob()
            .add("find /data/media/0/Android/data -mindepth 1 -maxdepth 1 -type d")
            .to(output)
            .exec()
        check(result.isSuccess) { "Unable to read app data directories" }
        val installed = output.map { it.trim().trimEnd('/').substringAfterLast('/') }
            .filter(String::isNotEmpty)
            .toSet()
        val apps = SuperUserViewModel.apps.asSequence()
            .filter { !it.special && it.packageInfo.applicationInfo != null }
            .filter { ((it.packageInfo.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_SYSTEM) == 0 }
            .filter { it.packageName in installed && it.packageName !in existing }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
            .toList()
        val uids = apps.map { it.uid }.filter { it >= 0 }.toSet()
        val cgroups = if (uids.isEmpty()) emptyMap() else try {
            val roots = listOf("", "apps/", "system/", "freezer/", "memory/", "cpuset/", "cpu/")
            val command = "for uid in ${uids.joinToString(" ")}; do for path in " +
                roots.joinToString(" ") { "/sys/fs/cgroup/${it}uid_\$uid" } +
                "; do if [ -d \"\$path\" ]; then printf '%s %s\\n' \"\$uid\" \"\$path\"; break; fi; done; done"
            val found = mutableListOf<String>()
            if (shell.newJob().add(command).to(found).exec().isSuccess) {
                found.mapNotNull { line ->
                    val uid = line.substringBefore(' ').toIntOrNull() ?: return@mapNotNull null
                    val path = line.substringAfter(' ')
                    if (uid in uids && roots.any { path == "/sys/fs/cgroup/${it}uid_$uid" }) uid to path else null
                }.toMap()
            } else emptyMap()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyMap()
        }
        SusfsAppPaths(apps, cgroups)
    }
}
