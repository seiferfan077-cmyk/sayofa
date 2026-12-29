package com.sayofa.assistant

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/** Home screen widget: 1 tap to summon Sayofa listening immediately. */
class SayofaWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val res = Strings.of(context, Prefs(context))
        for (id in ids) {
            val views = RemoteViews(context.packageName, R.layout.widget_sayofa)
            views.setTextViewText(R.id.widget_label, res.getString(R.string.widget_ask_sayofa))
            val intent = Intent(context, SayofaWidget::class.java).apply { action = ACTION_TAP }
            val pi = PendingIntent.getBroadcast(
                context, id, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, pi)
            manager.updateAppWidget(id, views)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_TAP) {
            val svc = AgentService.instance
            if (svc != null) svc.startSession(listenNow = true)
            else context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    companion object {
        const val ACTION_TAP = "com.sayofa.assistant.WIDGET_TAP"

        fun updateAll(context: Context) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, SayofaWidget::class.java))
            if (ids.isEmpty()) return
            val intent = Intent(context, SayofaWidget::class.java).apply {
                action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
            }
            context.sendBroadcast(intent)
        }
    }
}
