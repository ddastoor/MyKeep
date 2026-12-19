package com.example.connect.places

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/** Saved places and note links, kept in a small JSON file in the app's private storage. */
class PlacesStore private constructor(private val file: File) {

    private val _data = MutableStateFlow(load())
    val data: StateFlow<PlacesData> = _data.asStateFlow()

    private fun load(): PlacesData =
        if (file.isFile) PlacesData.fromJson(file.readText()) else PlacesData()

    @Synchronized
    fun update(transform: (PlacesData) -> PlacesData): PlacesData {
        val next = transform(_data.value)
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(next.toJson())
        if (!tmp.renameTo(file)) {
            file.writeText(next.toJson())
            tmp.delete()
        }
        _data.value = next
        return next
    }

    fun addPlace(place: SavedPlace) = update { it.copy(places = it.places + place) }

    fun removePlace(placeId: String) = update { d ->
        d.copy(places = d.places.filterNot { it.id == placeId }, links = d.links.filterNot { it.placeId == placeId })
    }

    fun link(link: PlaceLink) = update { d -> if (link in d.links) d else d.copy(links = d.links + link) }

    fun unlink(link: PlaceLink) = update { d -> d.copy(links = d.links - link) }

    /** Drops links to notes that no longer exist. */
    fun pruneLinks(existingNoteIds: Set<String>) = update { d -> d.copy(links = d.links.filter { it.noteId in existingNoteIds }) }

    companion object {
        @Volatile
        private var instance: PlacesStore? = null

        fun get(context: Context): PlacesStore = instance ?: synchronized(this) {
            instance ?: PlacesStore(File(context.applicationContext.filesDir, "places.json")).also { instance = it }
        }
    }
}
