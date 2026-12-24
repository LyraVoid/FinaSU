package me.weishu.kernelsu.data.pathhide

import me.weishu.kernelsu.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PathHideStatusTest {
    @Test
    fun `parses the ksud status contract`() {
        val status = PathHideStatus.parse(
            """{"supported":true,"compat_supported":true,"configured":true,"state":"failed","pending_reboot":true,"saved":{"enabled":true,"paths":["/data/local/tmp/a","/system/b"]},"kernel":{"enabled":true,"rule_count":1,"max_rules":256},"errors":[{"path":"/system/b","message":"No such file"}],"config_error":null,"kernel_error":null}""",
        )

        assertTrue(status.supported)
        assertTrue(status.compatSupported)
        assertTrue(status.configured)
        assertTrue(status.isFailed)
        assertTrue(status.pendingReboot)
        assertTrue(status.saved.enabled)
        assertEquals(listOf("/data/local/tmp/a", "/system/b"), status.saved.paths)
        assertEquals(PathHideKernel(true, 1, 256), status.kernel)
        assertEquals(listOf(PathHideError("/system/b", "No such file")), status.errors)
        assertNull(status.configError)
        assertNull(status.kernelError)
    }

    @Test
    fun `SUSFS block preserves saved config and kernel capability`() {
        val status = PathHideStatus.parse(
            """{"supported":true,"susfs_blocked":true,"state":"blocked","saved":{"enabled":true,"paths":["/a"]},"kernel":{"enabled":false}}""",
        )

        assertTrue(status.susfsBlocked)
        assertTrue(status.supported)
        assertTrue(status.saved.enabled)
        assertEquals(listOf("/a"), status.saved.paths)
        assertFalse(status.kernel.enabled)
        assertFalse(status.isApplied)
    }

    @Test
    fun `missing fields degrade to unavailable`() {
        val status = PathHideStatus.parse("""{"kernel_error":"ENOTTY"}""")

        assertFalse(status.supported)
        assertFalse(status.susfsBlocked)
        assertTrue(status.isUnavailable)
        assertFalse(status.saved.enabled)
        assertTrue(status.saved.paths.isEmpty())
        assertEquals(PathHideKernel(), status.kernel)
        assertEquals("ENOTTY", status.kernelError)
    }

    @Test
    fun `explicit json null optionals are not shown as text`() {
        val status = PathHideStatus.parse(
            """{"supported":true,"state":null,"config_error":null,"kernel_error":null,"errors":[{"path":null,"message":null}]}""",
        )

        assertEquals("unavailable", status.state)
        assertNull(status.configError)
        assertNull(status.kernelError)
        assertEquals(listOf(PathHideError("", "")), status.errors)
    }

    @Test
    fun `validates absolute paths like the kernel interface`() {
        assertTrue(PathHideInputs.validPath("/data/local/tmp/example"))
        assertTrue(PathHideInputs.validPath("/a/file with space"))
        assertTrue(PathHideInputs.validPath("/${"a".repeat(255)}"))

        assertFalse(PathHideInputs.validPath(""))
        assertFalse(PathHideInputs.validPath("/"))
        assertFalse(PathHideInputs.validPath("relative/path"))
        assertFalse(PathHideInputs.validPath("/trailing/"))
        assertFalse(PathHideInputs.validPath("//double"))
        assertFalse(PathHideInputs.validPath("/a/./b"))
        assertFalse(PathHideInputs.validPath("/a/../b"))
        assertFalse(PathHideInputs.validPath("/a\u0000b"))
        assertFalse(PathHideInputs.validPath("/${"a".repeat(256)}"))
        val segments = { last: Int ->
            listOf("a".repeat(255), "b".repeat(255), "c".repeat(255), "d".repeat(last))
                .joinToString(prefix = "/", separator = "/")
        }
        assertTrue(PathHideInputs.validPath(segments(254)))
        assertEquals(1023, segments(254).toByteArray(Charsets.UTF_8).size)
        assertFalse(PathHideInputs.validPath(segments(255)))
        assertEquals(1024, segments(255).toByteArray(Charsets.UTF_8).size)
    }

    @Test
    fun `batch input trims lines and rejects duplicates or invalid entries`() {
        assertEquals(
            listOf("/a", "/b"),
            PathHideInputs.batchPaths(" /a \n\n/b\n"),
        )
        fun errorRes(text: String): Int =
            (runCatching { PathHideInputs.batchPaths(text) }.exceptionOrNull() as PathHideInputError).messageRes

        assertEquals(R.string.path_hide_enter_path, errorRes(" \n "))
        assertEquals(R.string.path_hide_path_exists, errorRes("/a\n/a"))
        assertEquals(R.string.path_hide_path_invalid, errorRes("/a\nrelative"))
    }

    @Test
    fun `path list edits reject stale and duplicate operations`() {
        val existing = listOf("/a", "/b")
        assertEquals(listOf("/a", "/b", "/c"), PathHideInputs.addPaths(existing, listOf("/c")))
        assertTrue(runCatching { PathHideInputs.addPaths(existing, listOf("/a")) }.isFailure)
        assertEquals(listOf("/a", "/c"), PathHideInputs.replacePath(existing, "/b", "/c"))
        assertTrue(runCatching { PathHideInputs.replacePath(existing, "/b", "/a") }.isFailure)
        assertTrue(runCatching { PathHideInputs.replacePath(existing, "/missing", "/c") }.isFailure)
        assertEquals(listOf("/b"), PathHideInputs.removePath(existing, "/a"))
        assertTrue(runCatching { PathHideInputs.removePath(existing, "/missing") }.isFailure)
    }
}
