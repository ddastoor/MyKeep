package com.example.connect.places

import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Kinds of place, with words that tell MyKeep which notes belong there. */
enum class PlaceCategory(val label: String, val keywords: List<String>) {
    GROCERY(
        "Grocery store",
        listOf("grocery", "groceries", "shopping list", "supermarket", "food shop", "produce", "market", "costco", "trader joe", "whole foods", "aldi", "lidl", "tesco", "kroger", "safeway"),
    ),
    PHARMACY("Pharmacy", listOf("pharmacy", "prescription", "medicine", "medication", "meds", "drugstore", "chemist", "cvs", "walgreens")),
    HARDWARE("Hardware store", listOf("hardware", "diy", "home depot", "lowe's", "lowes", "ikea", "tools", "paint", "repairs")),
    GYM("Gym", listOf("gym", "workout", "exercise", "training", "fitness")),
    HOME("Home", listOf("at home", "home to-do", "chores", "house")),
    WORK("Work", listOf("work", "office", "meeting", "standup")),
    OTHER("Other place", emptyList());
}

data class SavedPlace(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val category: PlaceCategory,
    val address: String,
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Float = 150f,
) {
    val geofenceId: String get() = PlaceGeofences.ID_PREFIX + id
}

/**
 * A note shown on arrival. [placeId] links it to one place; [category] links it to every place
 * of that kind ("any grocery store").
 */
data class PlaceLink(val noteId: String, val placeId: String? = null, val category: PlaceCategory? = null)

data class PlacesData(val places: List<SavedPlace> = emptyList(), val links: List<PlaceLink> = emptyList()) {

    fun toJson(): String = JSONObject()
        .put("version", 1)
        .put("places", JSONArray().apply {
            places.forEach {
                put(
                    JSONObject()
                        .put("id", it.id).put("name", it.name).put("category", it.category.name)
                        .put("address", it.address).put("lat", it.latitude).put("lng", it.longitude)
                        .put("radius", it.radiusMeters.toDouble())
                )
            }
        })
        .put("links", JSONArray().apply {
            links.forEach { l ->
                put(JSONObject().put("noteId", l.noteId).apply {
                    l.placeId?.let { put("placeId", it) }
                    l.category?.let { put("category", it.name) }
                })
            }
        })
        .toString()

    companion object {
        fun fromJson(json: String): PlacesData = runCatching {
            val root = JSONObject(json)
            val places = root.optJSONArray("places") ?: JSONArray()
            val links = root.optJSONArray("links") ?: JSONArray()
            PlacesData(
                places = (0 until places.length()).mapNotNull { i ->
                    val o = places.getJSONObject(i)
                    runCatching {
                        SavedPlace(
                            id = o.getString("id"),
                            name = o.getString("name"),
                            category = runCatching { PlaceCategory.valueOf(o.getString("category")) }.getOrDefault(PlaceCategory.OTHER),
                            address = o.optString("address"),
                            latitude = o.getDouble("lat"),
                            longitude = o.getDouble("lng"),
                            radiusMeters = o.optDouble("radius", 150.0).toFloat(),
                        )
                    }.getOrNull()
                },
                links = (0 until links.length()).mapNotNull { i ->
                    val o = links.getJSONObject(i)
                    val noteId = o.optString("noteId").ifBlank { return@mapNotNull null }
                    val placeId = o.optString("placeId").ifBlank { null }
                    val category = o.optString("category").ifBlank { null }
                        ?.let { runCatching { PlaceCategory.valueOf(it) }.getOrNull() }
                    if (placeId == null && category == null) null else PlaceLink(noteId, placeId, category)
                },
            )
        }.getOrDefault(PlacesData())
    }
}

/** What to show on arrival at a place. */
data class ArrivalNote(val details: NoteWithDetails, val reason: String) {
    val openItems: List<String>
        get() = details.sortedChecklist.filterNot { it.isChecked }.map { it.text }
}

object PlaceMatcher {

    /** Lower-cased title, tags and first lines of a note, for keyword matching. */
    private fun searchableText(details: NoteWithDetails): String =
        buildString {
            append(details.note.title).append(' ')
            details.tags.forEach { append(it.name).append(' ') }
        }.lowercase()

    /** Guesses the kind of place a note belongs to from its title and tags, or null. */
    fun suggestCategory(details: NoteWithDetails): PlaceCategory? {
        val text = searchableText(details)
        return PlaceCategory.entries
            .filter { it != PlaceCategory.OTHER }
            .firstOrNull { cat -> cat.keywords.any { kw -> containsWord(text, kw) } }
    }

    private fun containsWord(text: String, keyword: String): Boolean =
        Regex("(^|[^\\p{L}])" + Regex.escape(keyword) + "($|[^\\p{L}])").containsMatchIn(text)

    private fun hasSomethingToDo(details: NoteWithDetails): Boolean =
        if (details.note.noteType == NoteType.CHECKLIST || details.checklistItems.isNotEmpty()) {
            details.checklistItems.any { !it.isChecked }
        } else {
            details.note.body.isNotBlank() || details.note.title.isNotBlank()
        }

    /**
     * Notes to show when arriving at [place]: notes linked to that place, notes linked to its kind
     * of place, and, with [smartMatching], notes whose title or tags say they belong there
     * (a "Groceries" list at any grocery store). Finished checklists, trashed and archived notes are left out.
     */
    fun notesForArrival(
        place: SavedPlace,
        data: PlacesData,
        notes: List<NoteWithDetails>,
        smartMatching: Boolean,
    ): List<ArrivalNote> {
        val linkedToPlace = data.links.filter { it.placeId == place.id }.map { it.noteId }.toSet()
        val linkedToCategory = data.links.filter { it.category == place.category }.map { it.noteId }.toSet()
        // A note explicitly linked to some other place or kind of place shouldn't also pop up here by keyword.
        val explicitlyElsewhere = data.links.map { it.noteId }.toSet()

        return notes
            .filter { !it.note.isTrashed && !it.note.isArchived && hasSomethingToDo(it) }
            .mapNotNull { d ->
                when {
                    d.note.id in linkedToPlace -> ArrivalNote(d, "Linked to ${place.name}")
                    d.note.id in linkedToCategory -> ArrivalNote(d, "Linked to every ${place.category.label.lowercase()}")
                    smartMatching && place.category != PlaceCategory.OTHER &&
                        d.note.id !in explicitlyElsewhere && suggestCategory(d) == place.category ->
                        ArrivalNote(d, "Looks like a ${place.category.label.lowercase()} note")
                    else -> null
                }
            }
            .sortedWith(compareByDescending<ArrivalNote> { it.details.note.isPinned }.thenByDescending { it.details.note.updatedAt })
    }
}
