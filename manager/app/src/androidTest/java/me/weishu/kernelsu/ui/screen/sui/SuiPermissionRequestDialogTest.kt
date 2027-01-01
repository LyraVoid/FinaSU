package me.weishu.kernelsu.ui.screen.sui

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import me.weishu.kernelsu.R
import me.weishu.kernelsu.data.sui.SuiPermissionDecision
import me.weishu.kernelsu.data.sui.SuiPermissionHost
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class SuiPermissionRequestDialogTest {
    @get:Rule
    val compose = createComposeRule()

    private val pending get() = SuiPermissionHost.pending.value
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @After fun drainQueue() {
        while (true) SuiPermissionHost.reply(pending ?: break, SuiPermissionDecision.DISMISS)
    }

    @Test fun optionsStayDisabledUntilTheGuardEnds() {
        SuiPermissionHost.fake("com.example.sui")
        compose.setContent { SuiPermissionRequestDialog(tapGuardMs = 1_500) }
        val deny = compose.onNodeWithText(context.getString(R.string.sui_request_deny))

        deny.assertIsNotEnabled()
        deny.performClick()
        assertNotNull(pending)

        compose.waitUntil(5_000) { runCatching { deny.assertIsEnabled() }.isSuccess }
        deny.performClick()
        compose.waitUntil(2_000) { pending == null }
        assertNull(pending)
    }
}
