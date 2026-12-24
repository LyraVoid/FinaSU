package me.weishu.kernelsu.ui.viewmodel

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import me.weishu.kernelsu.data.pathhide.PathHideDataSource
import me.weishu.kernelsu.data.pathhide.PathHideError
import me.weishu.kernelsu.data.pathhide.PathHideKernel
import me.weishu.kernelsu.data.pathhide.PathHideSaved
import me.weishu.kernelsu.data.pathhide.PathHideStatus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PathHideViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val repository = FakePathHideDataSource()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun model(generation: () -> Long = { 1L }) = PathHideViewModel(
        repository = repository,
        shellGeneration = generation,
        getString = { "message" },
    )

    @Test
    fun `refresh exposes applied kernel state and saved paths`() = runTest(dispatcher) {
        repository.current = PathHideStatus(
            supported = true,
            configured = true,
            state = "applied",
            saved = PathHideSaved(true, listOf("/a", "/b")),
            kernel = PathHideKernel(true, 2, 256),
        )

        val model = model()
        advanceUntilIdle()

        assertTrue(model.uiState.value.hasLoaded)
        assertTrue(model.uiState.value.status.isApplied)
        assertEquals(listOf("/a", "/b"), model.uiState.value.status.saved.paths)
        assertEquals(2, model.uiState.value.status.kernel.ruleCount)
    }

    @Test
    fun `enabling requires at least one saved path`() = runTest(dispatcher) {
        repository.current = PathHideStatus(supported = true)
        val model = model()
        advanceUntilIdle()

        model.setEnabled(true)
        advanceUntilIdle()

        assertTrue(repository.enabledCalls.isEmpty())
        assertEquals("message", model.uiState.value.message)
    }

    @Test
    fun `adding a path preserves the enabled flag`() = runTest(dispatcher) {
        repository.current = PathHideStatus(
            supported = true,
            configured = true,
            saved = PathHideSaved(true, listOf("/a")),
        )
        val model = model()
        advanceUntilIdle()

        model.addPaths(listOf("/b"))
        advanceUntilIdle()

        assertEquals(listOf(listOf("/b")), repository.addCalls)
        assertEquals(listOf("/a", "/b"), model.uiState.value.status.saved.paths)
        assertTrue(model.uiState.value.status.saved.enabled)
    }

    @Test
    fun `editing and removing paths updates the saved list`() = runTest(dispatcher) {
        repository.current = PathHideStatus(
            supported = true,
            configured = true,
            saved = PathHideSaved(false, listOf("/a", "/b")),
        )
        val model = model()
        advanceUntilIdle()

        model.replacePath("/a", "/c")
        advanceUntilIdle()
        model.removePath("/b")
        advanceUntilIdle()

        assertEquals(listOf(ReplaceCall("/a", "/c")), repository.replaceCalls)
        assertEquals(listOf("/b"), repository.removeCalls)
        assertEquals(listOf("/c"), model.uiState.value.status.saved.paths)
    }

    @Test
    fun `unsupported kernel rejects modifications but clear stays available`() = runTest(dispatcher) {
        repository.current = PathHideStatus(supported = false, configured = true)
        val model = model()
        advanceUntilIdle()

        model.setEnabled(true)
        model.addPaths(listOf("/a"))
        advanceUntilIdle()
        assertEquals("message", model.uiState.value.message)
        assertTrue(repository.enabledCalls.isEmpty())
        assertTrue(repository.addCalls.isEmpty())

        model.clear()
        advanceUntilIdle()
        assertEquals(1, repository.clears)
    }

    @Test
    fun `SUSFS blocks enable and apply while preserving rule management`() = runTest(dispatcher) {
        repository.current = PathHideStatus(
            supported = true,
            susfsBlocked = true,
            configured = true,
            saved = PathHideSaved(true, listOf("/a")),
        )
        val model = model()
        advanceUntilIdle()

        model.setEnabled(true)
        model.apply()
        advanceUntilIdle()
        assertEquals("message", model.uiState.value.message)
        assertTrue(repository.enabledCalls.isEmpty())
        assertEquals(0, repository.applies)

        model.addPaths(listOf("/b"))
        advanceUntilIdle()
        assertEquals(listOf("/a", "/b"), model.uiState.value.status.saved.paths)
        assertTrue(model.uiState.value.status.saved.enabled)

        model.setEnabled(false)
        advanceUntilIdle()
        assertEquals(listOf(false), repository.enabledCalls)
        model.clear()
        advanceUntilIdle()
        assertEquals(1, repository.clears)
    }

    @Test
    fun `pending reboot and per-path errors are preserved`() = runTest(dispatcher) {
        repository.current = PathHideStatus(
            supported = true,
            configured = true,
            state = "failed",
            pendingReboot = true,
            saved = PathHideSaved(true, listOf("/missing")),
            kernel = PathHideKernel(true, 0, 256),
            errors = listOf(PathHideError("/missing", "ENOENT")),
        )
        val model = model()
        advanceUntilIdle()

        assertTrue(model.uiState.value.status.pendingReboot)
        assertTrue(model.uiState.value.status.isFailed)
        assertEquals(listOf(PathHideError("/missing", "ENOENT")), model.uiState.value.status.errors)
        assertTrue(model.uiState.value.status.kernel.enabled)
    }

    @Test
    fun `refresh keeps the result after a root shell rebuild and retries once`() = runTest(dispatcher) {
        repository.current = PathHideStatus(
            supported = true,
            configured = true,
            state = "applied",
            saved = PathHideSaved(true, listOf("/a")),
        )
        var generation = 0L
        repository.onStatus = { generation++ }

        val model = model { generation }
        advanceUntilIdle()

        assertTrue(model.uiState.value.hasLoaded)
        assertTrue(model.uiState.value.status.supported)
        assertFalse(model.uiState.value.loading)
        assertEquals(2, repository.statusCalls)
    }
}

private data class ReplaceCall(val original: String, val replacement: String)

private class FakePathHideDataSource : PathHideDataSource {
    var current = PathHideStatus()
    var onStatus: (() -> Unit)? = null
    var statusCalls = 0
    val enabledCalls = mutableListOf<Boolean>()
    val addCalls = mutableListOf<List<String>>()
    val replaceCalls = mutableListOf<ReplaceCall>()
    val removeCalls = mutableListOf<String>()
    var applies = 0
    var clears = 0

    override suspend fun status(): PathHideStatus {
        statusCalls++
        onStatus?.invoke()
        return current
    }

    override suspend fun setEnabled(enabled: Boolean) {
        enabledCalls += enabled
        current = current.copy(
            configured = true,
            saved = current.saved.copy(enabled = enabled),
        )
    }

    override suspend fun addPaths(paths: List<String>) {
        addCalls += paths
        current = current.copy(
            configured = true,
            saved = current.saved.copy(paths = (current.saved.paths + paths).sorted()),
        )
    }

    override suspend fun replacePath(original: String, replacement: String) {
        replaceCalls += ReplaceCall(original, replacement)
        current = current.copy(
            configured = true,
            saved = current.saved.copy(
                paths = current.saved.paths.map { if (it == original) replacement else it }.sorted(),
            ),
        )
    }

    override suspend fun removePath(path: String) {
        removeCalls += path
        current = current.copy(
            configured = true,
            saved = current.saved.copy(paths = current.saved.paths.filterNot { it == path }),
        )
    }

    override suspend fun apply() {
        applies++
    }

    override suspend fun clear() {
        clears++
        current = PathHideStatus(supported = current.supported)
    }
}
