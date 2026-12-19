package com.example.data.sharing

import com.squareup.moshi.JsonClass

/** One checklist row as it is stored in the shared Drive file. Ids are stable across devices. */
@JsonClass(generateAdapter = true)
data class SharedListItem(
    val id: String,
    val text: String,
    val isChecked: Boolean = false,
    val indentLevel: Int = 0,
)

/** The JSON document kept in Google Drive for a live shared checklist. */
@JsonClass(generateAdapter = true)
data class SharedListDocument(
    val format: String = FORMAT,
    val version: Int = 1,
    val title: String = "",
    val updatedAt: Long = 0L,
    val items: List<SharedListItem> = emptyList(),
) {
    companion object {
        const val FORMAT = "mykeep-shared-list"
    }
}

/**
 * Three-way merge for shared checklists.
 *
 * `base` is the list both sides agreed on at the last sync, `local` is this phone's list now and
 * `remote` is what is in Drive now. Each side's changes since `base` are kept:
 * an item changed on only one side takes that side's version; an item changed on both sides
 * keeps each side's changed fields (this phone wins when both changed the same field);
 * an item deleted on one side stays deleted unless the other side edited it; new items from
 * both sides are kept, local ones placed after the item they followed on this phone.
 */
object SharedChecklistMerge {

    fun mergeItems(
        base: List<SharedListItem>,
        local: List<SharedListItem>,
        remote: List<SharedListItem>,
    ): List<SharedListItem> {
        val baseById = base.associateBy { it.id }
        val localById = local.associateBy { it.id }
        val remoteById = remote.associateBy { it.id }

        val result = mutableListOf<SharedListItem>()
        for (r in remote) {
            val b = baseById[r.id]
            val l = localById[r.id]
            when {
                l != null -> result.add(mergeItem(b, l, r))
                // Deleted on this phone: drop it unless the other side changed it meanwhile.
                b != null -> if (r != b) result.add(r)
                // Added on the other side.
                else -> result.add(r)
            }
        }

        val placed = result.mapTo(mutableSetOf()) { it.id }
        local.forEachIndexed { index, l ->
            if (l.id in remoteById) return@forEachIndexed
            val b = baseById[l.id]
            // Deleted on the other side: keep only if this phone edited it since.
            if (b != null && l == b) return@forEachIndexed
            val anchor = (index - 1 downTo 0)
                .map { local[it].id }
                .firstOrNull { it in placed }
            val insertAt = if (anchor == null) 0 else result.indexOfFirst { it.id == anchor } + 1
            result.add(insertAt, l)
            placed.add(l.id)
        }
        return result
    }

    fun mergeText(base: String, local: String, remote: String): String = when {
        local == base -> remote
        remote == base -> local
        else -> local
    }

    private fun mergeItem(base: SharedListItem?, local: SharedListItem, remote: SharedListItem): SharedListItem {
        if (base == null || local == remote) return local
        if (local == base) return remote
        if (remote == base) return local
        return SharedListItem(
            id = local.id,
            text = if (local.text != base.text) local.text else remote.text,
            isChecked = if (local.isChecked != base.isChecked) local.isChecked else remote.isChecked,
            indentLevel = if (local.indentLevel != base.indentLevel) local.indentLevel else remote.indentLevel,
        )
    }

    /** Pulls a Drive file id out of a Drive link, or returns the input if it already is an id. */
    fun parseDriveFileId(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        val patterns = listOf(
            Regex("""/file/d/([A-Za-z0-9_-]{10,})"""),
            Regex("""[?&]id=([A-Za-z0-9_-]{10,})"""),
            Regex("""/d/([A-Za-z0-9_-]{10,})"""),
        )
        patterns.forEach { p -> p.find(trimmed)?.let { return it.groupValues[1] } }
        return if (Regex("""[A-Za-z0-9_-]{10,}""").matches(trimmed)) trimmed else null
    }

    fun driveLinkFor(fileId: String): String = "https://drive.google.com/file/d/$fileId/view"
}
