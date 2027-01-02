package me.weishu.kernelsu.ui.screen.appprofile

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.itos.coui.dialog.CouiSingleChoiceItem
import com.itos.coui.dialog.SingleChoiceDialog
import com.itos.coui.menu.CouiMenuItem
import com.itos.coui.segmentbutton.CouiSegmentedControlDefaults
import com.itos.coui.segmentbutton.SegmentedControl
import com.itos.coui.theme.CouiTheme
import me.weishu.kernelsu.Natives
import me.weishu.kernelsu.R
import me.weishu.kernelsu.data.model.SuiMode
import me.weishu.kernelsu.ui.component.AppIconImage
import me.weishu.kernelsu.ui.coui.CouiIconMapping
import me.weishu.kernelsu.ui.component.coui.ExpressiveScaffold
import me.weishu.kernelsu.ui.component.coui.ManagerLargeTopAppBar
import me.weishu.kernelsu.ui.component.coui.ManagerMoreIcon
import me.weishu.kernelsu.ui.component.coui.ManagerTopBarMenu
import me.weishu.kernelsu.ui.component.coui.ManagerTopBarScrollBehavior
import me.weishu.kernelsu.ui.component.coui.SegmentedColumn
import me.weishu.kernelsu.ui.component.coui.SegmentedListItem
import me.weishu.kernelsu.ui.component.coui.SegmentedSwitchItem
import me.weishu.kernelsu.ui.component.coui.TopBarBackButton
import me.weishu.kernelsu.ui.component.coui.managerVerticalScroll
import me.weishu.kernelsu.ui.component.coui.rememberManagerTopBarScrollBehavior
import me.weishu.kernelsu.ui.component.material.SnackBarHost
import me.weishu.kernelsu.ui.component.profile.AppProfileConfig
import me.weishu.kernelsu.ui.component.profile.RootProfileConfig
import me.weishu.kernelsu.ui.component.profile.TemplateConfig
import me.weishu.kernelsu.ui.component.statustag.StatusTag
import me.weishu.kernelsu.ui.screen.sui.SuiModeTagCoui
import me.weishu.kernelsu.ui.screen.sui.labelRes
import me.weishu.kernelsu.ui.util.ownerNameForUid
import me.weishu.kernelsu.ui.viewmodel.SuperUserViewModel

@Composable
fun AppProfileScreenCoui(
    state: AppProfileUiState,
    actions: AppProfileActions,
    snackBarHost: SnackbarHostState,
) {
    val scrollBehavior = rememberManagerTopBarScrollBehavior()

    ExpressiveScaffold(
        topBarScrollBehavior = scrollBehavior,
        topBar = {
            TopBar(
                onBack = actions.onBack,
                scrollBehavior = scrollBehavior,
                isUidGroup = state.isUidGroup,
                showActions = !state.appGroup.primary.isWebViewZygote,
                packageName = state.packageName,
                userId = state.uid / 100000,
                onLaunchApp = actions.onLaunchApp,
                onForceStopApp = actions.onForceStopApp,
                onRestartApp = actions.onRestartApp,
            )
        },
        snackbarHost = { SnackBarHost(hostState = snackBarHost, modifier = Modifier.safeDrawingPadding()) },
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    ) { paddingValues ->
        AppProfileInner(
            modifier = Modifier
                .fillMaxHeight()
                .imePadding()
                .nestedScroll(scrollBehavior.nestedScrollConnection)
                .managerVerticalScroll(rememberScrollState(), Modifier.padding(paddingValues)),
            packageName = if (state.isUidGroup) {
                ""
            } else {
                state.appGroup.primary.displayIdentifier
            },
            appLabel = if (state.isUidGroup) ownerNameForUid(state.appGroup.primary.uid) else state.appGroup.primary.label,
            appIcon = {
                AppIconImage(
                    packageInfo = state.appGroup.primary.packageInfo,
                    label = state.appGroup.primary.label,
                    modifier = Modifier
                        .padding(top = 4.dp)
                        .size(48.dp)
                )
            },
            appUid = state.uid,
            sharedUserId = if (state.isUidGroup) state.sharedUserId else "",
            appVersionName = if (state.isUidGroup) "" else (state.appGroup.primary.packageInfo.versionName ?: ""),
            appVersionCode = if (state.isUidGroup) 0L else state.appGroup.primary.packageInfo.longVersionCode,
            profile = state.profile,
            rulesLoaded = state.rulesLoaded,
            isUidGroup = state.isUidGroup,
            isSpecialApp = state.appGroup.primary.special,
            affectedApps = state.appGroup.apps,
            onViewTemplate = actions.onViewTemplate,
            onManageTemplate = actions.onManageTemplate,
            onProfileChange = actions.onProfileChange,
            isDynamicManager = state.isDynamicManager,
            showDynamicManagerSwitch = state.showDynamicManagerSwitch,
            dynamicManagerEnabled = state.dynamicManagerEnabled,
            compatSummary = state.compatSummary,
            onCompatClick = actions.onCompatClick,
            onDynamicManagerChange = actions.onDynamicManagerChange,
            suiAvailable = state.suiAvailable,
            suiMode = state.suiMode,
            suiRequestsShizuku = state.suiRequestsShizuku,
            suiBusy = state.suiBusy,
            onSuiModeChange = actions.onSuiModeChange,
        )
    }
}

@Composable
private fun AppProfileInner(
    modifier: Modifier = Modifier,
    packageName: String,
    appLabel: String,
    appIcon: @Composable (() -> Unit),
    appUid: Int,
    sharedUserId: String = "",
    appVersionName: String,
    appVersionCode: Long,
    profile: Natives.Profile,
    isUidGroup: Boolean = false,
    isSpecialApp: Boolean = false,
    affectedApps: List<SuperUserViewModel.AppInfo> = emptyList(),
    onViewTemplate: (id: String) -> Unit = {},
    onManageTemplate: () -> Unit = {},
    onProfileChange: (Natives.Profile) -> Unit,
    isDynamicManager: Boolean = false,
    showDynamicManagerSwitch: Boolean = false,
    dynamicManagerEnabled: Boolean = true,
    compatSummary: String? = null,
    onCompatClick: () -> Unit = {},
    onDynamicManagerChange: (Boolean) -> Unit = {},
    rulesLoaded: Boolean = true,
    suiAvailable: Boolean = false,
    suiMode: SuiMode = SuiMode.DEFAULT,
    suiRequestsShizuku: Boolean = false,
    suiBusy: Boolean = false,
    onSuiModeChange: (SuiMode) -> Unit = {},
) {
    val isRootGranted = !isSpecialApp && profile.allowSu
    val userId = appUid / 100000
    val appId = appUid % 100000

    val initialRootMode = if (profile.rootUseDefault) {
        Mode.Default
    } else if (profile.rootTemplate != null) {
        Mode.Template
    } else {
        Mode.Custom
    }
    var rootMode by rememberSaveable(profile) {
        mutableStateOf(initialRootMode)
    }
    val nonRootMode = if (profile.nonRootUseDefault) Mode.Default else Mode.Custom
    val mode = if (isRootGranted) rootMode else nonRootMode

    var selectedTab by rememberSaveable { mutableStateOf(ProfileTab.Superuser) }
    val tab = if (suiAvailable) selectedTab else ProfileTab.Superuser
    var showSuiDialog by rememberSaveable { mutableStateOf(false) }

    val headerItem: @Composable () -> Unit = {
        SegmentedListItem(
            headlineContent = { Text(appLabel) },
            supportingContent = {
                Column {
                    if (isSpecialApp) {
                        Text(packageName, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else if (!isUidGroup) {
                        Text("$appVersionName ($appVersionCode)", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(packageName, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        if (sharedUserId.isNotEmpty()) {
                            Text(text = sharedUserId, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(
                            text = stringResource(R.string.group_contains_apps, affectedApps.size),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            },
            leadingContent = appIcon,
            trailingContent = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (userId != 0) {
                        StatusTag(
                            label = "USER $userId",
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                            backgroundColor = MaterialTheme.colorScheme.tertiaryContainer
                        )
                        StatusTag(
                            label = "UID $appId",
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                            backgroundColor = MaterialTheme.colorScheme.tertiaryContainer
                        )
                    } else {
                        StatusTag(
                            label = "UID $appUid",
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                            backgroundColor = MaterialTheme.colorScheme.tertiaryContainer
                        )
                    }
                }
            }
        )
    }

    fun MutableList<@Composable () -> Unit>.addSuperuserRows() {
        if (!isSpecialApp) add {
            SegmentedSwitchItem(
                icon = CouiIconMapping.shieldUser,
                title = stringResource(id = R.string.superuser),
                checked = isRootGranted,
                onCheckedChange = { onProfileChange(profile.copy(allowSu = it)) },
            )
        }
        if (showDynamicManagerSwitch) add {
            SegmentedSwitchItem(
                icon = Icons.Filled.AdminPanelSettings,
                title = stringResource(id = R.string.set_as_dynamic_manager),
                summary = stringResource(id = R.string.set_as_dynamic_manager_summary),
                checked = isDynamicManager,
                enabled = dynamicManagerEnabled,
                onCheckedChange = onDynamicManagerChange,
            )
        }
        if (showDynamicManagerSwitch && isDynamicManager && compatSummary != null) add {
            SegmentedListItem(
                headlineContent = { Text(stringResource(R.string.dynamic_compat)) },
                supportingContent = { Text(compatSummary) },
                leadingContent = { Icon(Icons.Filled.Tune, null) },
                onClick = onCompatClick,
                enabled = dynamicManagerEnabled,
            )
        }
    }

    Column(modifier = modifier) {
        if (!suiAvailable) {
            SegmentedColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                content = buildList<@Composable () -> Unit> {
                    add(headerItem)
                    addSuperuserRows()
                    add {
                        SegmentedListItem(
                            headlineContent = { Text(stringResource(R.string.profile)) },
                            supportingContent = { Text(mode.text, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                            leadingContent = { Icon(Icons.Filled.AccountCircle, null) },
                        )
                    }
                }
            )
        } else {
            SegmentedColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                content = buildList<@Composable () -> Unit> {
                    add(headerItem)
                }
            )

            AppProfileTabSwitcher(
                selected = tab,
                onSelect = {
                    showSuiDialog = false
                    selectedTab = it
                },
            )

            SegmentedColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                content = buildList<@Composable () -> Unit> {
                    if (tab == ProfileTab.Superuser) {
                        addSuperuserRows()
                    } else {
                        add {
                            SegmentedListItem(
                                enabled = !suiBusy,
                                onClick = { showSuiDialog = true },
                                headlineContent = { Text(stringResource(R.string.sui_app_permission)) },
                                supportingContent = if (suiRequestsShizuku) {
                                    null
                                } else {
                                    { Text(stringResource(R.string.sui_app_not_requesting)) }
                                },
                                leadingContent = { Icon(Icons.Filled.WaterDrop, null) },
                                trailingContent = { SuiModeTagCoui(suiMode, suiMode.labelRes) },
                            )
                        }
                    }
                }
            )
        }

        Crossfade(targetState = isRootGranted, label = "") { current ->
            Column(
                modifier = Modifier.padding(bottom = 6.dp + 48.dp + 6.dp /* SnackBar height */)
            ) {
                if (current) {
                    ProfileBox(mode, true) {
                        if (it == Mode.Default || it == Mode.Custom) {
                            onProfileChange(
                                profile.copy(
                                    rootUseDefault = it == Mode.Default,
                                    rootTemplate = null
                                )
                            )
                        }
                        rootMode = it
                    }
                    AnimatedVisibility(
                        visible = mode == Mode.Template,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        TemplateConfig(
                            profile = profile,
                            onViewTemplate = onViewTemplate,
                            onManageTemplate = onManageTemplate,
                            onProfileChange = onProfileChange
                        )
                    }
                    AnimatedVisibility(
                        visible = mode == Mode.Custom,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        RootProfileConfig(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            fixedName = true,
                            enabled = mode == Mode.Custom && rulesLoaded,
                            profile = profile,
                            onProfileChange = onProfileChange
                        )
                    }
                } else {
                    ProfileBox(mode, false) {
                        onProfileChange(profile.copy(nonRootUseDefault = (it == Mode.Default)))
                    }
                    AnimatedVisibility(
                        visible = true,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        AppProfileConfig(
                            fixedName = true,
                            profile = profile,
                            enabled = mode == Mode.Custom,
                            onProfileChange = onProfileChange
                        )
                    }
                }
                if (isUidGroup) {
                    val appItems = affectedApps.map<SuperUserViewModel.AppInfo, @Composable () -> Unit> { app ->
                        {
                            SegmentedListItem(
                                headlineContent = { Text(app.label) },
                                supportingContent = { Text(app.displayIdentifier) },
                                leadingContent = {
                                    AppIconImage(
                                        packageInfo = app.packageInfo,
                                        label = app.label,
                                        modifier = Modifier.size(36.dp)
                                    )
                                }
                            )
                        }
                    }
                    SegmentedColumn(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        title = stringResource(R.string.app_profile_affects_following_apps),
                        content = appItems
                    )
                }
            }
        }
    }

    if (suiAvailable && tab == ProfileTab.Sui && showSuiDialog) {
        val modeLabels = SuiMode.entries.associateWith { stringResource(it.labelRes) }
        SingleChoiceDialog(
            visible = true,
            title = appLabel,
            items = SuiMode.entries.map { CouiSingleChoiceItem(it, modeLabels.getValue(it)) },
            selectedValue = suiMode,
            onItemSelected = {
                onSuiModeChange(it)
                showSuiDialog = false
            },
            onDismissRequest = { showSuiDialog = false },
            dark = CouiTheme.isDark,
        )
    }
}

@Composable
private fun AppProfileTabSwitcher(
    selected: ProfileTab,
    onSelect: (ProfileTab) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val scheme = CouiTheme.colorScheme
    val dark = CouiTheme.isDark
    val options = listOf(
        Triple(ProfileTab.Superuser, CouiIconMapping.shieldUser, stringResource(R.string.superuser)),
        Triple(ProfileTab.Sui, Icons.Filled.WaterDrop, stringResource(R.string.sui_title)),
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .height(CouiSegmentedControlDefaults.height)
            .clip(RoundedCornerShape(14.dp))
            .background(CouiSegmentedControlDefaults.containerColor(dark))
            .padding(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEach { (tab, icon, label) ->
            val isSelected = tab == selected
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(11.dp))
                    .background(
                        if (isSelected) scheme.accent else Color.Transparent
                    )
                    .selectable(
                        selected = isSelected,
                        role = Role.Tab,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.VirtualKey)
                            onSelect(tab)
                        },
                    ),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (isSelected) scheme.onAccent else scheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = label,
                    color = if (isSelected) scheme.onAccent else scheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun TopBar(
    onBack: () -> Unit,
    scrollBehavior: ManagerTopBarScrollBehavior? = null,
    isUidGroup: Boolean = false,
    showActions: Boolean = true,
    packageName: String = "",
    userId: Int = 0,
    onLaunchApp: (String, Int) -> Unit,
    onForceStopApp: (String, Int) -> Unit,
    onRestartApp: (String, Int) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    ManagerLargeTopAppBar(
        title = stringResource(R.string.profile),
        navigationIcon = {
            TopBarBackButton(onClick = onBack)
        },
        actions = {
            if (!isUidGroup && showActions) {
                var showDropdown by remember { mutableStateOf(false) }

                val menuItems = listOf(
                    R.string.launch_app to onLaunchApp,
                    R.string.force_stop_app to onForceStopApp,
                    R.string.restart_app to onRestartApp,
                )
                ManagerTopBarMenu(
                    expanded = showDropdown,
                    onExpandedChange = { showDropdown = it },
                    items = menuItems.map { (resId, action) ->
                        CouiMenuItem(value = action, text = stringResource(resId))
                    },
                    onItemClick = { action ->
                        haptic.performHapticFeedback(HapticFeedbackType.VirtualKey)
                        showDropdown = false
                        action(packageName, userId)
                    },
                ) {
                    ManagerMoreIcon(contentDescription = stringResource(id = R.string.settings))
                }
            }
        },
        windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
        scrollBehavior = scrollBehavior
    )
}

@Composable
private fun ProfileBox(
    mode: Mode,
    hasTemplate: Boolean,
    onModeChange: (Mode) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val options = listOf(
        Mode.Default to stringResource(R.string.profile_default),
        Mode.Template to stringResource(R.string.profile_template),
        Mode.Custom to stringResource(R.string.profile_custom),
    )

    SegmentedControl(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        labels = options.map { it.second },
        selectedIndex = options.indexOfFirst { it.first == mode }.coerceAtLeast(0),
        onSelected = { index ->
            val target = options.getOrNull(index)?.first ?: return@SegmentedControl
            if (target == Mode.Template && !hasTemplate) return@SegmentedControl
            haptic.performHapticFeedback(HapticFeedbackType.VirtualKey)
            onModeChange(target)
        },
        dark = CouiTheme.isDark,
    )
}

@Preview
@Composable
private fun AppProfilePreview() {
    var profile by remember { mutableStateOf(Natives.Profile("")) }
    AppProfileInner(
        packageName = "icu.nullptr.test",
        appLabel = "Test",
        appIcon = { Icon(Icons.Filled.Android, null) },
        appUid = 1,
        appVersionName = "v1.0.0",
        appVersionCode = 12345,
        profile = profile,
        onProfileChange = {
            profile = it
        },
    )
}
