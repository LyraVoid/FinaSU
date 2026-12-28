package me.weishu.kernelsu.ui.screen.install

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import me.weishu.kernelsu.R
import me.weishu.kernelsu.ui.util.BootConfigFeature
import me.weishu.kernelsu.ui.util.BootConfigOptions
import me.weishu.kernelsu.ui.util.LkmSelection

internal enum class InstallMode {
    Lkm,
    AnyKernel,
}

@Immutable
internal data class InstallUiState(
    val installMode: InstallMode,
    val installMethod: InstallMethod?,
    val anyKernelAvailable: Boolean,
    val lkmSelection: LkmSelection,
    val partitionSelectionIndex: Int,
    val displayPartitions: List<String>,
    val remotePartitionSelectionIndex: Int,
    val remoteDisplayPartitions: List<String>,
    val currentKmi: String,
    val slotSuffix: String,
    val installMethodOptions: List<InstallMethod>,
    val canSelectPartition: Boolean,
    val advancedOptionsShown: Boolean,
    val blockModulesEnabled: Boolean,
    val blockModules: String,
    val blockModulesDraft: String,
    val blockModulesDialogShown: Boolean,
    val blockModulesDialogInvalid: Boolean,
    val canSetNoInstall: Boolean,
    val bootConfig: BootConfigOptions,
    val forceFeaturesShown: Boolean,
    val selectedForceFeature: BootConfigFeature?,
    val allowShell: Boolean,
    val enableAdb: Boolean,
    val forceBackup: Boolean,
    val canForceBackup: Boolean,
    val backupBeforeFlash: Boolean,
    val anyKernelFileName: String?,
    val anyKernelSizeLabel: String?,
    val anyKernelSlotOptions: List<String>,
    val anyKernelSlotIndex: Int,
    val showAnyKernelSlotSelector: Boolean,
)

@Immutable
internal data class InstallScreenActions(
    val onBack: () -> Unit,
    val onSelectMode: (InstallMode) -> Unit,
    val onSelectMethod: (InstallMethod) -> Unit,
    val onDownloadFile: () -> Unit,
    val onSelectBootImage: () -> Unit,
    val onSelectAnyKernel: () -> Unit,
    val onSelectAnyKernelSlot: (Int) -> Unit,
    val onUploadLkm: () -> Unit,
    val onClearLkm: () -> Unit,
    val onSelectPartition: (Int) -> Unit,
    val onNext: () -> Unit,
    val onAdvancedOptionsClicked: () -> Unit,
    val onSelectBlockModulesEnabled: (Boolean) -> Unit,
    val onEditBlockModules: () -> Unit,
    val onChangeBlockModulesDraft: (String) -> Unit,
    val onConfirmBlockModules: () -> Unit,
    val onDismissBlockModulesDialog: () -> Unit,
    val onSelectNoInstall: (Boolean) -> Unit,
    val onSelectNoPreinit: (Boolean) -> Unit,
    val onSelectNoCustomRc: (Boolean) -> Unit,
    val onShowForceFeatures: () -> Unit,
    val onDismissForceFeatures: () -> Unit,
    val onSelectForceFeature: (BootConfigFeature?) -> Unit,
    val onSetForceFeature: (BootConfigFeature, Int?) -> Unit,
    val onSelectAllowShell: (Boolean) -> Unit,
    val onSelectEnableAdb: (Boolean) -> Unit,
    val onSelectForceBackup: (Boolean) -> Unit,
    val onSelectBackupBeforeFlash: (Boolean) -> Unit,
)

internal enum class ForceFeatureValue(val configValue: Int?, @StringRes val label: Int) {
    Unlocked(null, R.string.install_feature_unlocked),
    ForceOn(1, R.string.install_feature_force_on),
    ForceOff(0, R.string.install_feature_force_off),
}

internal fun BootConfigOptions.forceValue(feature: BootConfigFeature): ForceFeatureValue = when {
    "${feature.cliName}=1" in forcedFeatures -> ForceFeatureValue.ForceOn
    "${feature.cliName}=0" in forcedFeatures -> ForceFeatureValue.ForceOff
    else -> ForceFeatureValue.Unlocked
}

internal val BootConfigFeature.label: Int
    @StringRes get() = when (this) {
        BootConfigFeature.SuCompat -> R.string.settings_sucompat
        BootConfigFeature.KernelUmount -> R.string.settings_kernel_umount
        BootConfigFeature.Sulog -> R.string.settings_sulog
        BootConfigFeature.AdbRoot -> R.string.settings_adb_root
        BootConfigFeature.SelinuxHide -> R.string.settings_selinux_hide
        BootConfigFeature.AvcSpoof -> R.string.settings_avc_spoof
        BootConfigFeature.ShellSuAdbOnly -> R.string.settings_shell_su_adb_only
        BootConfigFeature.UtsView -> R.string.settings_uts_view
        BootConfigFeature.MountViewFilter -> R.string.settings_mount_view_filter
    }
