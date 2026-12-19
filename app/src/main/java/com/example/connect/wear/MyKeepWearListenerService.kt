package com.example.connect.wear

import com.example.connect.ConnectGraph
import com.example.wearprotocol.WearCodec
import com.example.wearprotocol.WearCommand
import com.example.wearprotocol.WearPaths
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await

/** Receives ticks, new items and dictated notes from the MyKeep watch app, even when the phone app is closed. */
class MyKeepWearListenerService : WearableListenerService() {

    override fun onDataChanged(dataEvents: DataEventBuffer) {
        // Copy what we need before the buffer is released.
        val commands = dataEvents
            .filter { it.type == DataEvent.TYPE_CHANGED && it.dataItem.uri.path.orEmpty().startsWith(WearPaths.COMMAND_PREFIX) }
            .map { event ->
                val payload = DataMapItem.fromDataItem(event.dataItem).dataMap.getString(WearPaths.KEY_PAYLOAD)
                event.dataItem.uri to payload?.let { WearCodec.decodeCommand(it) }
            }
        if (commands.isEmpty()) return

        // This callback runs on a background thread; blocking here keeps the service alive until we're done.
        runBlocking {
            val repository = ConnectGraph.repository(applicationContext)
            val dataClient = Wearable.getDataClient(applicationContext)
            var forcePublish = false
            commands.forEach { (uri, command) ->
                if (command != null) {
                    runCatching { WearBridge.apply(repository, command) }
                    if (command == WearCommand.RequestSync) forcePublish = true
                }
                runCatching { dataClient.deleteDataItems(uri).await() }
            }
            WearBridge.publish(applicationContext, repository.getAllNotesOnce(), force = forcePublish)
        }
    }
}
