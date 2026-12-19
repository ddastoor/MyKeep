package com.example.capture

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.widget.RemoteViews
import com.example.R

/** Home-screen widget with one-tap buttons for a new note, a checklist, or text from a photo. */
class QuickCaptureWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id ->
            appWidgetManager.updateAppWidget(id, buildViews(context))
        }
    }

    companion object {
        fun buildViews(context: Context): RemoteViews =
            RemoteViews(context.packageName, R.layout.widget_quick_capture).apply {
                setOnClickPendingIntent(
                    R.id.widget_new_note,
                    QuickCapture.pendingIntent(context, QuickCapture.ACTION_NEW_NOTE),
                )
                setOnClickPendingIntent(
                    R.id.widget_new_checklist,
                    QuickCapture.pendingIntent(context, QuickCapture.ACTION_NEW_CHECKLIST),
                )
                setOnClickPendingIntent(
                    R.id.widget_text_from_photo,
                    QuickCapture.pendingIntent(context, QuickCapture.ACTION_TEXT_FROM_PHOTO),
                )
            }
    }
}
