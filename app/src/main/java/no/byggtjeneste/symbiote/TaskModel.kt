package no.byggtjeneste.symbiote

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Holds the list/detail state and runs API calls; one instance per (base, token). */
class TaskModel(private val base: String, private val token: String) {
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()
    private val mutex = Mutex()

    fun select(task: Task?) {
        _state.update { it.copy(selected = task) }
    }

    suspend fun refresh() {
        if (base.isBlank()) return
        mutex.withLock {
            try {
                val health = Api(base, token).health()
                _state.update {
                    it.copy(
                        status = "shadow=${health.shadow} simulate=${health.simulate} tasks=${health.tasks}",
                        error = null,
                    )
                }
                _state.update { it.copy(tasks = Api(base, token).tasks()) }
            } catch (e: Exception) {
                _state.update { it.copy(error = "API: ${e.message}") }
            }
        }
    }

    /** Performs one approval tap and refreshes. Returns the new task state. */
    suspend fun doAction(id: String, action: String): String? {
        return mutex.withLock {
            try {
                val newState = Api(base, token).action(id, action)
                refresh()
                newState
            } catch (e: Exception) {
                _state.update { it.copy(error = "API: ${e.message}") }
                null
            }
        }
    }
}

/** App state shared across screens. */
data class UiState(
    val status: String = "",
    val tasks: List<Task> = emptyList(),
    val selected: Task? = null,
    val error: String? = null,
    val busy: Boolean = false,
)
