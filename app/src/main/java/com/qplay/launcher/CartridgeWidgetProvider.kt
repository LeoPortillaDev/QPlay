package com.qplay.launcher

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.RemoteViews

class CartridgeWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { updateWidget(context, manager, it) }
    }

    companion object {
        private const val PREFS = "qplay_library"

        @JvmStatic
        fun refreshAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, CartridgeWidgetProvider::class.java))
            ids.forEach { updateWidget(context, manager, it) }
        }

        fun updateWidget(context: Context, manager: AppWidgetManager, widgetId: Int) {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val key = prefs.getString("widget_game_key_$widgetId", null)
            val savedTitle = prefs.getString("widget_game_title_$widgetId", "Escolher jogo") ?: "Escolher jogo"
            val title = if (key.isNullOrBlank()) savedTitle else prefs.getString("edit_name_$key", savedTitle) ?: savedTitle
            val savedCover = prefs.getString("widget_game_cover_$widgetId", null)
            val cover = if (key.isNullOrBlank()) savedCover else prefs.getString("cover_$key", savedCover) ?: savedCover
            val views = RemoteViews(context.packageName, R.layout.widget_cartridge)

            views.setTextViewText(R.id.cartridge_header, "NINTENDO\nSWITCH")
            views.setTextViewText(R.id.cartridge_title, title)

            val bitmap = runCatching {
                if (cover.isNullOrBlank()) null
                else context.contentResolver.openInputStream(Uri.parse(cover))?.use {
                    BitmapFactory.decodeStream(it)
                }
            }.getOrNull()

            if (bitmap != null) {
                views.setImageViewBitmap(R.id.cartridge_cover, bitmap)
            } else {
                views.setImageViewResource(R.id.cartridge_cover, android.R.drawable.ic_menu_gallery)
            }

            if (!key.isNullOrBlank()) {
                val launch = Intent(context, MainActivity::class.java).apply {
                    putExtra("widget_game_key", key)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                val pending = PendingIntent.getActivity(
                    context, widgetId, launch,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.cartridge_root, pending)
            } else {
                val open = PendingIntent.getActivity(
                    context, widgetId,
                    Intent(context, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.cartridge_root, open)
            }
            manager.updateAppWidget(widgetId, views)
        }
    }
}
