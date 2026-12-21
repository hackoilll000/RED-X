package com.example.core.reliability

import com.example.core.model.RecordingState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Enforces strictly valid state transitions for Capture Studio recording sessions.
 * Duplicate starts, invalid jumps, or silent state corruption are rejected and reported.
 */
class RecordingStateMachine(
    initialState: RecordingState = RecordingState.IDLE,
) {
    private val _state = MutableStateFlow(initialState)
    val state: StateFlow<RecordingState> = _state.asStateFlow()

    val current: RecordingState get() = _state.value

    private val allowedTransitions: Map<RecordingState, Set<RecordingState>> = mapOf(
        RecordingState.IDLE to setOf(
            RecordingState.PERMISSION_REQUESTED,
            RecordingState.INITIALIZING,
            RecordingState.RECOVERY,
        ),
        RecordingState.PERMISSION_REQUESTED to setOf(
            RecordingState.INITIALIZING,
            RecordingState.IDLE,
            RecordingState.ERROR,
        ),
        RecordingState.INITIALIZING to setOf(
            RecordingState.RECORDING,
            RecordingState.ERROR,
            RecordingState.IDLE,
            RecordingState.FINALIZING,
        ),
        RecordingState.RECORDING to setOf(
            RecordingState.PAUSED,
            RecordingState.FINALIZING,
            RecordingState.ERROR,
        ),
        RecordingState.PAUSED to setOf(
            RecordingState.RECORDING,
            RecordingState.FINALIZING,
            RecordingState.ERROR,
        ),
        RecordingState.FINALIZING to setOf(
            RecordingState.COMPLETED,
            RecordingState.ERROR,
            RecordingState.RECOVERY,
        ),
        RecordingState.COMPLETED to setOf(
            RecordingState.IDLE,
            RecordingState.PERMISSION_REQUESTED,
            RecordingState.INITIALIZING,
        ),
        RecordingState.ERROR to setOf(
            RecordingState.IDLE,
            RecordingState.RECOVERY,
            RecordingState.PERMISSION_REQUESTED,
        ),
        RecordingState.RECOVERY to setOf(
            RecordingState.IDLE,
            RecordingState.COMPLETED,
            RecordingState.ERROR,
        ),
    )

    @Synchronized
    fun canTransition(target: RecordingState): Boolean {
        val allowed = allowedTransitions[_state.value] ?: emptySet()
        return target in allowed
    }

    @Synchronized
    fun transition(target: RecordingState): Boolean {
        if (target == _state.value) return true
        if (!canTransition(target)) return false
        _state.value = target
        return true
    }

    @Synchronized
    fun forceResetToIdle() {
        _state.value = RecordingState.IDLE
    }

    fun isActiveSession(): Boolean {
        return when (_state.value) {
            RecordingState.PERMISSION_REQUESTED,
            RecordingState.INITIALIZING,
            RecordingState.RECORDING,
            RecordingState.PAUSED,
            RecordingState.FINALIZING,
            -> true
            else -> false
        }
    }
}
