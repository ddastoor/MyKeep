package com.example.wear

import android.content.Context
import android.net.Uri
import com.example.wearprotocol.WearChecklist
import com.example.wearprotocol.WearCodec
import com.example.wearprotocol.WearCommand
import com.example.wearprotocol.WearPaths
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.PutDataRequest
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.tasks.await
import java.util.UUID

/** The watch's copy of the phone's checklists, and the way changes go back to the phone. */
class WatchData(context: Context) : DataClient.OnDataChangedListener {
    private val appContext = context.applicationContext
    private val dataClient = Wearable.getDataClient(appContext)

    /** Null while loading. */
    private val _checklists = MutableStateFlow<List<WearChecklist>?>(null)
    val checklists: StateFlow<List<WearChecklist>?> = _checklists.asStateFlow()

    private val _phoneConnected = MutableStateFlow(true)
    val phoneConnected: StateFlow<Boolean> = _phoneConnected.asStateFlow()

    fun start() {
        dataClient.addListener(this)
    }

    fun stop() {
        dataClient.removeListener(this)
    }

    /** Reads the last checklists the phone sent, then asks the phone for fresh ones. */
    suspend fun refresh() {
        runCatching {
            val uri = Uri.Builder().scheme(PutDataRequest.WEAR_URI_SCHEME).path(WearPaths.CHECKLISTS_PATH).build()
            val buffer = dataClient.getDataItems(uri).await()
            try {
                val payload = buffer.firstOrNull()?.let { DataMapItem.fromDataItem(it).dataMap.getString(WearPaths.KEY_PAYLOAD) }
                _checklists.value = payload?.let { WearCodec.decodeChecklists(it) } ?: _checklists.value ?: emptyList()
            } finally {
                buffer.release()
            }
        }.onFailure { if (_checklists.value == null) _checklists.value = emptyList() }
        _phoneConnected.value = runCatching { Wearable.getNodeClient(appContext).connectedNodes.await().isNotEmpty() }.getOrDefault(false)
        send(WearCommand.RequestSync)
    }

    override fun onDataChanged(events: DataEventBuffer) {
        events.forEach { event ->
            if (event.type == DataEvent.TYPE_CHANGED && event.dataItem.uri.path == WearPaths.CHECKLISTS_PATH) {
                DataMapItem.fromDataItem(event.dataItem).dataMap.getString(WearPaths.KEY_PAYLOAD)?.let {
                    _checklists.value = WearCodec.decodeChecklists(it)
                }
            }
        }
    }

    /**
     * Queues a command for the phone. It's stored as a data item, so it reaches the phone
     * even if the phone is out of range right now.
     */
    suspend fun send(command: WearCommand): Boolean = runCatching {
        val request = PutDataMapRequest.create(WearPaths.COMMAND_PREFIX + UUID.randomUUID()).apply {
            dataMap.putString(WearPaths.KEY_PAYLOAD, WearCodec.encodeCommand(command))
            dataMap.putLong("at", System.currentTimeMillis())
        }.asPutDataRequest().setUrgent()
        dataClient.putDataItem(request).await()
        true
    }.getOrDefault(false)

    suspend fun toggle(listId: String, itemId: String, checked: Boolean) {
        // Show the tick straight away; the phone's next update confirms it.
        _checklists.update { lists ->
            lists?.map { l ->
                if (l.id != listId) l else l.copy(items = l.items.map { if (it.id == itemId) it.copy(checked = checked) else it })
            }
        }
        send(WearCommand.Toggle(listId, itemId, checked))
    }
}
