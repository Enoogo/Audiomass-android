package io.github.enoogo.audiomass

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

class RecorderWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val intent=Intent().setClassName(context,context.packageName+".QuickRecord")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val click=PendingIntent.getActivity(context,1,intent,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val views=RemoteViews(context.packageName,R.layout.record_action)
        views.setOnClickPendingIntent(R.id.record_action,click)
        manager.updateAppWidget(ids,views)
    }
}
