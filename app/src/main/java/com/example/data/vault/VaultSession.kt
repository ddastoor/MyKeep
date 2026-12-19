package com.example.data.vault

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.crypto.SecretKey

/**
 * Whether the vault is open in this process, and the vault key while it is. The key lives only in
 * memory: it is dropped when the vault is locked and is gone when the process ends.
 */
object VaultSession {
    data class State(val unlocked: Boolean = false, val key: SecretKey? = null)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    val key: SecretKey? get() = _state.value.key
    val isUnlocked: Boolean get() = _state.value.unlocked

    /** Opens the vault. [key] is null when the PIN was right but this device can't read the notes' key. */
    fun unlock(key: SecretKey?) {
        _state.value = State(unlocked = true, key = key)
    }

    fun lock() {
        _state.value = State()
    }
}
