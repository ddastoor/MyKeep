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
    /**
     * [key] opens vault-locked notes. [noteKeys] holds the keys of sensitive notes whose own password
     * was just entered, by note id; each is dropped again when that note is closed.
     */
    data class State(
        val unlocked: Boolean = false,
        val key: SecretKey? = null,
        val noteKeys: Map<String, SecretKey> = emptyMap(),
    ) {
        /** The key that opens [note]'s text, if it is open right now. */
        fun keyFor(note: com.example.data.local.NoteEntity): SecretKey? =
            if (note.sensitiveKey != null) noteKeys[note.id] else key
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    val key: SecretKey? get() = _state.value.key
    val isUnlocked: Boolean get() = _state.value.unlocked

    /** Opens the vault. [key] is null when the PIN was right but this device can't read the notes' key. */
    fun unlock(key: SecretKey?) {
        _state.value = _state.value.copy(unlocked = true, key = key)
    }

    /** Locks the vault and closes every sensitive note. */
    fun lock() {
        _state.value = State()
    }

    fun openNote(noteId: String, key: SecretKey) {
        _state.value = _state.value.let { it.copy(noteKeys = it.noteKeys + (noteId to key)) }
    }

    fun closeNote(noteId: String) {
        _state.value = _state.value.let { it.copy(noteKeys = it.noteKeys - noteId) }
    }

    fun isNoteOpen(noteId: String): Boolean = noteId in _state.value.noteKeys
}
