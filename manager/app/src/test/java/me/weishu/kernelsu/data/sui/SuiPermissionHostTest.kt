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

    @Test fun sameAppReplacementAnswersOnlyTheNewestRequest() {
        SuiPermissionHost.fake("first.app", requestCode = 1)
        val stale = checkNotNull(pending)
        SuiPermissionHost.fake("first.app", requestCode = 2)
        assertEquals(2, pending?.requestCode)

        SuiPermissionHost.reply(stale, SuiPermissionDecision.ALLOW_ROOT)
        assertEquals(2, pending?.requestCode)

        SuiPermissionHost.reply(checkNotNull(pending), SuiPermissionDecision.DISMISS)
        assertNull(pending)
    }

    @Test fun oneAppHoldsASinglePlaceInTheQueue() {
        SuiPermissionHost.fake("first.app")
        repeat(3) { SuiPermissionHost.fake("second.app", requestCode = it + 1) }

        SuiPermissionHost.reply(checkNotNull(pending), SuiPermissionDecision.DISMISS)
        assertEquals(3, pending?.requestCode)
        SuiPermissionHost.reply(checkNotNull(pending), SuiPermissionDecision.DISMISS)
        assertNull(pending)
    }
}
