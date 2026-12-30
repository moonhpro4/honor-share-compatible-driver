package app.hscd.utils

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class SendPhase { CONNECTING, WAITING, SENDING, DONE, FAILED }

data class SendState(
    val taskId: Int,
    val target: String,
    val phase: SendPhase = SendPhase.CONNECTING,
    val sent: Long = 0,
    val total: Long = 0,
    val error: String? = null,
    /** The other person said no. */
    val declined: Boolean = false,
)

/** Lets the sending screen (and Clawd) follow what the sender service is really doing. */
object SendTracker {
    private val _state = MutableStateFlow<SendState?>(null)
    val state: StateFlow<SendState?> = _state.asStateFlow()

    fun begin(taskId: Int, target: String) {
        _state.value = SendState(taskId, target)
    }

    fun waiting(taskId: Int) = change(taskId) { it.copy(phase = SendPhase.WAITING) }

    fun sending(taskId: Int, sent: Long, total: Long) =
        change(taskId) { it.copy(phase = SendPhase.SENDING, sent = sent, total = total) }

    fun done(taskId: Int) = change(taskId) { it.copy(phase = SendPhase.DONE, sent = it.total) }

    fun failed(taskId: Int, error: String) =
        change(taskId) { it.copy(phase = SendPhase.FAILED, error = error) }

    fun declined(taskId: Int) =
        change(taskId) { it.copy(phase = SendPhase.FAILED, declined = true) }

    private fun change(taskId: Int, f: (SendState) -> SendState) = _state.update { s ->
        // Late updates must not overwrite another task or a finished one.
        if (s == null || s.taskId != taskId || s.phase >= SendPhase.DONE) s else f(s)
    }
}
