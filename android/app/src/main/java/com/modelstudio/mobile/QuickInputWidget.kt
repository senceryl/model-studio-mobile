package com.modelstudio.mobile

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

internal const val QUICK_INPUT = "com.modelstudio.mobile.QUICK_INPUT"

internal fun quickInputIntent(context: Context): PendingIntent = PendingIntent.getActivity(
    context, 7709,
    Intent(context, MainActivity::class.java).setAction(QUICK_INPUT)
        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
)

class QuickInputWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val views = RemoteViews(context.packageName, R.layout.quick_input).apply {
            setOnClickPendingIntent(R.id.quick_chat, quickInputIntent(context))
            setTextViewText(R.id.quick_label, uiText("Mesaj yazın veya / komut girin"))
        }
        manager.updateAppWidget(ids, views)
    }
}
