package com.example.domain

import android.content.Context
import android.os.Build
import android.provider.Settings

/** This phone's name in the activity log and in sync conflicts: the name set in Settings, else the model. */
object DeviceName {
    @Volatile
    var current: String = fallback()
        private set

    fun init(context: Context) {
        current = runCatching { Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME) }
            .getOrNull()?.trim()?.takeIf { it.isNotEmpty() } ?: fallback()
    }

    fun fallback(): String {
        val model = Build.MODEL?.trim().orEmpty()
        val maker = Build.MANUFACTURER?.trim().orEmpty()
        return when {
            model.isEmpty() -> "Android phone"
            maker.isEmpty() || model.startsWith(maker, ignoreCase = true) || maker.equals("Google", true) -> model
            else -> "${maker.replaceFirstChar { it.uppercase() }} $model"
        }
    }
}
