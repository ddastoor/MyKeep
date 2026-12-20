package com.example.ai

import android.content.Context
import android.content.SharedPreferences
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

// The editable prompt library: the built-in presets (AiAgent.PROMPT_LIBRARY) plus the user's own
// presets and groups, minus the built-ins they hid. Kept on the phone and in the Drive sync bundle
// (`promptLibrary`), so the phone and the web show the same library. Same rules on the web
// (web/src/ai/promptLibrary.ts): the whole library is one record, and the newer `updatedAt` wins.

/** A built-in group of presets. */
data class BuiltInPromptGroup(val id: String, val name: String, val prompts: List<String>)

// Fields are nullable so a malformed library from another device can't break the whole sync bundle.
@JsonClass(generateAdapter = true)
data class PromptGroupDto(val id: String? = null, val name: String? = null)

@JsonClass(generateAdapter = true)
data class PromptDto(val id: String? = null, val groupId: String? = null, val text: String? = null)

@JsonClass(generateAdapter = true)
data class PromptLibraryDto(
    val updatedAt: Long? = null,
    val groups: List<PromptGroupDto?>? = null,
    val prompts: List<PromptDto?>? = null,
    /** Built-in presets the user hid, by their text. */
    val hidden: List<String?>? = null,
)

data class CustomGroup(val id: String, val name: String)
data class CustomPrompt(val id: String, val groupId: String, val text: String)
data class PromptLibraryData(
    val updatedAt: Long = 0L,
    val groups: List<CustomGroup> = emptyList(),
    val prompts: List<CustomPrompt> = emptyList(),
    val hidden: List<String> = emptyList(),
) {
    fun toDto() = PromptLibraryDto(
        updatedAt = updatedAt,
        groups = groups.map { PromptGroupDto(it.id, it.name) },
        prompts = prompts.map { PromptDto(it.id, it.groupId, it.text) },
        hidden = hidden,
    )
}

data class LibraryPrompt(val text: String, val builtIn: Boolean, val id: String? = null)
data class LibraryGroup(val id: String, val name: String, val builtIn: Boolean, val prompts: List<LibraryPrompt>, val hiddenCount: Int)

object PromptLibrary {
    const val MAX_PROMPT_LENGTH = 500
    const val MAX_GROUP_NAME = 40

    /** Built-in groups first (with the user's own presets added to them), then the user's groups. */
    fun resolve(lib: PromptLibraryData): List<LibraryGroup> {
        val hidden = lib.hidden.toSet()
        fun own(groupId: String) = lib.prompts.filter { it.groupId == groupId }.map { LibraryPrompt(it.text, builtIn = false, id = it.id) }
        return AiAgent.PROMPT_LIBRARY.map { g ->
            LibraryGroup(
                id = g.id, name = g.name, builtIn = true,
                prompts = g.prompts.filterNot { it in hidden }.map { LibraryPrompt(it, builtIn = true) } + own(g.id),
                hiddenCount = g.prompts.count { it in hidden },
            )
        } + lib.groups.map { LibraryGroup(it.id, it.name, builtIn = false, prompts = own(it.id), hiddenCount = 0) }
    }

    /** Every built-in preset the user hid, as (group name, text); a preset in two groups is listed once. */
    fun hiddenBuiltIns(lib: PromptLibraryData): List<Pair<String, String>> {
        val hidden = lib.hidden.toSet()
        return AiAgent.PROMPT_LIBRARY.flatMap { g -> g.prompts.filter { it in hidden }.map { g.name to it } }.distinctBy { it.second }
    }

    /** Reads a library from the sync bundle or storage, dropping anything malformed. */
    fun sanitize(raw: PromptLibraryDto?): PromptLibraryData? {
        raw ?: return null
        val groups = raw.groups.orEmpty().mapNotNull { g ->
            val id = g?.id?.trim()?.take(80).orEmpty()
            val name = g?.name?.trim()?.take(MAX_GROUP_NAME).orEmpty()
            if (id.isNotEmpty() && name.isNotEmpty()) CustomGroup(id, name) else null
        }
        val groupIds = AiAgent.PROMPT_LIBRARY.map { it.id }.toSet() + groups.map { it.id }
        val prompts = raw.prompts.orEmpty().mapNotNull { p ->
            val id = p?.id?.trim()?.take(80).orEmpty()
            val text = p?.text?.trim()?.take(MAX_PROMPT_LENGTH).orEmpty()
            val groupId = p?.groupId?.trim()?.take(80).orEmpty()
            if (id.isNotEmpty() && text.isNotEmpty() && groupId in groupIds) CustomPrompt(id, groupId, text) else null
        }
        return PromptLibraryData(raw.updatedAt ?: 0L, groups, prompts, raw.hidden.orEmpty().filterNotNull().distinct())
    }

    /** The library to keep after a sync: the newer one wins as a whole; an absent one changes nothing. */
    fun merge(local: PromptLibraryData, remote: PromptLibraryDto?): PromptLibraryData {
        val r = sanitize(remote) ?: return local
        return if (r.updatedAt > local.updatedAt) r else local
    }
}

/** The prompt library on this phone, with every change the user can make. */
class PromptLibraryStore(private val prefs: SharedPreferences) {
    private val adapter = moshi.adapter(PromptLibraryDto::class.java)
    private val _state = MutableStateFlow(load())
    val state: StateFlow<PromptLibraryData> = _state.asStateFlow()
    private val _localEdits = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    /** Emits after each change made on this phone (the Drive auto-sync listens to push it). */
    val localEdits: SharedFlow<Unit> = _localEdits.asSharedFlow()

    val current: PromptLibraryData get() = _state.value

    private fun load(): PromptLibraryData =
        prefs.getString(K_DATA, null)?.let { runCatching { PromptLibrary.sanitize(adapter.fromJson(it)) }.getOrNull() } ?: PromptLibraryData()

    private fun save(lib: PromptLibraryData) {
        prefs.edit().putString(K_DATA, adapter.toJson(lib.toDto())).apply()
        _state.value = lib
    }

    @Synchronized
    private fun commit(change: (PromptLibraryData) -> PromptLibraryData) {
        val before = _state.value
        save(change(before).copy(updatedAt = maxOf(System.currentTimeMillis(), before.updatedAt + 1)))
        _localEdits.tryEmit(Unit)
    }

    /** Adopts the library from the sync bundle when it is newer. */
    @Synchronized
    fun mergeFromBundle(remote: PromptLibraryDto?) {
        val next = PromptLibrary.merge(_state.value, remote)
        if (next !== _state.value) save(next)
    }

    /** What goes into the sync bundle: nothing until the library was edited somewhere. */
    fun bundleDto(): PromptLibraryDto? = _state.value.takeIf { it.updatedAt > 0 }?.toDto()

    fun addGroup(name: String): String {
        val id = "g-" + UUID.randomUUID()
        commit { it.copy(groups = it.groups + CustomGroup(id, name.trim().take(PromptLibrary.MAX_GROUP_NAME))) }
        return id
    }
    fun renameGroup(id: String, name: String) =
        commit { l -> l.copy(groups = l.groups.map { if (it.id == id) it.copy(name = name.trim().take(PromptLibrary.MAX_GROUP_NAME)) else it }) }
    /** Deletes one of the user's groups and the presets in it. */
    fun deleteGroup(id: String) =
        commit { l -> l.copy(groups = l.groups.filterNot { it.id == id }, prompts = l.prompts.filterNot { it.groupId == id }) }
    fun addPrompt(groupId: String, text: String): String {
        val id = "p-" + UUID.randomUUID()
        commit { it.copy(prompts = it.prompts + CustomPrompt(id, groupId, text.trim().take(PromptLibrary.MAX_PROMPT_LENGTH))) }
        return id
    }
    fun editPrompt(id: String, text: String, groupId: String) =
        commit { l -> l.copy(prompts = l.prompts.map { if (it.id == id) it.copy(text = text.trim().take(PromptLibrary.MAX_PROMPT_LENGTH), groupId = groupId) else it }) }
    fun deletePrompt(id: String) = commit { l -> l.copy(prompts = l.prompts.filterNot { it.id == id }) }
    /** A built-in preset can't change, so editing one hides it and makes the user's own copy. */
    fun replaceBuiltIn(builtInText: String, groupId: String, text: String): String {
        val id = "p-" + UUID.randomUUID()
        commit { l ->
            l.copy(
                hidden = (l.hidden + builtInText).distinct(),
                prompts = l.prompts + CustomPrompt(id, groupId, text.trim().take(PromptLibrary.MAX_PROMPT_LENGTH)),
            )
        }
        return id
    }
    fun hideBuiltIn(text: String) = commit { it.copy(hidden = (it.hidden + text).distinct()) }
    fun showBuiltIn(text: String) = commit { l -> l.copy(hidden = l.hidden.filterNot { it == text }) }
    fun showAllBuiltIns() = commit { it.copy(hidden = emptyList()) }

    companion object {
        private const val PREFS_FILE = "mykeep_prompt_library"
        private const val K_DATA = "library"
        private val moshi: Moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()

        @Volatile private var instance: PromptLibraryStore? = null

        fun get(context: Context): PromptLibraryStore = instance ?: synchronized(this) {
            instance ?: PromptLibraryStore(context.applicationContext.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)).also { instance = it }
        }

        @androidx.annotation.VisibleForTesting
        fun setForTests(store: PromptLibraryStore?) { instance = store }
    }
}
