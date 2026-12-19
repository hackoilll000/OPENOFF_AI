package com.example.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.example.MainActivity
import com.example.R

/**
 * Lightweight zero-polling Home Screen widget (updatePeriodMillis=0).
 * Tapping launches LocalVault directly into a new offline chat session.
 */
class LocalVaultWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        appWidgetIds.forEach { appWidgetId ->
            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                action = ACTION_NEW_CHAT
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            val openModelsIntent = Intent(context, MainActivity::class.java).apply {
                action = ACTION_OPEN_MODELS
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            val launchPending = PendingIntent.getActivity(context, appWidgetId, openAppIntent, flags)
            val modelsPending = PendingIntent.getActivity(context, appWidgetId + 10_000, openModelsIntent, flags)

            val views = RemoteViews(context.packageName, R.layout.widget_localvault).apply {
                setOnClickPendingIntent(R.id.widget_root, launchPending)
                setOnClickPendingIntent(R.id.widget_cta, launchPending)
                setOnClickPendingIntent(R.id.widget_title, modelsPending)
            }
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }

    companion object {
        const val ACTION_NEW_CHAT = "com.example.action.NEW_CHAT"
        const val ACTION_OPEN_MODELS = "com.example.action.OPEN_MODELS"
        const val ACTION_QUICK_VOICE = "com.example.action.QUICK_VOICE"
    }
}
