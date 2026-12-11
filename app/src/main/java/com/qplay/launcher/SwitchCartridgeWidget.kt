package com.qplay.launcher

import android.app.Activity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.RemoteViews
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.max
import kotlin.math.min

private const val WIDGET_PREFS = "qplay_library"
private const val EXTRA_GAME_KEY = "switch_widget_game_key"

class SwitchCartridgeWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { updateOne(context, manager, it) }
    }

    companion object {
        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, SwitchCartridgeWidget::class.java))
            ids.forEach { updateOne(context, manager, it) }
        }

        fun updateOne(context: Context, manager: AppWidgetManager, widgetId: Int) {
            val prefs = context.getSharedPreferences(WIDGET_PREFS, Context.MODE_PRIVATE)
            val key = prefs.getString("widget_game_$widgetId", null)
            val views = RemoteViews(context.packageName, R.layout.widget_switch_cartridge)
            if (key.isNullOrBlank()) {
                views.setImageViewBitmap(R.id.cartridge_image, CartridgeArtwork.render(context, "Escolha um jogo", null))
            } else {
                val catalog = readCatalog(prefs)
                val game = (0 until catalog.length()).mapNotNull { catalog.optJSONObject(it) }
                    .firstOrNull { it.optString("key") == key }
                val title = game?.optString("name").orEmpty().ifBlank { "Jogo" }
                val cover = CartridgeArtwork.loadCover(context, key)
                views.setImageViewBitmap(R.id.cartridge_image, CartridgeArtwork.render(context, title, cover))
                val tap = Intent(context, SwitchWidgetLaunchActivity::class.java).apply {
                    putExtra(EXTRA_GAME_KEY, key)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
                }
                val pending = PendingIntent.getActivity(
                    context, widgetId, tap,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.cartridge_image, pending)
            }
            manager.updateAppWidget(widgetId, views)
        }

        private fun readCatalog(prefs: android.content.SharedPreferences): JSONArray =
            runCatching { JSONArray(prefs.getString("widget_catalog", "[]")) }.getOrDefault(JSONArray())
    }
}

private object CartridgeArtwork {
    private const val WIDTH = 420
    private const val HEIGHT = 660

    fun loadCover(context: Context, key: String): Bitmap? {
        val raw = context.getSharedPreferences(WIDGET_PREFS, Context.MODE_PRIVATE).getString("cover_$key", null)
            ?: return null
        return runCatching {
            val uri = Uri.parse(raw)
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
        }.getOrNull()
    }

    fun render(context: Context, title: String, cover: Bitmap?): Bitmap {
        val out = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val body = RectF(13f, 7f, WIDTH - 13f, HEIGHT - 7f)
        p.color = 0xFF050505.toInt()
        canvas.drawRoundRect(body, 35f, 35f, p)
        p.color = 0xFF222222.toInt()
        canvas.drawRoundRect(RectF(23f, 18f, WIDTH - 23f, HEIGHT - 19f), 27f, 27f, p)

        val header = RectF(42f, 42f, WIDTH - 42f, 183f)
        p.color = 0xFFE60012.toInt()
        canvas.drawRoundRect(header, 16f, 16f, p)

        // Logo enviado para a identidade do cartucho.
        val logo = BitmapFactory.decodeResource(context.resources, R.drawable.switch_cartridge_logo)
        if (logo != null) canvas.drawBitmap(logo, null, Rect(58, 62, 158, 162), p)
        p.color = android.graphics.Color.WHITE
        p.textAlign = Paint.Align.LEFT
        p.typeface = Typeface.create("sans-serif", Typeface.BOLD)
        p.textSize = 23f
        canvas.drawText("NINTENDO", 174f, 103f, p)
        p.typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
        p.textSize = 43f
        canvas.drawText("SWITCH", 174f, 151f, p)

        val art = RectF(43f, 196f, WIDTH - 43f, 574f)
        p.color = 0xFF111111.toInt()
        canvas.drawRect(art, p)
        if (cover != null && cover.width > 0 && cover.height > 0) {
            val scale = max(art.width() / cover.width, art.height() / cover.height)
            val w = cover.width * scale
            val h = cover.height * scale
            val dst = RectF(art.centerX() - w / 2f, art.centerY() - h / 2f, art.centerX() + w / 2f, art.centerY() + h / 2f)
            canvas.save()
            val clip = Path().apply { addRect(art, Path.Direction.CW) }
            canvas.clipPath(clip)
            canvas.drawBitmap(cover, null, dst, p)
            canvas.restore()
        } else {
            p.color = 0xFF262626.toInt()
            canvas.drawRect(art, p)
            p.color = 0xFFE60012.toInt()
            p.textAlign = Paint.Align.CENTER
            p.textSize = 42f
            p.typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            canvas.drawText("SWITCH GAME", art.centerX(), art.centerY(), p)
        }

        // Rebaixo e entalhe característicos na base do cartucho.
        p.color = 0xFF080808.toInt()
        canvas.drawRoundRect(RectF(75f, 584f, WIDTH - 75f, 632f), 18f, 18f, p)
        p.color = 0xFF171717.toInt()
        val notch = Path().apply {
            moveTo(174f, 631f); lineTo(210f, 649f); lineTo(246f, 631f); close()
        }
        canvas.drawPath(notch, p)
        p.color = 0xFF3A3A3A.toInt()
        p.style = Paint.Style.STROKE
        p.strokeWidth = 3f
        canvas.drawRoundRect(RectF(25f, 20f, WIDTH - 25f, HEIGHT - 20f), 27f, 27f, p)
        p.style = Paint.Style.FILL
        return out
    }
}

class SwitchWidgetConfigActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        setResult(RESULT_CANCELED)
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }

        window.statusBarColor = 0xFF101014.toInt()
        window.navigationBarColor = 0xFF101014.toInt()
        window.decorView.systemUiVisibility = 0

        val prefs = getSharedPreferences(WIDGET_PREFS, MODE_PRIVATE)
        val catalog = runCatching { JSONArray(prefs.getString("widget_catalog", "[]")) }.getOrDefault(JSONArray())
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(22), dp(20), dp(14))
            setBackgroundColor(0xFF101014.toInt())
        }

        val brand = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        brand.addView(ImageView(this).apply {
            setImageResource(R.drawable.switch_cartridge_logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }, LinearLayout.LayoutParams(dp(42), dp(42)))
        val brandText = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
            addView(TextView(this@SwitchWidgetConfigActivity).apply {
                text = "SWITCH"
                textSize = 12f
                letterSpacing = 0.22f
                setTextColor(0xFFFF4B55.toInt())
                typeface = Typeface.DEFAULT_BOLD
            })
            addView(TextView(this@SwitchWidgetConfigActivity).apply {
                text = "BIBLIOTECA DE JOGOS"
                textSize = 11f
                letterSpacing = 0.12f
                setTextColor(0xFF8E8E98.toInt())
                typeface = Typeface.DEFAULT_BOLD
            })
        }
        brand.addView(brandText)
        root.addView(brand)

        root.addView(TextView(this).apply {
            text = "Escolha seu jogo"
            textSize = 27f
            setTextColor(0xFFFFFFFF.toInt())
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setPadding(0, dp(25), 0, dp(4))
        })
        root.addView(TextView(this).apply {
            text = "Selecione um título para colocar no cartucho da tela inicial."
            textSize = 14f
            setTextColor(0xFF9B9BA5.toInt())
            setPadding(0, 0, 0, dp(18))
        })

        val count = (0 until catalog.length()).count { catalog.optJSONObject(it)?.optString("key").orEmpty().isNotBlank() }
        root.addView(TextView(this).apply {
            text = "$count JOGOS DISPONÍVEIS"
            textSize = 10f
            letterSpacing = 0.14f
            setTextColor(0xFFFF5962.toInt())
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(2), 0, 0, dp(10))
        })

        val scroll = ScrollView(this).apply { isFillViewport = false }
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isFocusable = false
        }
        for (i in 0 until catalog.length()) {
            val item = catalog.optJSONObject(i) ?: continue
            val key = item.optString("key")
            val name = item.optString("name").ifBlank { "Jogo" }
            if (key.isBlank()) continue

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(9), dp(14), dp(9))
                background = cardBackground(false)
                isFocusable = true
                isFocusableInTouchMode = true
                isClickable = true
                contentDescription = "Selecionar $name"
            }
            val cover = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(0xFF292930.toInt())
                clipToOutline = true
                val bitmap = CartridgeArtwork.loadCover(this@SwitchWidgetConfigActivity, key)
                if (bitmap != null) setImageBitmap(bitmap)
            }
            card.addView(cover, LinearLayout.LayoutParams(dp(66), dp(82)))
            val labels = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), 0, dp(8), 0)
            }
            labels.addView(TextView(this).apply {
                text = name
                textSize = 16f
                maxLines = 2
                setTextColor(0xFFF7F7F9.toInt())
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            })
            labels.addView(TextView(this).apply {
                text = "JOGO  •  ADICIONAR AO CARTUCHO"
                textSize = 9f
                letterSpacing = 0.06f
                setTextColor(0xFF8D8D98.toInt())
                setPadding(0, dp(6), 0, 0)
            })
            card.addView(labels, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            card.setOnFocusChangeListener { view, focused ->
                view.background = cardBackground(focused)
            }
            card.setOnClickListener {
                prefs.edit().putString("widget_game_$widgetId", key).apply()
                SwitchCartridgeWidget.updateOne(
                    this@SwitchWidgetConfigActivity,
                    AppWidgetManager.getInstance(this@SwitchWidgetConfigActivity),
                    widgetId
                )
                setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
                finish()
            }
            list.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(104)).apply {
                bottomMargin = dp(9)
            })
        }

        if (list.childCount == 0) {
            list.addView(TextView(this).apply {
                text = "Nenhum jogo encontrado. Abra o Switch e atualize sua biblioteca antes de adicionar um cartucho."
                textSize = 15f
                setTextColor(0xFFB7B7C0.toInt())
                setPadding(dp(4), dp(18), dp(4), dp(18))
            })
        }
        scroll.addView(list)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(TextView(this).apply {
            text = "A  SELECIONAR     B  VOLTAR"
            textSize = 10f
            letterSpacing = 0.08f
            setTextColor(0xFF777781.toInt())
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(2))
        })
        setContentView(root)
        if (list.childCount > 0) list.getChildAt(0).requestFocus()
    }

    private fun cardBackground(focused: Boolean): GradientDrawable =
        GradientDrawable().apply {
            setColor(if (focused) 0xFF302024.toInt() else 0xFF1D1D24.toInt())
            cornerRadius = dp(13).toFloat()
            setStroke(dp(if (focused) 2 else 1), if (focused) 0xFFE60012.toInt() else 0xFF34343D.toInt())
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}

class SwitchWidgetLaunchActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val key = intent.getStringExtra(EXTRA_GAME_KEY).orEmpty()
        val prefs = getSharedPreferences(WIDGET_PREFS, MODE_PRIVATE)
        val catalog = runCatching { JSONArray(prefs.getString("widget_catalog", "[]")) }.getOrDefault(JSONArray())
        val item = (0 until catalog.length()).mapNotNull { catalog.optJSONObject(it) }
            .firstOrNull { it.optString("key") == key }
        if (item == null) { finish(); return }

        // O widget abre este lançador mínimo, nunca a MainActivity do QPlay.
        // O overlay preto do serviço entra antes de iniciar o emulador, evitando o flash da biblioteca.
        window.decorView.systemUiVisibility = (
            android.view.View.SYSTEM_UI_FLAG_FULLSCREEN or
                android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            )
        GameMenuAccessibilityService.instance?.showGameLaunchCover()

        val pkg = item.optString("pkg")
        val uriText = item.optString("uri")
        val fileName = item.optString("fileName")
        try {
            if (pkg.isNotBlank()) {
                val launch = packageManager.getLaunchIntentForPackage(pkg)
                    ?: throw IllegalStateException("O aplicativo do jogo não está instalado.")
                startActivity(launch)
            } else {
                val uri = Uri.parse(uriText)
                val extension = fileName.substringAfterLast('.', "").lowercase()
                if (extension == "nutshell") {
                    val metadata = contentResolver.openInputStream(Uri.parse(uriText))?.bufferedReader()?.use { it.readLines() }
                        ?: throw IllegalStateException("Não foi possível ler a entrada .nutshell do Peanut.")
                    val packageFromEntry = metadata.firstOrNull()
                        ?.takeIf { it.startsWith("Peanuts Native ", ignoreCase = true) }
                        ?.substringAfter("Peanuts Native", "")
                        ?.trim()
                        .orEmpty()
                    val titleId = metadata.getOrNull(1)?.trim()?.takeIf { it.matches(Regex("(?i)[0-9a-f]{16}")) }
                        ?: Regex("\\[([0-9a-fA-F]{16})\\]").find(fileName)?.groupValues?.getOrNull(1)
                        ?: throw IllegalStateException("A entrada .nutshell não contém um Title ID válido.")
                    val targetPackage = packageFromEntry.ifBlank { peanutsPackage(prefs).orEmpty() }
                    if (targetPackage.isBlank()) throw IllegalStateException("Peanut Native não foi encontrado.")
                    val target = ComponentName(targetPackage, "dev.peanuts.launch.LaunchActivity")
                    if (!packageManager.getActivityInfo(target, 0).exported) {
                        throw IllegalStateException("A entrada do Peanut não está disponível para abertura externa.")
                    }
                    startActivity(Intent().apply {
                        component = target
                        putExtra("title_id", titleId)
                        putExtra("run", true)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    })
                    finish()
                    return
                }
                val componentId = when (extension) {
                    "nup" -> prefs.getString("edit_nup_app_$key", "").orEmpty()
                        .ifBlank { prefs.getString("default_nup_app", "").orEmpty() }
                    else -> prefs.getString("edit_emu_$key", "").orEmpty()
                        .ifBlank { prefs.getString("default_emulator", "").orEmpty() }
                }
                // Mesma regra da biblioteca: o emulador escolhido só vale se aceitar este formato
                // (um padrão como Eden/Peanuts não pode receber .wua/.wux/.rvz etc.).
                val selected = componentId.split("/", limit = 2)
                    .takeIf { it.size == 2 && it.all(String::isNotBlank) }
                    ?.let { ComponentName(it[0], it[1]) }
                    ?.takeIf { c ->
                        val known = switchEmulators.firstOrNull { it.pkg == c.packageName && it.activity == c.className }
                        val supported = known?.supportedExtensions ?: setOf("nsp", "xci", "nup")
                        extension in supported
                    }
                val chosen = selected ?: fallbackComponent(extension, prefs)
                    ?: throw IllegalStateException("Nenhum emulador compatível foi encontrado para .$extension.")
                // Se a Activity guardada/montada não existe nesse build (ex.: pacote dev.nxnative.android.peanuts),
                // procura a entrada de frontend real do mesmo app. Quem já abre normalmente não passa por aqui.
                val component = if (runCatching { packageManager.getActivityInfo(chosen, 0) }.isSuccess) chosen
                    else frontendAlias(chosen.packageName) ?: chosen

                val mime = when (extension) {
                    "nsp" -> "application/x-nx-nsp"
                    "xci" -> "application/x-nx-xci"
                    "nup", "wua", "wuhb", "wud", "wux", "rpx", "elf",
                    "gcm", "gcz", "rvz", "wbfs", "ciso", "wia", "wad", "dol", "tgc", "dff", "iso" -> "application/octet-stream"
                    else -> throw IllegalStateException("Formato de jogo não reconhecido.")
                }

                // Só confirma que a Activity existe; quem não aceitar abertura externa falha no startActivity (mensagem abaixo).
                packageManager.getActivityInfo(component, 0)

                val emulator = switchEmulators.firstOrNull {
                    it.pkg == component.packageName && it.activity == component.className
                }
                // Title ID digitado em Personalizar jogo (opcional; útil para .xci, cujo ID não dá para ler do arquivo).
                val manualTitleId = listOf("edit_title_id_$key", "auto_title_id_$key")
                    .map { prefs.getString(it, "").orEmpty() }
                    .firstOrNull { it.matches(Regex("[0-9A-Fa-f]{16}")) }?.uppercase()
                val open = if (PeanutsLaunch.isCherry(this, component.packageName)) {
                    // Cherry Native (.nup/.nsp/.xci): alias de frontend com NEW_TASK + caminho em "game", como a biblioteca.
                    PeanutsLaunch.frontendIntent(this, component.packageName, uri, fileName, withTitleId = extension != "nup", titleIdOverride = manualTitleId)
                } else if (extension in setOf("nsp", "xci") && PeanutsLaunch.isPeanuts(this, component.packageName)) {
                    // Peanuts/Banana: contrato de frontend (alias Launch + extras game/title_id), igual à biblioteca.
                    PeanutsLaunch.frontendIntent(this, component.packageName, uri, fileName, titleIdOverride = manualTitleId)
                } else Intent(emulator?.launchAction ?: Intent.ACTION_VIEW).apply {
                    this.component = component
                    if (emulator?.extraName != null) {
                        putExtra(emulator.extraName, uri.toString())
                    } else {
                        // O Peanut/ Banana Native resolve o arquivo na própria biblioteca.
                        // ACTION_VIEW com URI de armazenamento é o contrato oficial do frontend,
                        // inclusive para NSP/XCI no modo de carregamento direto.
                        setDataAndType(uri, mime)
                    }
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(open)
            }
        } catch (e: Exception) {
            val msg = when (e) {
                is SecurityException -> "O emulador não permite abertura externa deste jogo."
                is android.content.pm.PackageManager.NameNotFoundException -> "O app escolhido não tem uma entrada de abertura para frontends. Escolha outro em Personalizar jogo."
                else -> e.message
            }
            Toast.makeText(this, msg ?: "Não foi possível abrir este jogo.", Toast.LENGTH_LONG).show()
        }
        finish()
    }

    private fun frontendAlias(pkg: String): ComponentName? = runCatching {
        val names = packageManager.getPackageInfo(pkg, android.content.pm.PackageManager.GET_ACTIVITIES)
            .activities.orEmpty().filter { it.exported }.map { it.name }
        (names.firstOrNull { it == "$pkg.Launch" }
            ?: names.firstOrNull { it.endsWith(".Launch") }
            ?: names.firstOrNull { it == "dev.peanuts.launch.LaunchActivity" })
            ?.let { ComponentName(pkg, it) }
    }.getOrNull()

    private fun peanutsPackage(prefs: android.content.SharedPreferences): String? {
        val preferred = prefs.getString("peanuts_pkg", null)
        val installed = packageManager.getInstalledApplications(android.content.pm.PackageManager.GET_META_DATA)
        return installed.firstOrNull { app ->
            val label = runCatching { packageManager.getApplicationLabel(app).toString() }.getOrDefault("")
            app.packageName == preferred ||
                app.packageName in setOf("dev.nxnative.android", "dev.bananative.android", "dev.nxnative.android.play") ||
                label.contains("Peanuts", true) ||
                app.packageName.contains("peanuts", true)
        }?.packageName
    }

    private fun fallbackComponent(extension: String, prefs: android.content.SharedPreferences): ComponentName? {
        if (extension == "nup") {
            val peanuts = peanutsPackage(prefs)
            val candidates = listOfNotNull(peanuts, "dev.nxnative.android", "dev.bananative.android", "dev.nxnative.android.play").distinct()
            return candidates.firstNotNullOfOrNull { pkg ->
                val component = ComponentName(pkg, "$pkg.Launch")
                runCatching { packageManager.getActivityInfo(component, 0); component }.getOrNull()
            }
        }

        // O alias estável do Peanuts Native não aparece na lista fixa switchEmulators.
        // Procurá-lo aqui mantém o widget alinhado à detecção dinâmica da biblioteca principal.
        if (extension == "nsp" || extension == "xci") {
            val peanuts = peanutsPackage(prefs)
            if (!peanuts.isNullOrBlank()) {
                val component = ComponentName(peanuts, "dev.peanuts.launch.LaunchActivity")
                val available = runCatching {
                    packageManager.getActivityInfo(component, 0).exported
                }.getOrDefault(false)
                if (available) return component
            }
        }

        // Mesma ordem da biblioteca: Wii U tenta Fractal e depois Cemu; os demais, o primeiro instalado que aceita o formato.
        val ordered = if (extension in setOf("wua", "wuhb", "wud", "wux", "rpx", "elf", "iso"))
            switchEmulators.sortedBy { when (it.pkg) { "dev.dfd.fractal" -> 0; "info.cemu.cemu" -> 1; else -> 2 } }
        else switchEmulators
        return ordered.firstNotNullOfOrNull { emulator ->
            if (extension !in emulator.supportedExtensions) return@firstNotNullOfOrNull null
            val component = ComponentName(emulator.pkg, emulator.activity)
            runCatching { packageManager.getActivityInfo(component, 0); component }.getOrNull()
        }
    }
}
