package me.weishu.kernelsu.ui.util

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

internal enum class BootConfigFeature(val cliName: String) {
    SuCompat("su_compat"),
    KernelUmount("kernel_umount"),
    Sulog("sulog"),
    AdbRoot("adb_root"),
    SelinuxHide("selinux_hide"),
    AvcSpoof("avc_spoof"),
    ShellSuAdbOnly("shell_su_adb_only"),
    UtsView("uts_view"),
    MountViewFilter("mount_view_filter"),
}

private val bootConfigFeatureNames = BootConfigFeature.entries.mapTo(hashSetOf()) { it.cliName }
private val blockModuleSeparators = Regex("[,\\s]+")
private val blockModuleName = Regex("[A-Za-z0-9_]{1,64}")

@Parcelize
data class BootConfigOptions(
    val noInstall: Boolean = false,
    val noPreinit: Boolean = false,
    val noCustomRc: Boolean = false,
    val forcedFeatures: List<String> = emptyList(),
) : Parcelable {
    fun commandOptions(): String? = buildString {
        if (noInstall) append(" --no-install")
        if (noPreinit) append(" --no-preinit")
        if (noCustomRc) append(" --no-custom-rc")
        val seen = hashSetOf<String>()
        for (entry in forcedFeatures) {
            val name = entry.substringBefore('=')
            val value = entry.substringAfter('=', "")
            if (name !in bootConfigFeatureNames || (value != "0" && value != "1") || !seen.add(name)) {
                return null
            }
            append(" --force-feature ").append(entry)
        }
    }
}

internal fun normalizeBlockModules(input: String): String? {
    val names = input.split(blockModuleSeparators).filter(String::isNotEmpty).distinct()
    if (names.any { !blockModuleName.matches(it) }) return null
    // Validation restricts every name to ASCII, so the character count is also the byte count.
    return names.joinToString(",").takeIf { it.length <= 255 }
}

internal fun bootPatchFlags(
    allowShell: Boolean,
    enableAdb: Boolean,
    forceBackup: Boolean,
    blockModules: String,
    bootConfig: BootConfigOptions,
): String? {
    val configFlags = bootConfig.commandOptions() ?: return null
    val normalizedModules = normalizeBlockModules(blockModules) ?: return null
    return buildString {
        append(configFlags)
        if (normalizedModules.isNotEmpty()) append(" --block-module ").append(normalizedModules)
        if (allowShell) append(" --allow-shell")
        if (enableAdb) append(" --enable-adbd")
        if (forceBackup && !bootConfig.noInstall) append(" --backup")
    }
}
