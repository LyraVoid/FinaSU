package me.weishu.kernelsu.ui.screen.appprofile

import androidx.compose.runtime.Immutable
import me.weishu.kernelsu.Natives
import me.weishu.kernelsu.data.model.SuiMode
import me.weishu.kernelsu.ui.screen.superuser.GroupedApps

@Immutable
data class AppProfileUiState(
    val uid: Int,
    val packageName: String,
    val profile: Natives.Profile,
    val appGroup: GroupedApps,
    val sharedUserId: String,
    val isDynamicManager: Boolean = false,
    val showDynamicManagerSwitch: Boolean = false,
    val dynamicManagerEnabled: Boolean = true,
    val compatSummary: String? = null,
    val rulesLoaded: Boolean = true,
    val suiAvailable: Boolean = false,
    val suiMode: SuiMode = SuiMode.DEFAULT,
    val suiRequestsShizuku: Boolean = false,
    val suiBusy: Boolean = false,
) {
    val isUidGroup get() = appGroup.apps.size > 1
}

@Immutable
data class AppProfileActions(
    val onBack: () -> Unit,
    val onLaunchApp: (String, Int) -> Unit,
    val onForceStopApp: (String, Int) -> Unit,
    val onRestartApp: (String, Int) -> Unit,
    val onViewTemplate: (String) -> Unit,
    val onManageTemplate: () -> Unit,
    val onProfileChange: (Natives.Profile) -> Unit,
    val onCompatClick: () -> Unit,
    val onDynamicManagerChange: (Boolean) -> Unit,
    val onSuiModeChange: (SuiMode) -> Unit,
)
