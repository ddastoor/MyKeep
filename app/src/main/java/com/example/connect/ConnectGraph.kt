package com.example.connect

import android.content.Context
import com.example.data.local.MyKeepDatabase
import com.example.data.repository.NotesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Shared objects for receivers and services that run without the main activity. */
object ConnectGraph {
    /** Work that should outlive a screen, such as a Markdown export started when the app goes to the background. */
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun repository(context: Context): NotesRepository =
        NotesRepository(MyKeepDatabase.getInstance(context.applicationContext).dao())
}
