package com.qplay.launcher

import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.documentfile.provider.DocumentFile

class CartridgeWidgetConfigActivity : Activity() {
    private data class GameChoice(
        val key: String,
        val title: String,
        val cover: String?
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val widgetId = intent?.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            setResult(RESULT_CANCELED)
            finish()
            return
        }

        val prefs = getSharedPreferences("qplay_library", MODE_PRIVATE)
        val choices = loadChoices()
        if (choices.isEmpty()) {
            Toast.makeText(this, "Adicione jogos à biblioteca do Switch primeiro.", Toast.LENGTH_LONG).show()
            setResult(RESULT_CANCELED)
            finish()
            return
        }

        AlertDialog.Builder(this)
            .setTitle("Escolha o jogo do cartucho")
            .setItems(choices.map { it.title }.toTypedArray()) { _, index ->
                val game = choices[index]
                prefs.edit()
                    .putString("widget_game_key_$widgetId", game.key)
                    .putString("widget_game_title_$widgetId", game.title)
                    .putString("widget_game_cover_$widgetId", game.cover)
                    .apply()

                CartridgeWidgetProvider.updateWidget(
                    this,
                    AppWidgetManager.getInstance(this),
                    widgetId
                )
                setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
                finish()
            }
            .setOnCancelListener {
                setResult(RESULT_CANCELED)
                finish()
            }
            .show()
    }

    private fun loadChoices(): List<GameChoice> {
        val prefs = getSharedPreferences("qplay_library", MODE_PRIVATE)
        val result = mutableListOf<GameChoice>()

        val selectedApps = prefs.getStringSet("selected_apps", emptySet()).orEmpty()
        selectedApps.forEach { pkg ->
            val title = runCatching {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
            }.getOrNull() ?: return@forEach
            result += GameChoice(
                key = pkg,
                title = prefs.getString("edit_name_$pkg", title) ?: title,
                cover = prefs.getString("cover_$pkg", null)
            )
        }

        val folder = prefs.getString("rom_folder_uri", null)?.let(android.net.Uri::parse)
        if (folder != null) {
            runCatching {
                val root = DocumentFile.fromTreeUri(this, folder) ?: return@runCatching
                collectFiles(root, result, 0)
            }
        }

        return result.distinctBy { it.key }.sortedBy { it.title.lowercase() }
    }

    private fun collectFiles(
        folder: DocumentFile,
        output: MutableList<GameChoice>,
        depth: Int
    ) {
        if (depth > 5 || output.size >= 500) return
        folder.listFiles().forEach { file ->
            if (file.isDirectory) {
                collectFiles(file, output, depth + 1)
            } else {
                val extension = file.name?.substringAfterLast('.', "")?.lowercase().orEmpty()
                if (extension in setOf("nup", "nsp", "xci")) {
                    val key = file.uri.toString()
                    val baseName = file.name?.substringBeforeLast('.')?.replace('_', ' ')
                        ?: "Jogo"
                    val prefs = getSharedPreferences("qplay_library", MODE_PRIVATE)
                    output += GameChoice(
                        key = key,
                        title = prefs.getString("edit_name_$key", baseName) ?: baseName,
                        cover = prefs.getString("cover_$key", null)
                    )
                }
            }
        }
    }
}
