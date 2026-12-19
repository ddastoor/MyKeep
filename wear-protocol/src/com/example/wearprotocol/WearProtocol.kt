package com.example.wearprotocol

import org.json.JSONArray
import org.json.JSONObject

/**
 * The messages the phone app and the Wear OS app exchange over the Wearable Data Layer.
 * This file is compiled into both apps (see the `wear-protocol` source folder).
 *
 * - The phone publishes the checklists at [CHECKLISTS_PATH].
 * - The watch writes each command as its own data item under [COMMAND_PREFIX]; the phone
 *   applies it and deletes the item. Data items wait while the phone is out of reach.
 */
object WearPaths {
    const val CHECKLISTS_PATH = "/mykeep/checklists"
    const val COMMAND_PREFIX = "/mykeep/cmd/"
    const val KEY_PAYLOAD = "payload"
}

data class WearItem(val id: String, val text: String, val checked: Boolean, val indent: Int = 0)

data class WearChecklist(
    val id: String,
    val title: String,
    val colorKey: String,
    val pinned: Boolean,
    val items: List<WearItem>,
) {
    val openCount: Int get() = items.count { !it.checked }
}

sealed interface WearCommand {
    data class Toggle(val noteId: String, val itemId: String, val checked: Boolean) : WearCommand
    data class AddItem(val noteId: String, val text: String) : WearCommand
    data class NewNote(val text: String) : WearCommand
    data object RequestSync : WearCommand
}

object WearCodec {

    fun encodeChecklists(lists: List<WearChecklist>, generatedAt: Long): String = JSONObject()
        .put("v", 1)
        .put("at", generatedAt)
        .put("lists", JSONArray().apply {
            lists.forEach { l ->
                put(
                    JSONObject().put("id", l.id).put("title", l.title).put("color", l.colorKey).put("pinned", l.pinned)
                        .put("items", JSONArray().apply {
                            l.items.forEach { i ->
                                put(JSONObject().put("id", i.id).put("t", i.text).put("c", i.checked).put("in", i.indent))
                            }
                        })
                )
            }
        })
        .toString()

    fun decodeChecklists(json: String): List<WearChecklist> = runCatching {
        val arr = JSONObject(json).getJSONArray("lists")
        (0 until arr.length()).map { n ->
            val o = arr.getJSONObject(n)
            val items = o.getJSONArray("items")
            WearChecklist(
                id = o.getString("id"),
                title = o.optString("title"),
                colorKey = o.optString("color", "DEFAULT"),
                pinned = o.optBoolean("pinned"),
                items = (0 until items.length()).map { k ->
                    val i = items.getJSONObject(k)
                    WearItem(i.getString("id"), i.optString("t"), i.optBoolean("c"), i.optInt("in"))
                },
            )
        }
    }.getOrDefault(emptyList())

    fun encodeCommand(command: WearCommand): String = when (command) {
        is WearCommand.Toggle -> JSONObject().put("type", "toggle").put("note", command.noteId).put("item", command.itemId).put("checked", command.checked)
        is WearCommand.AddItem -> JSONObject().put("type", "add_item").put("note", command.noteId).put("text", command.text)
        is WearCommand.NewNote -> JSONObject().put("type", "new_note").put("text", command.text)
        WearCommand.RequestSync -> JSONObject().put("type", "sync")
    }.toString()

    fun decodeCommand(json: String): WearCommand? = runCatching {
        val o = JSONObject(json)
        when (o.getString("type")) {
            "toggle" -> WearCommand.Toggle(o.getString("note"), o.getString("item"), o.getBoolean("checked"))
            "add_item" -> WearCommand.AddItem(o.getString("note"), o.getString("text"))
            "new_note" -> WearCommand.NewNote(o.getString("text"))
            "sync" -> WearCommand.RequestSync
            else -> null
        }
    }.getOrNull()
}
