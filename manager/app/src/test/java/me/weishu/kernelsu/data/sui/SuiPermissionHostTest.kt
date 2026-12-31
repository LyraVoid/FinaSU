package me.weishu.kernelsu.data.sui

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SuiPermissionHostTest {
    private val pending get() = SuiPermissionHost.pending.value

    @After fun drainQueue() {
        while (true) SuiPermissionHost.reply(pending ?: break, SuiPermissionDecision.DISMISS)
    }

    @Test fun laterRequestWaitsForTheOneOnScreen() {
        SuiPermissionHost.fake("first.app")
        SuiPermissionHost.fake("second.app")
        assertEquals("first.app", pending?.packageName)

        SuiPermissionHost.reply(checkNotNull(pending), SuiPermissionDecision.DISMISS)
        assertEquals("second.app", pending?.packageName)

        SuiPermissionHost.reply(checkNotNull(pending), SuiPermissionDecision.DISMISS)
        assertNull(pending)
    }

    @Test fun repeatedAnswerDoesNotReachTheNextRequest() {
        SuiPermissionHost.fake("first.app")
        val first = checkNotNull(pending)
        SuiPermissionHost.fake("second.app")

        SuiPermissionHost.reply(first, SuiPermissionDecision.ALLOW_ROOT)
        SuiPermissionHost.reply(first, SuiPermissionDecision.ALLOW_ROOT)
        assertEquals("second.app", pending?.packageName)
    }

    @Test fun oneAppHoldsASinglePlaceInTheQueue() {
        SuiPermissionHost.fake("first.app")
        repeat(3) { SuiPermissionHost.fake("second.app") }

        SuiPermissionHost.reply(checkNotNull(pending), SuiPermissionDecision.DISMISS)
        SuiPermissionHost.reply(checkNotNull(pending), SuiPermissionDecision.DISMISS)
        assertNull(pending)
    }
}
