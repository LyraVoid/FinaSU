package me.weishu.kernelsu.ui.viewmodel

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.weishu.kernelsu.R
import me.weishu.kernelsu.data.pathhide.PathHideDataSource
import me.weishu.kernelsu.data.pathhide.PathHideInputError
import me.weishu.kernelsu.data.pathhide.PathHideInputs
import me.weishu.kernelsu.data.pathhide.PathHideRepository
import me.weishu.kernelsu.data.pathhide.PathHideStatus
import me.weishu.kernelsu.ksuApp
import me.weishu.kernelsu.ui.util.RootShell

@Immutable
data class PathHideUiState(
    val status: PathHideStatus = PathHideStatus(),
    val loading: Boolean = true,
    val busy: Boolean = false,
    val hasLoaded: Boolean = false,
    val message: String? = null,
)

class PathHideViewModel(
    private val repository: PathHideDataSource = PathHideRepository(),
    private val shellGeneration: () -> Long = { RootShell.generation.value },
    private val getString: (Int) -> String = { ksuApp.getString(it) },
) : ViewModel() {
    private val _uiState = MutableStateFlow(PathHideUiState())
    val uiState: StateFlow<PathHideUiState> = _uiState.asStateFlow()
    private var requestToken = 0L

    init {
        refresh()
    }

    fun refresh() {
        startRefresh(allowGenerationRetry = true)
    }

    private fun startRefresh(allowGenerationRetry: Boolean) {
        if (_uiState.value.busy) return
        val request = ++requestToken
        val generation = shellGeneration()
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true) }
            var retry = false
            try {
                val status = repository.status()
                if (request != requestToken) return@launch
                _uiState.update { it.copy(status = status, hasLoaded = true) }
                retry = allowGenerationRetry && generation != shellGeneration()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (request == requestToken) {
                    _uiState.update {
                        it.copy(message = e.message ?: getString(R.string.path_hide_status_failed))
                    }
                    retry = allowGenerationRetry && generation != shellGeneration()
                }
            } finally {
                if (request == requestToken) {
                    _uiState.update { it.copy(loading = false) }
                    if (retry) startRefresh(allowGenerationRetry = false)
                }
            }
        }
    }

    fun setEnabled(enabled: Boolean) {
        val status = _uiState.value.status
        if (enabled && rejectSusfsConflict(status)) return
        if (enabled && !status.supported) {
            _uiState.update { it.copy(message = getString(R.string.path_hide_unavailable)) }
            return
        }
        if (enabled && status.saved.paths.isEmpty()) {
            _uiState.update { it.copy(message = getString(R.string.path_hide_enter_path)) }
            return
        }
        operate {
            repository.setEnabled(enabled)
        }
    }

    fun addPaths(additions: List<String>) {
        val status = _uiState.value.status
        if (!status.supported) {
            _uiState.update { it.copy(message = getString(R.string.path_hide_unavailable)) }
            return
        }
        try {
            PathHideInputs.addPaths(status.saved.paths, additions)
        } catch (e: PathHideInputError) {
            _uiState.update {
                it.copy(message = getString(e.messageRes))
            }
            refresh()
            return
        }
        operate {
            repository.addPaths(additions)
        }
    }

    fun replacePath(original: String, replacement: String) {
        val status = _uiState.value.status
        if (!status.supported) {
            _uiState.update { it.copy(message = getString(R.string.path_hide_unavailable)) }
            return
        }
        try {
            PathHideInputs.replacePath(status.saved.paths, original, replacement)
        } catch (e: PathHideInputError) {
            _uiState.update {
                it.copy(message = getString(e.messageRes))
            }
            refresh()
            return
        }
        if (replacement == original) return
        operate {
            repository.replacePath(original, replacement)
        }
    }

    fun removePath(path: String) {
        val status = _uiState.value.status
        if (!status.supported) {
            _uiState.update { it.copy(message = getString(R.string.path_hide_unavailable)) }
            return
        }
        try {
            PathHideInputs.removePath(status.saved.paths, path)
        } catch (e: PathHideInputError) {
            _uiState.update {
                it.copy(message = getString(e.messageRes))
            }
            refresh()
            return
        }
        operate {
            repository.removePath(path)
        }
    }

    fun apply() {
        val status = _uiState.value.status
        if (rejectSusfsConflict(status)) return
        if (!status.supported) {
            _uiState.update { it.copy(message = getString(R.string.path_hide_unavailable)) }
            return
        }
        if (!status.configured) {
            _uiState.update { it.copy(message = getString(R.string.path_hide_no_config)) }
            return
        }
        operate { repository.apply() }
    }

    private fun rejectSusfsConflict(status: PathHideStatus): Boolean {
        if (!status.susfsBlocked) return false
        _uiState.update { it.copy(message = getString(R.string.path_hide_susfs_blocked)) }
        return true
    }

    fun clear() {
        operate { repository.clear() }
    }

    fun clearMessage() {
        _uiState.update { it.copy(message = null) }
    }

    private fun operate(block: suspend () -> Unit) {
        if (_uiState.value.busy) return
        val request = ++requestToken
        val generation = shellGeneration()
        _uiState.update { it.copy(busy = true, loading = false, message = null) }
        viewModelScope.launch {
            var refreshAfterFailure = false
            var generationChanged = false
            try {
                block()
                val status = repository.status()
                if (request != requestToken) return@launch
                _uiState.update {
                    it.copy(
                        status = status,
                        hasLoaded = true,
                        message = null,
                    )
                }
                generationChanged = generation != shellGeneration()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                refreshAfterFailure = true
                if (request == requestToken) {
                    _uiState.update {
                        val message = if (e is PathHideInputError) getString(e.messageRes) else e.message
                        it.copy(message = message ?: getString(R.string.path_hide_operation_failed))
                    }
                    generationChanged = generation != shellGeneration()
                }
            } finally {
                if (request == requestToken) {
                    _uiState.update { it.copy(busy = false) }
                    if (refreshAfterFailure) refresh()
                    else if (generationChanged) startRefresh(allowGenerationRetry = false)
                }
            }
        }
    }
}
