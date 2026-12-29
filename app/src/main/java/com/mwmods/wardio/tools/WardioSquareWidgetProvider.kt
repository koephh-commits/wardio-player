package com.mwmods.wardio.tools

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle

/**
 * Dedicated 2x2 square home-screen player widget (Weather-style card).
 * Shares all cover loading, styling, and action wiring with [WardioWidgetProvider], while always
 * rendering with the square [WidgetMode.TALL] layout by default.
 */
class WardioSquareWidgetProvider : WardioWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (appWidgetId in appWidgetIds) {
            updateAppWidget(context, appWidgetManager, appWidgetId, forceSquare = true)
        }
        loadCoverIfNeeded(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == "com.mwmods.wardio.WIDGET_UPDATE") {
            val appWidgetManager = AppWidgetManager.getInstance(context)
            val componentName = ComponentName(context, WardioSquareWidgetProvider::class.java)
            val appWidgetIds = appWidgetManager.getAppWidgetIds(componentName)
            onUpdate(context, appWidgetManager, appWidgetIds)
            return
        }
        super.onReceive(context, intent)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        updateAppWidget(context, appWidgetManager, appWidgetId, forceSquare = true)
    }
}
