package me.weishu.kernelsu.ui.screen.sui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.weishu.kernelsu.data.repository.SettingsRepositoryImpl
import me.weishu.kernelsu.data.sui.SuiPermissionHost
import me.weishu.kernelsu.data.sui.SuiPermissionRequest
import me.weishu.kernelsu.ui.LocalUiSkin
import me.weishu.kernelsu.ui.theme.KernelSUTheme
import me.weishu.kernelsu.ui.theme.ThemeController

class SuiPermissionActivity : ComponentActivity() {
    companion object {
        const val EXTRA_REQUEST_UID = "me.weishu.kernelsu.extra.sui_request_uid"
        const val EXTRA_REQUEST_PID = "me.weishu.kernelsu.extra.sui_request_pid"
        const val EXTRA_REQUEST_PACKAGE = "me.weishu.kernelsu.extra.sui_request_package"
        const val EXTRA_REQUEST_CODE = "me.weishu.kernelsu.extra.sui_request_code"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val request = requestFrom(intent)
        if (request == null) {
            finish()
            return
        }
        SuiPermissionHost.enqueue(request)
        val appSettings = ThemeController.getAppSettings()
        val skin = SettingsRepositoryImpl().uiSkin
        setContent {
            val pending by SuiPermissionHost.pending.collectAsStateWithLifecycle()
            LaunchedEffect(pending) {
                if (pending == null) finish()
            }
            KernelSUTheme(appSettings = appSettings, skin = skin, transparentBackground = true) {
                CompositionLocalProvider(LocalUiSkin provides skin) {
                    SuiPermissionRequestDialog()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        requestFrom(intent)?.let { SuiPermissionHost.enqueue(it) }
    }

    private fun requestFrom(intent: Intent?): SuiPermissionRequest? {
        val data = intent ?: return null
        val packageName = data.getStringExtra(EXTRA_REQUEST_PACKAGE)?.takeIf { it.isNotEmpty() } ?: return null
        if (
            !data.hasExtra(EXTRA_REQUEST_UID) ||
            !data.hasExtra(EXTRA_REQUEST_PID) ||
            !data.hasExtra(EXTRA_REQUEST_CODE)
        ) {
            return null
        }
        return SuiPermissionRequest(
            uid = data.getIntExtra(EXTRA_REQUEST_UID, 0),
            pid = data.getIntExtra(EXTRA_REQUEST_PID, 0),
            packageName = packageName,
            requestCode = data.getIntExtra(EXTRA_REQUEST_CODE, 0),
        )
    }
}
