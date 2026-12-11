package com.qplay.launcher

import android.content.ComponentName
import android.content.Intent
import android.app.PendingIntent
import android.content.pm.PackageInstaller
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.app.ActivityManager
import android.util.LruCache
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.SoundEffectConstants
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Accessibility
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.documentfile.provider.DocumentFile
import com.qplay.launcher.ui.ButtonHint
import com.qplay.launcher.ui.KeyboardRequest
import com.qplay.launcher.ui.LocalSwitchKeyboard
import com.qplay.launcher.ui.LocalUiSound
import com.qplay.launcher.ui.QPlayTheme
import com.qplay.launcher.ui.SwitchAvatar
import com.qplay.launcher.ui.SwitchBottomBar
import com.qplay.launcher.ui.SwitchCircleButton
import com.qplay.launcher.ui.SwitchColors
import com.qplay.launcher.ui.SwitchEmptySlot
import com.qplay.launcher.ui.SwitchKeyboard
import com.qplay.launcher.ui.SwitchStatusBar
import com.qplay.launcher.ui.SwitchTileFrame
import com.qplay.launcher.ui.gamepadA
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject
import org.json.JSONArray

private data class NupGame(val name: String, val uri: Uri, val fileName: String)
private data class NupHandler(
    val label: String,
    val pkg: String,
    val activity: String,
    val mimeType: String?
) {
    val id: String get() = "$pkg/$activity"
}

/**
 * Um item da fileira de jogos: arquivo .nup (via Peanuts) ou app Android instalado.
 * [key] é a chave usada nas preferências (uri do arquivo ou nome do pacote) — mantida igual às versões
 * anteriores para não perder nomes, capas, favoritos e grupos já salvos.
 */
private data class Entry(val key: String, val name: String, val pkg: String? = null, val nup: NupGame? = null)

private enum class Screen { Home, Apps, Settings, Edit, Covers }

/*
 * Medidas da tela inicial: todas são frações da ALTURA da tela ("u"), tiradas de um
 * print da tela inicial do Switch. Assim o layout mantém a proporção em qualquer aparelho.
 */
private const val AVATAR_SIZE = 0.083f
private const val AVATAR_X = 0.083f
private const val AVATAR_Y = 0.048f
private const val STATUS_TOP = 0.062f
private const val STATUS_END = 0.094f
private const val TILE_SIZE = 0.356f
private const val TILE_TOP = 0.270f
private const val TILE_VIEWPORT_SIDE = 0.120f
private const val TILE_EDGE_INSET = 0.032f
private const val TILE_GAP = 0.019f
private const val CAPTION_TOP = 0.648f
private const val DOCK_TOP = 0.665f
private const val DOCK_DIAMETER = 0.119f
private const val MIN_SLOTS = 8

class MainActivity : ComponentActivity() {
    private var widgetLaunchKey by mutableStateOf<String?>(null)

    companion object {
        // A introdução só deve tocar uma vez por processo; voltar do jogo não é uma nova abertura.
        private var startupIntroShownInProcess = false
    }

    private val peanutsPackages = listOf("dev.nxnative.android", "dev.bananative.android", "dev.nxnative.android.play")
    // Pacotes antigos usados como aliases falsos; nunca podem ser tratados como emuladores.
    private val blockedAliases = setOf("com.antutu.ABenchMark", "com.antutu.benchmark.full", "com.miHoYo.Yuanshen", "com.andromeda.androbench2")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        widgetLaunchKey = intent.getStringExtra("widget_game_key")
        applyImmersive()
        window.navigationBarColor = android.graphics.Color.rgb(235, 235, 235)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        // Cor de destaque escolhida em Configurações > Aparência (formato salvo pelas versões anteriores).
        val prefs = getSharedPreferences("qplay_library", MODE_PRIVATE)
        val savedAccent = runCatching { prefs.getLong("accent_color", 0L) }.getOrDefault(0L)
        if (savedAccent != 0L) SwitchColors.setAccent(Color(savedAccent.toULong()))
        SwitchColors.setDarkMode(prefs.getBoolean("dark_mode", false))
        setContent { QPlayTheme { QPlayApp() } }
    }

    /** Tela cheia de verdade: esconde barra de status e de navegação. */
    @Suppress("DEPRECATION")
    private fun applyImmersive() {
        window.decorView.systemUiVisibility = (android.view.View.SYSTEM_UI_FLAG_FULLSCREEN or
            android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)
    }

    // Seletor de arquivos, teclado e notificações fazem as barras voltarem: reaplica ao recuperar o foco.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersive()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        widgetLaunchKey = intent.getStringExtra("widget_game_key")
    }

    override fun onDestroy() {
        super.onDestroy()
    }

    /* ------------------------------------------------------------------ */
    /* Integração com apps / Peanuts                                        */
    /* ------------------------------------------------------------------ */

    private fun installedApps(): List<InstalledApp> {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val peanuts = peanutsPackage()
        return packageManager.queryIntentActivities(launcher, PackageManager.MATCH_ALL)
            .mapNotNull { it.activityInfo?.applicationInfo }
            .distinctBy { it.packageName }
            .filter { it.packageName != packageName && it.packageName != peanuts }
            .map { InstalledApp(packageManager.getApplicationLabel(it).toString(), it.packageName, it.category == android.content.pm.ApplicationInfo.CATEGORY_GAME, appIcon(it.packageName)) }
            .sortedWith(compareByDescending<InstalledApp> { it.isGame }.thenBy { it.name.lowercase() })
    }

    /**
     * Cherry Native (fork que junta Banana Native/Switch 2 e Peanuts Native/Switch 1). O applicationId depende do build,
     * então é achado pelo nome/pacote e só vale se tiver o alias de frontend exportado (<pacote>.Launch, FRONTENDS.md).
     */
    private fun cherryComponents(): List<ComponentName> =
        packageManager.getInstalledApplications(PackageManager.GET_META_DATA).mapNotNull { app ->
            val label = runCatching { packageManager.getApplicationLabel(app).toString() }.getOrDefault("")
            if (app.packageName == packageName ||
                !(app.packageName.contains("cherry", true) || label.contains("Cherry Native", true))) return@mapNotNull null
            listOf("${app.packageName}.Launch", "dev.peanuts.launch.LaunchActivity")
                .map { ComponentName(app.packageName, it) }
                .firstOrNull { c -> runCatching { packageManager.getActivityInfo(c, 0).exported }.getOrDefault(false) }
        }

    private fun isCherry(pkg: String): Boolean = cherryComponents().any { it.packageName == pkg }

    private fun peanutsPackage(): String? {
        val installed = packageManager.getInstalledApplications(PackageManager.GET_META_DATA)
        return installed.firstOrNull { app ->
            val label = packageManager.getApplicationLabel(app).toString()
            app.packageName != packageName && (app.packageName in peanutsPackages || label.contains("Peanuts", true) || app.packageName.contains("peanuts", true))
        }?.packageName
    }

    private fun playUiTone(tone: Int) {
        val prefs = getSharedPreferences("qplay_library", MODE_PRIVATE)
        if (!prefs.getBoolean("ui_sounds_enabled", true)) return
        val volume = prefs.getInt("ui_sound_volume", 35).coerceIn(0, 100) / 100f
        if (volume <= 0f) return

        // Efeitos originais sintetizados: seno suave, ataque/cauda curtos e sem o timbre
        // quadrado/estridente do ToneGenerator do telefone.
        val sampleRate = 44100
        val durationMs = if (tone == android.media.ToneGenerator.TONE_PROP_ACK) 105 else 48
        val count = sampleRate * durationMs / 1000
        val samples = ShortArray(count)
        val baseHz = if (tone == android.media.ToneGenerator.TONE_PROP_ACK) 1046.5 else 784.0
        for (i in samples.indices) {
            val t = i.toDouble() / sampleRate
            val progress = i.toDouble() / count
            val attack = (progress / 0.12).coerceIn(0.0, 1.0)
            val release = ((1.0 - progress) / 0.30).coerceIn(0.0, 1.0)
            val envelope = kotlin.math.min(attack, release)
            val glide = 1.0 - progress * 0.10
            val fundamental = kotlin.math.sin(2.0 * Math.PI * baseHz * glide * t)
            val harmonic = kotlin.math.sin(2.0 * Math.PI * baseHz * 2.01 * t) * 0.12
            val value = (fundamental + harmonic) * envelope * volume * 0.20
            samples[i] = (value * Short.MAX_VALUE).toInt().toShort()
        }
        runCatching {
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(samples.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            track.write(samples, 0, samples.size)
            track.setVolume(1f)
            track.play()
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                runCatching { track.stop() }
                track.release()
            }, durationMs.toLong() + 45L)
        }
    }

    private fun toast(text: String, long: Boolean = false) {
        android.widget.Toast.makeText(this, text, if (long) android.widget.Toast.LENGTH_LONG else android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun launchAndroidApp(packageName: String) {
        packageManager.getLaunchIntentForPackage(packageName)?.let { startActivity(it) }
    }

    /**
     * Abre o jogo sem forçar parada do emulador nem abrir as Informações do Android.
     * A animação do QPlay já cobre a transição; reiniciar o emulador aqui só acrescentava
     * uma tela intermediária e fazia a abertura parecer um segundo boot.
     */
    private fun startFresh(emulatorPkg: String, intent: Intent, onError: () -> Unit) {
        val prefs = getSharedPreferences("qplay_library", MODE_PRIVATE)
        prefs.edit().putString("last_emulator_pkg", emulatorPkg).apply()
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            prefs.edit().putString("dirty_pkg", emulatorPkg).apply()
        } catch (_: Exception) {
            onError()
        }
    }

    private suspend fun downloadLatestRelease(): Pair<String, File>? = withContext(Dispatchers.IO) {
        val api = URL("https://api.github.com/repos/LeoPortillaDev/QPlay/releases/latest")
        val connection = (api.openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 30000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("User-Agent", "QPlay-Android-Updater")
        }
        try {
            if (connection.responseCode !in 200..299) {
                throw IllegalStateException("Não foi possível consultar as versões no GitHub (${connection.responseCode}).")
            }
            val release = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            val version = release.optString("tag_name").removePrefix("v")
            if (version.isBlank()) throw IllegalStateException("A versão publicada não tem uma etiqueta válida.")
            val current = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
            fun parts(value: String) = value.split(".", "-", "+").map { it.toIntOrNull() ?: 0 }
            val latestParts = parts(version)
            val currentParts = parts(current)
            val max = maxOf(latestParts.size, currentParts.size)
            var newer = false
            for (i in 0 until max) {
                val a = latestParts.getOrElse(i) { 0 }
                val b = currentParts.getOrElse(i) { 0 }
                if (a != b) { newer = a > b; break }
            }
            if (!newer) return@withContext null

            val assets = release.optJSONArray("assets") ?: throw IllegalStateException("A versão publicada não contém arquivos.")
            var apkUrl = ""
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name")
                if (name.endsWith(".apk", true)) {
                    apkUrl = asset.optString("browser_download_url")
                    if (apkUrl.isNotBlank()) break
                }
            }
            if (apkUrl.isBlank()) throw IllegalStateException("Não encontrei o APK nesta versão do GitHub.")
            val file = File(cacheDir, "qplay-update.apk")
            val download = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 60000
                setRequestProperty("User-Agent", "QPlay-Android-Updater")
            }
            try {
                if (download.responseCode !in 200..299) throw IllegalStateException("Falha ao baixar o APK (${download.responseCode}).")
                download.inputStream.use { input -> file.outputStream().use { output -> input.copyTo(output) } }
            } finally { download.disconnect() }
            version to file
        } finally { connection.disconnect() }
    }

    private fun installDownloadedUpdate(apk: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
            toast("Autorize o QPlay a instalar atualizações e toque em Verificar atualização novamente.", long = true)
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        val sessionId = packageManager.packageInstaller.createSession(params)
        packageManager.packageInstaller.openSession(sessionId).use { session ->
            apk.inputStream().use { input ->
                session.openWrite("qplay-update.apk", 0, apk.length()).use { output ->
                    input.copyTo(output)
                    session.fsync(output)
                }
            }
            val resultIntent = Intent(this, MainActivity::class.java).apply {
                action = "com.qplay.launcher.UPDATE_RESULT"
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
            val pending = PendingIntent.getActivity(this, 8172, resultIntent, flags)
            session.commit(pending.intentSender)
        }
    }

    private fun launchNup(game: NupGame, key: String = "") {
        if (!game.fileName.substringAfterLast('.', "").equals("nup", true)) {
            launchSwitchPackage(game, key)
            return
        }
        val handlers = installedNupHandlers()
        val prefs = getSharedPreferences("qplay_library", MODE_PRIVATE)
        val perGameId = if (key.isNotBlank()) prefs.getString("edit_nup_app_$key", "").orEmpty() else ""
        val preferredId = prefs.getString("default_nup_app", "").orEmpty()
        val selectedId = perGameId.ifBlank { preferredId }
        val peanuts = peanutsPackage()
        // Preferência específica do jogo > favorito global > Peanuts.
        val handler = handlers.firstOrNull { it.id == selectedId && selectedId.isNotBlank() }
            ?: handlers.firstOrNull { it.pkg == peanuts }
            ?: handlers.firstOrNull()
        if (handler == null) {
            toast("Nenhum aplicativo compatível com arquivos .NUP foi encontrado.", long = true)
            return
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            component = ComponentName(handler.pkg, handler.activity)
            if (handler.mimeType.isNullOrBlank()) data = game.uri
            else setDataAndType(game.uri, handler.mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startFresh(handler.pkg, intent) {
            toast("${handler.label} não conseguiu abrir este arquivo .NUP.", long = true)
        }
    }

    /**
     * Emuladores conhecidos pelo QPlay: são os únicos usados no modo Automático.
     * Peanuts Native também expõe um alias estável para frontends, separado do alias
     * antigo usado na integração .NUP. O mesmo contrato recebe NSP/XCI quando o
     * carregamento direto está ativado dentro do Peanuts.
     */
    private fun installedSwitchEmulators(): List<SwitchEmulator> {
        val known = switchEmulators.filter { e ->
            runCatching { packageManager.getActivityInfo(ComponentName(e.pkg, e.activity), 0) }.isSuccess
        }.toMutableList()

        val peanutsPkg = peanutsPackage()
        if (!peanutsPkg.isNullOrBlank()) {
            val peanuts = SwitchEmulator(
                "Peanuts Native",
                peanutsPkg,
                "dev.peanuts.launch.LaunchActivity"
            )
            val available = runCatching {
                packageManager.getActivityInfo(ComponentName(peanuts.pkg, peanuts.activity), 0).exported
            }.getOrDefault(false)
            if (available) known.add(peanuts)
        }
        cherryComponents().forEach { c -> known.add(SwitchEmulator("Cherry Native", c.packageName, c.className)) }
        return known.distinctBy { it.pkg }
    }

    /**
     * Emuladores conhecidos aparecem mesmo quando não publicam filtros MIME completos.
     * Outros apps só aparecem quando declaram aceitar exatamente NSP ou XCI.
     */
    private fun installedEmulatorOptions(): List<SwitchEmulator> {
        val known = installedSwitchEmulators()
        val knownPackages = known.map { it.pkg }.toSet()
        val peanuts = peanutsPackage()
        val fileHandlers = listOf(
            "application/x-nx-nsp" to "content://qplay.invalid/game.nsp",
            "application/x-nx-xci" to "content://qplay.invalid/game.xci",
            "*/*" to "content://qplay.invalid/game.nsp"
        ).flatMap { (mime, sampleUri) ->
            val intent = Intent(Intent.ACTION_VIEW)
                .addCategory(Intent.CATEGORY_DEFAULT)
                .setDataAndType(Uri.parse(sampleUri), mime)
            packageManager.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        }

        val otherApps = fileHandlers.mapNotNull { resolve ->
            val activity = resolve.activityInfo ?: return@mapNotNull null
            val filter = resolve.filter
            val pkg = activity.packageName
            val declaredTypes = buildList {
                val iterator = filter?.typesIterator()
                while (iterator != null && iterator.hasNext()) add(iterator.next())
            }
            val exactType = declaredTypes.any {
                it == "application/x-nx-nsp" || it == "application/x-nx-xci"
            }
            // Alguns emuladores aparecem como app de jogo, mas não expõem ResolveInfo.filter.
            // Ainda assim, o handler consultado pelo Android identifica a Activity real.
            val gameCategory = activity.applicationInfo.category == android.content.pm.ApplicationInfo.CATEGORY_GAME
            if ((!exactType && !gameCategory) || pkg == packageName || pkg == peanuts ||
                pkg in knownPackages || pkg in blockedAliases || !activity.exported) return@mapNotNull null
            val label = runCatching {
                packageManager.getApplicationLabel(activity.applicationInfo).toString()
            }.getOrDefault(pkg)
            SwitchEmulator(label, pkg, activity.name)
        }.distinctBy { it.id }.sortedBy { it.label.lowercase() }

        return (known + otherApps).distinctBy { it.pkg }
    }

    /**
     * Para .NUP, manter o Peanuts e também oferecer outros jogos/apps instalados que
     * declarem receber arquivos genéricos. O filtro por categoria de jogo evita leitores
     * de PDF, bancos e aplicativos comuns que aceitam qualquer tipo de arquivo mas não são executores de jogos.
     */
    private fun installedNupHandlers(): List<NupHandler> {
        val result = linkedMapOf<String, NupHandler>()

        // Peanuts e Banana Native são aplicativos separados. Cada build expõe seu próprio
        // alias <applicationId>.Launch para frontends, inclusive quando os dois estão instalados.
        val nupFrontendPackages = listOf(
            "dev.bananative.android" to "Banana Native",
            "dev.nxnative.android" to "Peanuts",
            "dev.nxnative.android.play" to "Peanuts Play"
        )
        nupFrontendPackages.forEach { (pkg, label) ->
            val activity = "$pkg.Launch"
            val valid = runCatching {
                packageManager.getActivityInfo(ComponentName(pkg, activity), 0).exported
            }.getOrDefault(false)
            if (valid) result["$pkg/$activity"] = NupHandler(label, pkg, activity, null)
        }
        cherryComponents().forEach { c -> result["${c.packageName}/${c.className}"] = NupHandler("Cherry Native", c.packageName, c.className, null) }

        // Também exclui qualquer emulador que tenha sido detectado dinamicamente para NSP/XCI.
        // Isso cobre versões/variantes cujo packageId não esteja no cadastro fixo.
        // Peanuts também continua sendo handler NUP: sua presença na lista NSP/XCI
        // não pode removê-lo das opções/favoritos específicos de .NUP.
        val peanuts = peanutsPackage()
        val switchPackages = (
            switchEmulatorPackages +
                installedEmulatorOptions().map { it.pkg }.filter { it != peanuts }
            ).toSet()
        val nupIntents = listOf("application/x-nup", "application/octet-stream", "*/*").map { mime ->
            Intent(Intent.ACTION_VIEW)
                .addCategory(Intent.CATEGORY_DEFAULT)
                .setDataAndType(Uri.parse("content://qplay.invalid/game.nup"), mime)
        }
        nupIntents.flatMap { intent ->
            packageManager.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        }.forEach { resolve ->
            val activity = resolve.activityInfo ?: return@forEach
            val app = activity.applicationInfo
            val pkg = activity.packageName
            // Eden, Citron, Yuzu e qualquer outro emulador NSP/XCI ficam fora da lista NUP.
            if (pkg == packageName || pkg in nupFrontendPackages.map { it.first } || pkg in switchPackages ||
                pkg in blockedAliases || !activity.exported ||
                app.category != android.content.pm.ApplicationInfo.CATEGORY_GAME) return@forEach
            val label = runCatching { packageManager.getApplicationLabel(app).toString() }.getOrDefault(pkg)
            result["$pkg/${activity.name}"] = NupHandler(label, pkg, activity.name, "application/octet-stream")
        }
        return result.values.sortedBy { it.label.lowercase() }
    }

    private fun launchPeanutsNutshell(game: NupGame) {
        val metadata = contentResolver.openInputStream(game.uri)?.bufferedReader()?.use { it.readLines() }
            ?: throw IllegalStateException("Não foi possível ler a entrada .nutshell do Peanut.")
        val packageFromEntry = metadata.firstOrNull()
            ?.takeIf { it.startsWith("Peanuts Native ", ignoreCase = true) }
            ?.substringAfter("Peanuts Native", "")
            ?.trim()
            .orEmpty()
        val titleId = metadata.getOrNull(1)?.trim()?.takeIf { it.matches(Regex("(?i)[0-9a-f]{16}")) }
            ?: Regex("\\[([0-9a-fA-F]{16})\\]").find(game.fileName)?.groupValues?.getOrNull(1)
            ?: throw IllegalStateException("A entrada .nutshell não contém um Title ID válido. Ative a pasta Frontend nas configurações do Peanut.")
        val targetPackage = packageFromEntry.ifBlank { peanutsPackage().orEmpty() }
        if (targetPackage.isBlank()) throw IllegalStateException("Peanut Native não foi encontrado.")
        val component = ComponentName(targetPackage, "dev.peanuts.launch.LaunchActivity")
        val info = packageManager.getActivityInfo(component, 0)
        if (!info.exported) throw IllegalStateException("A entrada do Peanut não está disponível para abertura externa.")
        val open = Intent().apply {
            this.component = component
            putExtra("title_id", titleId)
            putExtra("run", true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startFresh(targetPackage, open) {
            toast("O Peanut Native não conseguiu iniciar este jogo pela entrada da biblioteca.", long = true)
        }
    }

    /** Converte o documento do armazenamento ("primary:ROMs/jogo.nsp") no caminho real do arquivo. */
    private fun documentToFilePath(uri: Uri): String? = runCatching {
        if (uri.authority != "com.android.externalstorage.documents") return null
        val id = android.provider.DocumentsContract.getDocumentId(uri)
        val volume = id.substringBefore(':')
        val rest = id.substringAfter(':', "")
        if (rest.isBlank()) null
        else if (volume.equals("primary", true)) "/storage/emulated/0/$rest"
        else "/storage/$volume/$rest"
    }.getOrNull()

    /**
     * Peanuts/Banana, contrato documentado para frontends (FRONTENDS.md): alias "<pacote>.Launch",
     * ACTION_VIEW, extra "game" com o caminho do arquivo ("a forma mais confiável") e "title_id".
     * Enviar só a URI do .nsp/.xci fazia o app tentar ler o arquivo bruto, sem chaves, e dar
     * "no plain NCA3 header". O jogo precisa já ter sido preparado (Build) dentro do Peanuts.
     */
    /**
     * Lê só a lista de nomes do NSP (cabeçalho PFS0) para achar o Title ID: o arquivo "<RightsID>.tik"
     * tem 32 dígitos hex e os 16 primeiros são o Title ID. Não lê nem decifra o conteúdo do jogo.
     */
    private fun nspTitleId(uri: Uri): String? = runCatching {
        contentResolver.openInputStream(uri)?.use { raw ->
            val input = java.io.DataInputStream(java.io.BufferedInputStream(raw, 65536))
            val head = ByteArray(16)
            input.readFully(head)
            if (String(head, 0, 4, Charsets.US_ASCII) != "PFS0") return@use null
            val bb = java.nio.ByteBuffer.wrap(head).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            val count = bb.getInt(4)
            val strSize = bb.getInt(8)
            if (count !in 1..4096 || strSize !in 1..(1 shl 20)) return@use null
            val entries = ByteArray(count * 24)
            input.readFully(entries)
            val strings = ByteArray(strSize)
            input.readFully(strings)
            val names = String(strings, Charsets.ISO_8859_1).split('\u0000')
            names.firstNotNullOfOrNull { n ->
                Regex("^([0-9a-fA-F]{16})[0-9a-fA-F]{16}\\.tik$").find(n)?.groupValues?.getOrNull(1)?.uppercase()
            }
        }
    }.getOrNull()

    private fun peanutsFrontendIntent(pkg: String, game: NupGame, manualTitleId: String? = null): Intent {
        val alias = ComponentName(pkg, "$pkg.Launch")
        val legacy = ComponentName(pkg, "dev.peanuts.launch.LaunchActivity")
        val target = if (runCatching { packageManager.getActivityInfo(alias, 0) }.isSuccess) alias else legacy
        val path = documentToFilePath(game.uri)
        val titleId = manualTitleId ?: Regex("\\[([0-9a-fA-F]{16})\\]").find(game.fileName)?.groupValues?.getOrNull(1)
            ?: if (game.fileName.endsWith(".nsp", true)) nspTitleId(game.uri) else null
        return Intent(Intent.ACTION_VIEW).apply {
            component = target
            data = game.uri
            if (path != null) putExtra("game", path)
            if (titleId != null) putExtra("title_id", titleId.uppercase())
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    private fun launchSwitchPackage(game: NupGame, key: String = "") {
        val extension = game.fileName.substringAfterLast('.', "").lowercase()
        if (extension == "nutshell") {
            try { launchPeanutsNutshell(game) }
            catch (e: Exception) { toast(e.message ?: "Não foi possível iniciar pelo Peanut Native.", long = true) }
            return
        }
        val mime = when (extension) {
            "nsp" -> "application/x-nx-nsp"
            "xci" -> "application/x-nx-xci"
            "wua", "wuhb", "wud", "wux", "rpx", "elf",
            "gcm", "gcz", "rvz", "wbfs", "ciso", "wia", "wad", "dol", "tgc", "dff", "iso" -> "application/octet-stream"
            else -> null
        }
        if (mime == null) {
            toast("Formato de jogo não reconhecido.")
            return
        }
        // Não usar Intent implícita: o Android pode encaminhar arquivos a apps sem relação com jogos.
        // Registro em Emulators.kt: usa o primeiro emulador instalado cuja Activity existe de fato
        // (o mesmo pacote "spoofed" pode ser Lemon ou Citron; a Activity decide).
        val installed = installedEmulatorOptions()
        val prefsLib = getSharedPreferences("qplay_library", MODE_PRIVATE)
        val perGame = prefsLib.getString("edit_emu_$key", "").orEmpty()
        val general = prefsLib.getString("default_emulator", "").orEmpty()
        // Preferência do jogo > padrão geral > Automático (primeiro emulador reconhecido).
        // Aplicativos desconhecidos só são usados quando o usuário os seleciona explicitamente.
        val explicitlySelected = installed.firstOrNull { it.id == perGame && perGame.isNotEmpty() }
            ?: installed.firstOrNull { it.id == general && general.isNotEmpty() }
        val compatible = installed.filter { extension in it.supportedExtensions }
        val emulator = explicitlySelected?.takeIf { extension in it.supportedExtensions }
            ?: when (extension) {
                // ISO é usado tanto por Wii U/Fractal/Cemu quanto por GameCube/Wii/Dolphin.
                "iso" -> null
                in setOf("wua", "wuhb", "wud", "wux", "rpx", "elf") ->
                    compatible.firstOrNull { it.pkg == "dev.dfd.fractal" }
                        ?: compatible.firstOrNull { it.pkg == "info.cemu.cemu" }
                else -> compatible.firstOrNull()
            }
        if (emulator == null) {
            toast("Nenhum emulador reconhecido automaticamente. Abra as configurações e escolha manualmente o aplicativo que aceita seus arquivos NSP/XCI.", long = true)
            return
        }
        if (emulator == null) {
            val message = if (extension == "iso") {
                "Arquivo ISO: escolha Fractal/Cemu para Wii U ou Dolphin para GameCube/Wii em Personalizar jogo > Emulador."
            } else {
                "Nenhum emulador instalado compatível com .$extension foi encontrado. Escolha um em Personalizar jogo > Emulador."
            }
            toast(message, long = true)
            return
        }
        val isPeanuts = emulator.pkg in peanutsPackages || emulator.pkg == peanutsPackage() || isCherry(emulator.pkg)
        val intent = if (isPeanuts && extension in setOf("nsp", "xci")) {
            peanutsFrontendIntent(emulator.pkg, game,
                listOf("edit_title_id_$key", "auto_title_id_$key")
                    .map { prefsLib.getString(it, "").orEmpty() }
                    .firstOrNull { it.matches(Regex("[0-9A-Fa-f]{16}")) }?.uppercase())
        } else Intent(emulator.launchAction).apply {
            component = ComponentName(emulator.pkg, emulator.activity)
            if (emulator.extraName != null) putExtra(emulator.extraName, game.uri.toString())
            else setDataAndType(game.uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startFresh(emulator.pkg, intent) {
            toast("${emulator.label} não conseguiu abrir este arquivo. Confira se a pasta de jogos também está cadastrada nele.", long = true)
        }
    }

    private fun scanNupFolder(treeUri: Uri): List<NupGame> {
        val found = mutableListOf<NupGame>()
        val extensions = setOf("nup", "nutshell", "nsp", "xci", "wua", "wuhb", "wud", "wux", "rpx", "elf", "gcm", "gcz", "rvz", "wbfs", "ciso", "wia", "wad", "dol", "tgc", "dff", "iso")
        val projection = arrayOf(
            android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE
        )

        fun walk(parentId: String, depth: Int) {
            if (depth > 8 || found.size >= 2000) return
            val children = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
            val folders = mutableListOf<String>()
            try {
                contentResolver.query(children, projection, null, null, null)?.use { cursor ->
                    while (cursor.moveToNext()) {
                        val id = cursor.getString(0) ?: continue
                        val filename = cursor.getString(1) ?: continue
                        val mime = cursor.getString(2)
                        if (mime == android.provider.DocumentsContract.Document.MIME_TYPE_DIR) {
                            folders.add(id)
                        } else if (filename.substringAfterLast('.', "").lowercase() in extensions) {
                            val uri = android.provider.DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
                            found.add(NupGame(filename.substringBeforeLast('.').replace('_', ' '), uri, filename))
                            if (found.size >= 2000) break
                        }
                    }
                }
            } catch (_: Exception) {
                // Uma pasta sem permissão não impede a leitura das demais.
            }
            folders.forEach { walk(it, depth + 1) }
        }

        val rootId = try {
            android.provider.DocumentsContract.getTreeDocumentId(treeUri)
        } catch (_: Exception) {
            return emptyList()
        }
        walk(rootId, 0)
        return found.sortedBy { it.name.lowercase() }
    }

    /* ------------------------------------------------------------------ */
    /* Imagens                                                              */
    /* ------------------------------------------------------------------ */

    /** Decodifica a imagem já reduzida para não estourar a memória com fotos/capas grandes. */
    private fun decodeSampled(maxSide: Int, open: () -> InputStream?): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open()?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / sample > maxSide || bounds.outHeight / sample > maxSide) sample *= 2
        return open()?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
    }

    private val decodedCache = object : LruCache<String, Bitmap>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private fun decodeUri(uri: Uri?, maxSide: Int): ImageBitmap? = try {
        if (uri == null) {
            null
        } else {
            val cacheKey = "$uri@$maxSide"
            val cached = decodedCache.get(cacheKey)
            if (cached != null) {
                cached.asImageBitmap()
            } else {
                val bmp = decodeSampled(maxSide) { contentResolver.openInputStream(uri) }
                if (bmp == null) null else {
                    val oriented = applyOrientation(bmp, exifOrientation(uri))
                    decodedCache.put(cacheKey, oriented)
                    oriented.asImageBitmap()
                }
            }
        }
    } catch (_: Exception) { null }

    /** Orientação gravada pela câmera no arquivo (EXIF). Sem aplicá-la, fotos tiradas em pé aparecem deitadas. */
    private fun exifOrientation(uri: Uri): Int = try {
        contentResolver.openInputStream(uri)?.use {
            android.media.ExifInterface(it).getAttributeInt(
                android.media.ExifInterface.TAG_ORIENTATION,
                android.media.ExifInterface.ORIENTATION_NORMAL
            )
        } ?: android.media.ExifInterface.ORIENTATION_NORMAL
    } catch (_: Exception) { android.media.ExifInterface.ORIENTATION_NORMAL }

    private fun applyOrientation(src: Bitmap, orientation: Int): Bitmap {
        val m = android.graphics.Matrix()
        when (orientation) {
            android.media.ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            android.media.ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            android.media.ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            android.media.ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            android.media.ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
            else -> return src
        }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
    }

    private fun appIcon(pkg: String): ImageBitmap? = runCatching {
        val drawable = packageManager.getApplicationIcon(pkg)
        val bmp = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, 256, 256)
        drawable.draw(android.graphics.Canvas(bmp))
        bmp.asImageBitmap()
    }.getOrNull()

    /** Baixa a capa escolhida e guarda no armazenamento do app. Nome novo a cada vez para a imagem atualizar na tela. */
    private fun saveCover(url: String, key: String): Uri {
        val prefix = "qplay-cover-" + key.hashCode()
        filesDir.listFiles()?.filter { it.name.startsWith(prefix) }?.forEach { it.delete() }
        val file = File(filesDir, prefix + "-" + System.currentTimeMillis() + ".jpg")
        CoverCatalog.downloadTo(url, file)
        return Uri.fromFile(file)
    }

    private fun stringMap(prefs: SharedPreferences, prefix: String): Map<String, String> =
        prefs.all.filterKeys { it.startsWith(prefix) }.mapKeys { it.key.removePrefix(prefix) }.mapValues { it.value as? String ?: "" }

    /* ------------------------------------------------------------------ */
    /* Raiz do app: estado + navegação entre páginas                        */
    /* ------------------------------------------------------------------ */

    @Composable
    private fun QPlayApp() {
        val prefs = remember { getSharedPreferences("qplay_library", MODE_PRIVATE) }
        val scope = rememberCoroutineScope()
        // Evita duas buscas automáticas simultâneas para o mesmo jogo durante uma atualização da biblioteca.
        val autoCoverInFlight = remember { mutableSetOf<String>() }

        var folderUri by remember { mutableStateOf(prefs.getString("rom_folder_uri", null)?.let(Uri::parse)) }
        var games by remember { mutableStateOf<List<NupGame>>(emptyList()) }
        var apps by remember { mutableStateOf<List<InstalledApp>>(emptyList()) }
        var peanuts by remember { mutableStateOf<String?>(null) }
        var screen by remember { mutableStateOf(Screen.Home) }
        var showStartupIntro by remember { mutableStateOf(!startupIntroShownInProcess) }
        var showGameLoading by remember { mutableStateOf(false) }
        var pendingGameLaunch by remember { mutableStateOf<(() -> Unit)?>(null) }
        var scanning by remember { mutableStateOf(false) }
        var refreshToken by remember { mutableIntStateOf(0) }
        var selectedApps by remember { mutableStateOf(prefs.getStringSet("selected_apps", emptySet()).orEmpty()) }
        var scanMessage by remember { mutableStateOf("Escolha a pasta onde estão seus jogos (.nup, .nsp, .xci, Wii U, GameCube ou Wii)") }
        var displayName by remember { mutableStateOf(prefs.getString("display_name", "") ?: "") }
        var favoriteKeys by remember { mutableStateOf(prefs.getStringSet("favorites", emptySet()).orEmpty()) }
        var hiddenKeys by remember { mutableStateOf(prefs.getStringSet("hidden_games", emptySet()).orEmpty()) }
        var groupMap by remember { mutableStateOf(stringMap(prefs, "group_")) }
        var titleMap by remember { mutableStateOf(stringMap(prefs, "edit_name_")) }
        var coverMap by remember { mutableStateOf(stringMap(prefs, "cover_")) }
        var libraryFilter by remember { mutableStateOf("Todos") }
        var settingsCategory by remember { mutableStateOf("Perfil") }
        var gameMenuEnabled by remember { mutableStateOf(prefs.getBoolean("game_menu_enabled", true)) }
        var closePrevious by remember { mutableStateOf(prefs.getBoolean("close_previous_session", true)) }
        var forceStopEnabled by remember { mutableStateOf(prefs.getBoolean("force_stop_accessibility", true)) }
        var uiSoundsEnabled by remember { mutableStateOf(prefs.getBoolean("ui_sounds_enabled", true)) }
        var uiSoundVolume by remember { mutableStateOf(prefs.getInt("ui_sound_volume", 35).toFloat()) }
        var avatarUri by remember { mutableStateOf(prefs.getString("profile_avatar_uri", null)?.let(Uri::parse)) }
        var updateStatus by remember { mutableStateOf("Verificando atualizações automaticamente...") }
        var pendingUpdateApk by remember { mutableStateOf<File?>(null) }
        var updateAvailable by remember { mutableStateOf(false) }

        LaunchedEffect(Unit) {
            scope.launch {
                try {
                    val update = downloadLatestRelease()
                    if (update == null) {
                        updateStatus = "QPlay está atualizado."
                    } else {
                        pendingUpdateApk = update.second
                        updateAvailable = true
                        updateStatus = "Nova versão ${update.first} encontrada e baixada. Confirme a instalação em Sistema."
                    }
                } catch (_: Exception) {
                    updateStatus = "Não foi possível verificar agora. Você pode tentar manualmente."
                }
            }
        }

        // Rascunho da página "Personalizar jogo"
        var editEntry by remember { mutableStateOf<Entry?>(null) }
        var keyboard by remember { mutableStateOf<KeyboardRequest?>(null) }
        var draftTitle by remember { mutableStateOf("") }
        var draftGroup by remember { mutableStateOf("") }
        var draftEmulator by remember { mutableStateOf("") }
        var draftNupApp by remember { mutableStateOf("") }
        var draftTitleId by remember { mutableStateOf("") }
        var defaultEmulator by remember { mutableStateOf(prefs.getString("default_emulator", "") ?: "") }
        var defaultNupApp by remember { mutableStateOf(prefs.getString("default_nup_app", "") ?: "") }
        val emulatorOptions = remember(refreshToken) {
            listOf(EmulatorOption("", "Automático", "", null)) + installedEmulatorOptions().map { option ->
                EmulatorOption(
                    option.id,
                    if (option.pkg in switchEmulatorPackages) "${option.label} · reconhecido" else option.label,
                    option.pkg,
                    appIcon(option.pkg)
                )
            }
        }
        val nupOptions = remember(refreshToken, peanuts) {
            listOf(EmulatorOption("", "Automático", "", null)) + installedNupHandlers().map { handler ->
                EmulatorOption(handler.id, handler.label, handler.pkg, appIcon(handler.pkg))
            }
        }
        var draftFavorite by remember { mutableStateOf(false) }

        // Página "Buscar capa"
        var coverQuery by remember { mutableStateOf("") }
        var coverBusy by remember { mutableStateOf(false) }
        var coverStatus by remember { mutableStateOf("") }
        var coverResults by remember { mutableStateOf<List<CoverCatalog.Hit>>(emptyList()) }
        var coverSearchToken by remember { mutableIntStateOf(0) }
        var coverExtension by remember { mutableStateOf("nsp") }
        var coverPlatformOverride by remember { mutableStateOf<CoverProviders.Platform?>(null) }

        val avatarBitmap by produceState<ImageBitmap?>(null, avatarUri) {
            value = withContext(Dispatchers.IO) { decodeUri(avatarUri, 512) }
        }

        val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                try {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    avatarUri = uri
                    prefs.edit().putString("profile_avatar_uri", uri.toString()).apply()
                } catch (_: SecurityException) {
                    toast("Não foi possível guardar esta foto.")
                }
            }
        }
        val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                try {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    folderUri = uri
                    prefs.edit().putString("rom_folder_uri", uri.toString()).apply()
                } catch (_: SecurityException) {
                    scanMessage = "Não foi possível guardar a permissão desta pasta."
                }
            }
        }
        val galleryPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            val target = editEntry
            if (uri != null && target != null) {
                try {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    coverMap = coverMap + (target.key to uri.toString())
                    prefs.edit().putString("cover_" + target.key, uri.toString()).apply()
                } catch (_: Exception) {
                    toast("Não foi possível guardar esta imagem.")
                }
            }
        }

        LaunchedEffect(refreshToken) {
            val (found, peanutsPkg) = withContext(Dispatchers.IO) { installedApps() to peanutsPackage() }
            apps = found
            peanuts = peanutsPkg
            prefs.edit().putString("peanuts_pkg", peanutsPkg).apply()
        }

        LaunchedEffect(folderUri, refreshToken) {
            val root = folderUri
            if (root != null) {
                scanning = true
                scanMessage = "Procurando jogos da biblioteca…"
                val found = withContext(Dispatchers.IO) { scanNupFolder(root) }
                games = found
                scanMessage = if (found.isEmpty()) "Nenhum jogo compatível encontrado nesta pasta." else "${found.size} jogo(s) encontrado(s)"
                scanning = false
            } else {
                games = emptyList()
            }
        }

        // Capas automáticas: preenche jogos sem capa uma única vez; novos jogos entram na fila ao serem detectados.
        // A consulta e o download rodam em segundo plano, sem bloquear a biblioteca.
        LaunchedEffect(games) {
            val detectedGames = games
            if (detectedGames.isEmpty()) return@LaunchedEffect
            scope.launch {
                for (game in detectedGames) {
                    val key = game.uri.toString()
                    if (!prefs.getString("cover_$key", null).isNullOrBlank()) continue
                    val attempted = prefs.getStringSet("auto_cover_attempted", emptySet()).orEmpty()
                    if (key in attempted || !autoCoverInFlight.add(key)) continue

                    var completed = false
                    try {
                        val hit = withContext(Dispatchers.IO) {
                            CoverProviders.search(applicationContext, game.name, game.fileName.substringAfterLast('.', ""), limit = 1).firstOrNull()
                        }
                        if (hit != null) {
                            val saved = withContext(Dispatchers.IO) { saveCover(hit.url, key) }
                            // Uma capa escolhida manualmente enquanto o download ocorria sempre tem prioridade.
                            if (prefs.getString("cover_$key", null).isNullOrBlank()) {
                                coverMap = coverMap + (key to saved.toString())
                                prefs.edit().putString("cover_$key", saved.toString()).apply()
                            } else {
                                saved.path?.let { File(it).delete() }
                            }
                        }
                        completed = true
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Não repetir automaticamente a mesma consulta a cada abertura; a busca manual continua disponível.
                        completed = true
                    } finally {
                        if (completed) {
                            val done = prefs.getStringSet("auto_cover_attempted", emptySet())
                                .orEmpty().toMutableSet().apply { add(key) }
                            prefs.edit().putStringSet("auto_cover_attempted", done).apply()
                        }
                        autoCoverInFlight.remove(key)
                    }
                }
            }
        }

        // Busca de capas: roda ao abrir a página e a cada clique em "Buscar". Uma busca nova cancela a anterior.
        LaunchedEffect(coverSearchToken) {
            if (coverSearchToken == 0) return@LaunchedEffect
            val q = coverQuery
            coverBusy = true
            coverStatus = "Consultando catálogo público…"
            coverResults = emptyList()
            try {
                val found = withContext(Dispatchers.IO) { CoverProviders.search(applicationContext, q, coverExtension, platformOverride = coverPlatformOverride) }
                coverResults = found
                coverStatus = if (found.isEmpty()) "Nenhuma capa para “$q”. Tente só parte do nome, em inglês."
                else "${found.size} capas encontradas"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                coverStatus = "Falha no catálogo: " + (e.message ?: e.javaClass.simpleName).take(220)
            }
            coverBusy = false
        }

        BackHandler(enabled = screen != Screen.Home) {
            screen = if (screen == Screen.Covers) Screen.Edit else Screen.Home
        }
        // Declarado depois: tem prioridade. Voltar com o teclado aberto só fecha o teclado.
        BackHandler(enabled = keyboard != null) { keyboard = null }
        // Na Home, B/Voltar é consumido: não deve encerrar a Activity do QPlay.
        BackHandler(enabled = screen == Screen.Home && keyboard == null) { }

        val entries = remember(games, apps, selectedApps) {
            games.map { Entry(it.uri.toString(), it.name, nup = it) } +
                apps.filter { it.packageName in selectedApps }.map { Entry(it.packageName, it.name, pkg = it.packageName) }
        }
        // Title ID automático dos .xci (o ID não dá para ler do arquivo): vem do catálogo público, pelo nome. Só guarda se for único.
        LaunchedEffect(entries, titleMap) {
            withContext(Dispatchers.IO) {
                entries.forEach { e ->
                    val file = e.nup?.fileName ?: return@forEach
                    if (!file.endsWith(".xci", true)) return@forEach
                    if (prefs.getString("edit_title_id_" + e.key, "").orEmpty().isNotBlank()) return@forEach
                    if (prefs.getString("auto_title_id_" + e.key, "").orEmpty().isNotBlank()) return@forEach
                    if (Regex("\\[[0-9a-fA-F]{16}\\]").containsMatchIn(file)) return@forEach
                    val id = runCatching { CoverCatalog.titleIdByName(applicationContext, file.substringBeforeLast('.')) }.getOrNull()
                        ?: titleMap[e.key]?.let { t -> runCatching { CoverCatalog.titleIdByName(applicationContext, t) }.getOrNull() }
                    if (id != null) prefs.edit().putString("auto_title_id_" + e.key, id).apply()
                }
            }
        }
        LaunchedEffect(entries, titleMap, coverMap) {
            val catalog = JSONArray()
            entries.forEach { entry ->
                catalog.put(JSONObject()
                    .put("key", entry.key)
                    .put("name", titleMap[entry.key] ?: entry.name)
                    .put("pkg", entry.pkg ?: "")
                    .put("uri", entry.nup?.uri?.toString() ?: "")
                    .put("fileName", entry.nup?.fileName ?: "")
                )
            }
            prefs.edit().putString("widget_catalog", catalog.toString()).apply()
            SwitchCartridgeWidget.updateAll(applicationContext)
        }

        val visibleEntries = remember(entries, libraryFilter, favoriteKeys, groupMap, hiddenKeys) {
            entries.filter { entry ->
                entry.key !in hiddenKeys && when (libraryFilter) {
                    "Favoritos" -> entry.key in favoriteKeys
                    "Grupos" -> !groupMap[entry.key].isNullOrBlank()
                    else -> true
                }
            }
        }

        val pickFolder: () -> Unit = { folderPicker.launch(folderUri) }
        val refresh: () -> Unit = { refreshToken++ }
        val openEdit: (Entry) -> Unit = { e ->
            editEntry = e
            draftTitle = titleMap[e.key] ?: e.name
            draftGroup = groupMap[e.key].orEmpty()
            draftEmulator = prefs.getString("edit_emu_" + e.key, "").orEmpty()
            draftNupApp = prefs.getString("edit_nup_app_" + e.key, "").orEmpty()
            draftTitleId = prefs.getString("edit_title_id_" + e.key, "").orEmpty()
            draftFavorite = e.key in favoriteKeys
            screen = Screen.Edit
        }

        LaunchedEffect(showStartupIntro) {
            if (showStartupIntro) {
                // Marca no processo antes da animação: recriar a Activity ao voltar do jogo
                // não pode disparar a introdução novamente.
                startupIntroShownInProcess = true
                playUiTone(ToneGenerator.TONE_PROP_ACK)
                delay(180)
                playUiTone(ToneGenerator.TONE_PROP_BEEP2)
                delay(1_850)
                showStartupIntro = false
            }
        }
        LaunchedEffect(showGameLoading) {
            if (showGameLoading) {
                // Fallback visual caso o serviço de acessibilidade não esteja ativo.
                delay(2_200L)
                val launch = pendingGameLaunch
                launch?.invoke()
                pendingGameLaunch = null
                delay(900L)
                showGameLoading = false
            }
        }
        fun openGameWithLoading(entry: Entry) {
            val launch = {
                val nup = entry.nup
                val pkg = entry.pkg
                if (nup != null) launchNup(nup, entry.key) else if (pkg != null) launchAndroidApp(pkg)
            }
            val service = GameMenuAccessibilityService.instance
            if (service != null) {
                // Primeiro instala o overlay do serviço; em seguida inicia o jogo imediatamente por baixo.
                service.showGameLaunchCover()
                pendingGameLaunch = null
                showGameLoading = false
                launch()
            } else {
                pendingGameLaunch = launch
                showGameLoading = true
            }
        }

        // Um toque no cartucho da tela inicial do Android reutiliza o fluxo normal de abertura do Switch.
        LaunchedEffect(widgetLaunchKey, entries, showStartupIntro) {
            if (showStartupIntro) return@LaunchedEffect
            val requestedKey = widgetLaunchKey ?: return@LaunchedEffect
            val selectedEntry = entries.firstOrNull { it.key == requestedKey }
            if (selectedEntry != null) {
                widgetLaunchKey = null
                openGameWithLoading(selectedEntry)
            }
        }

        // Botão B do controle = voltar
        CompositionLocalProvider(
            LocalSwitchKeyboard provides { req: KeyboardRequest -> keyboard = req },
            LocalUiSound provides { confirmed ->
                playUiTone(if (confirmed) android.media.ToneGenerator.TONE_PROP_ACK else android.media.ToneGenerator.TONE_PROP_BEEP2)
            }
        ) {
        Box(Modifier.fillMaxSize().onKeyEvent { ev ->
            if (ev.key == Key.ButtonB) {
                if (ev.type == KeyEventType.KeyUp) onBackPressedDispatcher.onBackPressed()
                true
            } else if (ev.key == Key.ButtonSelect && screen == Screen.Home && keyboard == null) {
                // Botão "−" do controle na tela inicial: atalho direto para Configurações > Acessibilidade.
                if (ev.type == KeyEventType.KeyUp) { settingsCategory = "Acessibilidade"; screen = Screen.Settings }
                true
            } else false
        }) {
            val activeKeyboard = keyboard
            // O teclado substitui a página inteira (nada de Dialog nem teclado do Android).
            if (activeKeyboard != null) SwitchKeyboard(activeKeyboard, onClose = { keyboard = null })
            else when (screen) {
                Screen.Home -> HomeScreen(
                    entries = visibleEntries,
                    totalEntries = entries.size,
                    filter = libraryFilter,
                    titles = titleMap,
                    covers = coverMap,
                    favorites = favoriteKeys,
                    displayName = displayName,
                    avatar = avatarBitmap,
                    scanning = scanning,
                    scanMessage = scanMessage,
                    onOpen = { e -> openGameWithLoading(e) },
                    onEdit = openEdit,
                    onProfile = { settingsCategory = "Perfil"; screen = Screen.Settings },
                    onPickFolder = pickFolder,
                    onRefresh = refresh,
                    onApps = { screen = Screen.Apps },
                    onPeanuts = { toast(if (peanuts != null) "Peanuts conectado ($peanuts)" else "Peanuts não detectado neste aparelho") },
                    onControls = { settingsCategory = "Acessibilidade"; screen = Screen.Settings },
                    onSettings = { screen = Screen.Settings },
                    onQuit = { finish() }
                )

                Screen.Apps -> AppsPage(
                    apps = apps,
                    selected = selectedApps,
                    onToggle = { pkg ->
                        selectedApps = if (pkg in selectedApps) selectedApps - pkg else selectedApps + pkg
                        prefs.edit().putStringSet("selected_apps", selectedApps).apply()
                    },
                    onLaunch = { pkg -> launchAndroidApp(pkg) }
                )

                Screen.Settings -> SettingsPage(
                    category = settingsCategory,
                    onCategory = { settingsCategory = it },
                    displayName = displayName,
                    onDisplayName = { displayName = it; prefs.edit().putString("display_name", it).apply() },
                    avatar = avatarBitmap,
                    onPickAvatar = { avatarPicker.launch(arrayOf("image/*")) },
                    onRemoveAvatar = { avatarUri = null; prefs.edit().remove("profile_avatar_uri").apply() },
                    onAccent = { c ->
                        SwitchColors.setAccent(c)
                        if (c == null) prefs.edit().remove("accent_color").apply()
                        else prefs.edit().putLong("accent_color", c.value.toLong()).apply()
                    },
                    darkMode = SwitchColors.isDark,
                    onDarkMode = { enabled ->
                        SwitchColors.setDarkMode(enabled)
                        prefs.edit().putBoolean("dark_mode", enabled).apply()
                    },
                    folderLabel = folderUri?.lastPathSegment?.substringAfterLast(':') ?: "não definida",
                    onPickFolder = pickFolder,
                    onApps = { screen = Screen.Apps },
                    onRefresh = refresh,
                    libraryFilter = libraryFilter,
                    onFilter = { libraryFilter = it },
                    hiddenGames = entries.filter { it.key in hiddenKeys }.map { it.key to (titleMap[it.key] ?: it.name) },
                    onRestoreHidden = { key ->
                        hiddenKeys = hiddenKeys - key
                        prefs.edit().putStringSet("hidden_games", hiddenKeys).apply()
                    },
                    onClearCatalog = { CoverCatalog.clearCache(applicationContext); CoverProviders.clearCache(applicationContext); toast("Cache dos catálogos limpo") },
                    emulatorOptions = emulatorOptions,
                    defaultEmulator = defaultEmulator,
                    nupOptions = nupOptions,
                    defaultNupApp = defaultNupApp,
                    onDefaultNupApp = { id ->
                        defaultNupApp = id
                        prefs.edit().putString("default_nup_app", id).apply()
                    },
                    onDefaultEmulator = { id ->
                        defaultEmulator = id
                        prefs.edit().putString("default_emulator", id).apply()
                    },
                    peanutsStatus = if (peanuts != null) "Peanuts: conectado ($peanuts)" else "Peanuts: não detectado",
                    version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty(),
                    updateStatus = updateStatus,
                    updateAvailable = updateAvailable,
                    onCheckUpdates = {
                        scope.launch {
                            try {
                                var apk = pendingUpdateApk
                                if (apk == null) {
                                    updateStatus = "Verificando atualizações no GitHub..."
                                    val update = downloadLatestRelease()
                                    if (update == null) {
                                        updateStatus = "Você já está usando a versão mais recente."
                                        return@launch
                                    }
                                    apk = update.second
                                    pendingUpdateApk = apk
                                    updateAvailable = true
                                }
                                installDownloadedUpdate(apk)
                                updateStatus = "Confirme a instalação na janela do Android."
                            } catch (e: Exception) {
                                updateStatus = e.message ?: "Não foi possível instalar a atualização."
                            }
                        }
                    },
                    uiSoundsEnabled = uiSoundsEnabled,
                    onUiSoundsEnabled = { enabled ->
                        uiSoundsEnabled = enabled
                        prefs.edit().putBoolean("ui_sounds_enabled", enabled).apply()
                    },
                    uiSoundVolume = uiSoundVolume,
                    onUiSoundVolume = { volume ->
                        uiSoundVolume = volume
                        prefs.edit().putInt("ui_sound_volume", volume.toInt()).apply()
                    },
                    onRestrictedSettings = {
                        runCatching {
                            startActivity(
                                Intent(
                                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", packageName, null)
                                )
                            )
                            toast("Toque nos três pontinhos (⋮) no canto e escolha “Permitir configurações restritas”.", long = true)
                        }.onFailure { toast("Não foi possível abrir as informações do app.") }
                    },
                    gameMenuEnabled = gameMenuEnabled,
                    onGameMenuEnabled = { enabled ->
                        gameMenuEnabled = enabled
                        prefs.edit().putBoolean("game_menu_enabled", enabled).apply()
                    },
                    forceStopEnabled = forceStopEnabled,
                    onForceStopEnabled = { enabled ->
                        forceStopEnabled = enabled
                        prefs.edit().putBoolean("force_stop_accessibility", enabled).apply()
                    },
                    forceStopReady = GameMenuAccessibilityService.instance?.canForceStop() == true,
                    closePrevious = closePrevious,
                    onClosePrevious = { enabled ->
                        closePrevious = enabled
                        prefs.edit().putBoolean("close_previous_session", enabled).apply()
                    },
                    onAccessibilitySettings = {
                        runCatching {
                            startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        }.onFailure { toast("Não foi possível abrir as configurações de acessibilidade.") }
                    },
                    accessibilityEnabled = android.provider.Settings.Secure.getString(
                        contentResolver,
                        android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                    )?.contains(GameMenuAccessibilityService::class.java.name, ignoreCase = true) == true
                )

                Screen.Edit -> {
                    val e = editEntry
                    if (e != null) {
                        val coverString = coverMap[e.key]
                        val editCover by produceState<ImageBitmap?>(null, coverString) {
                            value = withContext(Dispatchers.IO) { decodeUri(coverString?.let(Uri::parse), 900) }
                        }
                        EditPage(
                            gameName = e.name,
                            draftTitle = draftTitle, onDraftTitle = { draftTitle = it },
                            draftGroup = draftGroup, onDraftGroup = { draftGroup = it },
                            emulatorOptions = emulatorOptions,
                            draftEmulator = draftEmulator, onDraftEmulator = { draftEmulator = it },
                            isNupGame = e.nup != null && e.nup.fileName.substringAfterLast('.', "").equals("nup", true),
                            isAndroidNative = e.pkg != null,
                            nupOptions = nupOptions,
                            draftNupApp = draftNupApp,
                            onDraftNupApp = { draftNupApp = it },
                            draftTitleId = draftTitleId,
                            onDraftTitleId = { draftTitleId = it.filter { c -> c.isLetterOrDigit() }.take(16).uppercase() },
                            favorite = draftFavorite, onFavorite = { draftFavorite = it },
                            cover = editCover,
                            onSearchCover = {
                                coverQuery = CoverCatalog.cleanQuery(draftTitle).ifBlank { draftTitle }
                                coverExtension = e.nup?.fileName?.substringAfterLast('.', "")?.lowercase() ?: "nsp"
                                coverPlatformOverride = null
                                coverResults = emptyList()
                                coverStatus = ""
                                coverSearchToken++
                                screen = Screen.Covers
                            },
                            onGallery = { galleryPicker.launch(arrayOf("image/*")) },
                            onRemoveCover = {
                                coverMap = coverMap - e.key
                                prefs.edit().remove("cover_" + e.key).apply()
                            },
                            onHideGame = {
                                hiddenKeys = hiddenKeys + e.key
                                prefs.edit().putStringSet("hidden_games", hiddenKeys).apply()
                                screen = Screen.Home
                                toast("Jogo ocultado. Para restaurar, vá em Configurações > Biblioteca > Jogos ocultos.")
                            },
                            onSave = {
                                val newTitle = draftTitle.ifBlank { e.name }
                                val group = draftGroup.trim()
                                titleMap = titleMap + (e.key to newTitle)
                                groupMap = groupMap + (e.key to group)
                                favoriteKeys = if (draftFavorite) favoriteKeys + e.key else favoriteKeys - e.key
                                prefs.edit()
                                    .putString("edit_name_" + e.key, newTitle)
                                    .putString("group_" + e.key, group)
                                    .putString("edit_emu_" + e.key, if (e.pkg != null) "" else draftEmulator)
                                    .putString("edit_nup_app_" + e.key, if (e.pkg != null) "" else draftNupApp)
                                    .putString("edit_title_id_" + e.key, draftTitleId.takeIf { it.matches(Regex("[0-9A-F]{16}")) && e.pkg == null }.orEmpty())
                                    .putStringSet("favorites", favoriteKeys)
                                    .apply()
                                screen = Screen.Home
                            },
                            onCancel = { screen = Screen.Home }
                        )
                    }
                }

                Screen.Covers -> {
                    val e = editEntry
                    CoversPage(
                        gameName = e?.name.orEmpty(),
                        platformLabel = (coverPlatformOverride ?: CoverProviders.platformForExtension(coverExtension)).label,
                        isAmbiguousIso = coverExtension == "iso",
                        selectedPlatform = coverPlatformOverride,
                        onSelectPlatform = { coverPlatformOverride = it; coverResults = emptyList(); coverStatus = "" },
                        query = coverQuery,
                        onQuery = { coverQuery = it },
                        busy = coverBusy,
                        status = coverStatus,
                        results = coverResults,
                        onSearch = { coverSearchToken++ },
                        onApply = { hit ->
                            if (e != null && !coverBusy) scope.launch {
                                coverBusy = true
                                coverStatus = "Baixando e aplicando capa…"
                                try {
                                    val saved = withContext(Dispatchers.IO) { saveCover(hit.url, e.key) }
                                    coverMap = coverMap + (e.key to saved.toString())
                                    prefs.edit().putString("cover_" + e.key, saved.toString()).apply()
                                    toast("Capa aplicada!")
                                    screen = Screen.Edit
                                } catch (ex: CancellationException) {
                                    throw ex
                                } catch (_: Exception) {
                                    coverStatus = "Não foi possível baixar esta imagem. Escolha outra."
                                }
                                coverBusy = false
                            }
                        }
                    )
                }
            }
        }
            androidx.compose.animation.AnimatedVisibility(
                visible = showGameLoading || showStartupIntro,
                enter = androidx.compose.animation.fadeIn(animationSpec = tween(500)),
                exit = androidx.compose.animation.fadeOut(animationSpec = tween(600))
            ) {
                // Inicialização: animação vermelha completa. Entrada no jogo: tela preta animada.
                if (showGameLoading) GameLoadingScreen() else StartupIntroScreen()
            }
        }
        }

    @Composable
    private fun StartupIntroScreen() {
        // A animação começa sempre do zero, tanto na abertura do app quanto ao iniciar um jogo.
        val progress = androidx.compose.runtime.remember { androidx.compose.animation.core.Animatable(0f) }
        androidx.compose.runtime.LaunchedEffect(Unit) {
            progress.animateTo(1f, animationSpec = tween(1_550, easing = androidx.compose.animation.core.FastOutSlowInEasing))
        }
        val p = progress.value
        val logoAlpha = ((p - 0.48f) / 0.42f).coerceIn(0f, 1f)
        Box(Modifier.fillMaxSize().background(Color(0xFFE60012)), contentAlignment = Alignment.Center) {
            androidx.compose.foundation.layout.Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(58.dp).height(136.dp).graphicsLayer {
                        translationX = (-150.dp.toPx() * (1f - p))
                        alpha = (0.25f + 0.75f * p)
                    }.border(10.dp, Color.White, RoundedCornerShape(topStart = 36.dp, bottomStart = 36.dp, topEnd = 0.dp, bottomEnd = 0.dp))) {
                        Box(Modifier.align(Alignment.TopCenter).padding(top = 24.dp).size(23.dp).background(Color.White, androidx.compose.foundation.shape.CircleShape))
                        Box(Modifier.align(Alignment.Center).size(12.dp).background(Color.White, androidx.compose.foundation.shape.CircleShape))
                    }
                    Box(Modifier.width(58.dp).height(136.dp).graphicsLayer {
                        translationX = (150.dp.toPx() * (1f - p))
                        alpha = (0.25f + 0.75f * p)
                    }.background(Color.White, RoundedCornerShape(topStart = 0.dp, bottomStart = 0.dp, topEnd = 36.dp, bottomEnd = 36.dp))) {
                        Box(Modifier.align(Alignment.Center).size(23.dp).background(Color(0xFFE60012), androidx.compose.foundation.shape.CircleShape))
                        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 22.dp).size(10.dp).background(Color(0xFFE60012), androidx.compose.foundation.shape.CircleShape))
                    }
                }
                androidx.compose.foundation.layout.Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(top = 25.dp).graphicsLayer { alpha = logoAlpha }
                ) {
                    Text("NINTENDO", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 5.sp)
                    Text("SWITCH", color = Color.White, fontSize = 46.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp, lineHeight = 46.sp)
                }
            }
        }
    }

    @Composable
    private fun GameLoadingScreen() {
        val transition = rememberInfiniteTransition(label = "gameLoading")
        val bob by transition.animateFloat(0f, -9f, infiniteRepeatable(tween(675), repeatMode = RepeatMode.Reverse), label = "joyConPulse")
        Box(Modifier.fillMaxSize().background(Color(0xFF0D0D0D))) {
            Row(Modifier.align(Alignment.BottomEnd).padding(end = 84.dp, bottom = 72.dp), horizontalArrangement = Arrangement.spacedBy(22.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(23.dp).height(54.dp).border(4.dp, Color.White, RoundedCornerShape(topStart = 13.dp, bottomStart = 13.dp, topEnd = 0.dp, bottomEnd = 0.dp))) {
                        Box(Modifier.align(Alignment.TopCenter).padding(top = 10.dp).size(8.dp).background(Color.White, androidx.compose.foundation.shape.CircleShape))
                    }
                    Box(Modifier.width(23.dp).height(54.dp).graphicsLayer { translationY = bob.dp.toPx() }.background(Color.White, RoundedCornerShape(topStart = 0.dp, bottomStart = 0.dp, topEnd = 13.dp, bottomEnd = 13.dp))) {
                        Box(Modifier.align(Alignment.Center).size(8.dp).background(Color(0xFF0D0D0D), androidx.compose.foundation.shape.CircleShape))
                    }
                }
                androidx.compose.foundation.layout.Column {
                    Text("NINTENDO", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.5.sp)
                    Text("SWITCH", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp, lineHeight = 23.sp)
                }
            }
        }
    }

    /* ------------------------------------------------------------------ */
    /* Tela inicial (igual à do Switch)                                     */
    /* ------------------------------------------------------------------ */

    @Composable
    private fun HomeScreen(
        entries: List<Entry>,
        totalEntries: Int,
        filter: String,
        titles: Map<String, String>,
        covers: Map<String, String>,
        favorites: Set<String>,
        displayName: String,
        avatar: ImageBitmap?,
        scanning: Boolean,
        scanMessage: String,
        onOpen: (Entry) -> Unit,
        onEdit: (Entry) -> Unit,
        onProfile: () -> Unit,
        onPickFolder: () -> Unit,
        onRefresh: () -> Unit,
        onApps: () -> Unit,
        onPeanuts: () -> Unit,
        onControls: () -> Unit,
        onSettings: () -> Unit,
        onQuit: () -> Unit
    ) {
        var focusedName by remember { mutableStateOf("") }
        var focusedIndex by remember { mutableIntStateOf(0) }
        val gamesListState = rememberLazyListState()
        var dockFocus by remember { mutableIntStateOf(-1) }
        val firstFocus = remember { FocusRequester() }
        val entryKeys = remember(entries) { entries.map { it.key } }

        LaunchedEffect(scanning, entryKeys, filter) {
            if (!scanning) {
                // Sempre retorna ao início quando a biblioteca recebe jogos ou o filtro muda.
                gamesListState.scrollToItem(0)
                delay(100)
                runCatching { firstFocus.requestFocus() }
            }
        }

        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .background(SwitchColors.Bg)
                .windowInsetsPadding(WindowInsets.displayCutout)
        ) {
            val u = maxHeight
            val tile = u * TILE_SIZE
            val dock = u * DOCK_DIAMETER
            val labelSize = u.value * 0.038f

            // Avatar (canto superior esquerdo): abre Configurações > Perfil
            SwitchAvatar(u * AVATAR_SIZE, Modifier.offset(u * AVATAR_X, u * AVATAR_Y), image = avatar, onClick = onProfile)
            if (displayName.isNotBlank()) {
                Text(
                    displayName,
                    color = SwitchColors.Ink,
                    fontSize = (u.value * 0.04f).sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.offset(u * (AVATAR_X + AVATAR_SIZE + 0.02f), u * (AVATAR_Y + 0.02f)).fillMaxWidth(0.3f)
                )
            }

            // Relógio, Wi-Fi e bateria (canto superior direito)
            SwitchStatusBar(u, Modifier.align(Alignment.TopEnd).padding(top = u * STATUS_TOP, end = u * STATUS_END))

            // Fileira de jogos + espaços vazios
            val emptyCount = (MIN_SLOTS - entries.size).coerceAtLeast(2)
            LazyRow(
                state = gamesListState,
                modifier = Modifier.align(Alignment.TopStart)
                    .offset(y = u * (TILE_TOP - 0.03f))
                    .padding(horizontal = u * TILE_VIEWPORT_SIDE)
                    .fillMaxWidth()
                    .height(tile + u * 0.06f),
                contentPadding = PaddingValues(start = u * TILE_EDGE_INSET, end = u * TILE_EDGE_INSET, top = u * 0.03f, bottom = u * 0.03f),
                horizontalArrangement = Arrangement.spacedBy(u * TILE_GAP),
                verticalAlignment = Alignment.CenterVertically
            ) {
                itemsIndexed(entries, key = { _, e -> (if (e.pkg != null) "app:" else "nup:") + e.key }) { i, e ->
                    GameTile(
                        entry = e,
                        title = titles[e.key] ?: e.name,
                        coverUri = covers[e.key]?.let(Uri::parse),
                        favorite = e.key in favorites,
                        size = tile,
                        modifier = if (i == 0) Modifier.focusRequester(firstFocus) else Modifier,
                        onClick = { onOpen(e) },
                        onLongClick = { playUiTone(ToneGenerator.TONE_PROP_ACK); onEdit(e) },
                        onFocused = { focusedName = it; focusedIndex = i }
                    )
                }
                items(emptyCount, key = { "empty:$it" }) { i ->
                    SwitchEmptySlot(tile, onPickFolder, if (entries.isEmpty() && i == 0) Modifier.focusRequester(firstFocus) else Modifier)
                }
            }

            // O nome fica acima da capa selecionada, centralizado sobre o próprio jogo.
            val focusedItemOffset = gamesListState.layoutInfo.visibleItemsInfo
                .firstOrNull { it.index == focusedIndex }?.offset ?: 0
            val density = androidx.compose.ui.platform.LocalDensity.current
            if (focusedName.isNotBlank() && dockFocus < 0 && entries.isNotEmpty()) {
                // Caixa mais larga que a capa (centralizada nela) para o nome caber inteiro,
                // e mais alta para não encostar na capa ampliada pela seleção.
                val labelWidth = tile * 2.2f
                val labelX = (with(density) { focusedItemOffset.toDp() } - (labelWidth - tile) / 2)
                    .coerceAtLeast(0.dp)
                Box(
                    Modifier.align(Alignment.TopStart)
                        .padding(start = u * TILE_VIEWPORT_SIDE, top = u * (TILE_TOP - 0.115f))
                        .offset(x = labelX)
                        .width(labelWidth),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        focusedName,
                        color = SwitchColors.Teal,
                        fontSize = (labelSize * 1.18f).sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        style = androidx.compose.ui.text.TextStyle(
                            shadow = androidx.compose.ui.graphics.Shadow(
                                color = Color(0xAA000000),
                                offset = androidx.compose.ui.geometry.Offset(0f, 3f),
                                blurRadius = 8f
                            )
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // Mensagens de estado só aparecem quando a biblioteca está vazia ou carregando.
            val emptyState = scanning || totalEntries == 0 || entries.isEmpty()
            val caption = when {
                dockFocus >= 0 -> ""
                scanning || totalEntries == 0 -> scanMessage
                entries.isEmpty() -> "Nada em “$filter”. Troque o filtro em Configurações > Biblioteca."
                else -> ""
            }
            if (caption.isNotEmpty()) {
                Text(
                    caption,
                    color = SwitchColors.Muted,
                    fontSize = labelSize.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.TopCenter)
                        .padding(start = u * TILE_VIEWPORT_SIDE, end = u * TILE_VIEWPORT_SIDE, top = u * 0.185f)
                        .fillMaxWidth()
                )
            }

            // Fileira de botões redondos
            fun dockFocusChanged(index: Int): (Boolean) -> Unit = { f ->
                if (f) {
                    dockFocus = index
                    playUiTone(ToneGenerator.TONE_PROP_BEEP2)
                } else if (dockFocus == index) dockFocus = -1
            }
            Row(Modifier.align(Alignment.TopCenter).padding(top = u * DOCK_TOP)) {
                SwitchCircleButton(Icons.Rounded.Apps, "Aplicativos", SwitchColors.Red, dock, labelSize, onApps, onFocusedChange = dockFocusChanged(0))
                SwitchCircleButton(Icons.Rounded.FolderOpen, "Pasta de jogos", SwitchColors.Orange, dock, labelSize, onPickFolder, onFocusedChange = dockFocusChanged(1))
                SwitchCircleButton(Icons.Rounded.Refresh, "Atualizar", SwitchColors.Blue, dock, labelSize, onRefresh, onFocusedChange = dockFocusChanged(2))
                SwitchCircleButton(Icons.Rounded.Accessibility, "Acessibilidade", SwitchColors.Gray, dock, labelSize, onControls, onFocusedChange = dockFocusChanged(6))
                SwitchCircleButton(Icons.Rounded.Settings, "Configurações", SwitchColors.Gray, dock, labelSize, onSettings, onFocusedChange = dockFocusChanged(4))
                SwitchCircleButton(Icons.Rounded.PowerSettingsNew, "Sair", SwitchColors.Gray, dock, labelSize, onQuit, onFocusedChange = dockFocusChanged(5))
            }

            // Linha divisória + rodapé
            Box(
                Modifier.align(Alignment.TopStart)
                    .padding(top = u * com.qplay.launcher.ui.LINE_TOP, start = u * 0.023f, end = u * 0.023f)
                    .fillMaxWidth().height(1.5.dp).background(SwitchColors.Line)
            )
            SwitchBottomBar(
                u,
                if (dockFocus >= 0) listOf(ButtonHint("A", "OK")) else listOf(ButtonHint("A", "Abrir"), ButtonHint("Y", "Editar")),
                Modifier.align(Alignment.TopStart).padding(top = u * com.qplay.launcher.ui.BOTTOM_TOP, start = u * 0.07f, end = u * 0.087f).fillMaxWidth()
            )
        }
    }

    /* ------------------------------------------------------------------ */
    /* Quadrado de jogo (capa, ícone do app ou nome) com seleção ciano      */
    /* ------------------------------------------------------------------ */

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun GameTile(
        entry: Entry,
        title: String,
        coverUri: Uri?,
        favorite: Boolean,
        size: Dp,
        modifier: Modifier,
        onClick: () -> Unit,
        onLongClick: () -> Unit,
        onFocused: (String) -> Unit
    ) {
        var focused by remember { mutableStateOf(false) }
        val cover by produceState<ImageBitmap?>(null, coverUri) {
            value = withContext(Dispatchers.IO) { decodeUri(coverUri, 900) }
        }
        val icon by produceState<ImageBitmap?>(null, entry.pkg) {
            value = withContext(Dispatchers.IO) { entry.pkg?.let { appIcon(it) } }
        }

        SwitchTileFrame(
            size = size,
            focused = focused,
            modifier = modifier
                .onFocusChanged {
                    focused = it.isFocused
                    if (it.isFocused) {
                        onFocused(title)
                        playUiTone(ToneGenerator.TONE_PROP_BEEP2)
                    }
                }
                .onKeyEvent { ev ->
                    // Botão Y (ou X) do controle = editar o jogo
                    if (ev.key == Key.ButtonY || ev.key == Key.ButtonX) {
                        if (ev.type == KeyEventType.KeyUp) onLongClick()
                        true
                    } else false
                }
                .gamepadA { playUiTone(ToneGenerator.TONE_PROP_ACK); onClick() }
                .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { playUiTone(ToneGenerator.TONE_PROP_ACK); onClick() },
                    onLongClick = onLongClick
                )
        ) {
            val c = cover
            val appImage = icon
            Box(Modifier.fillMaxSize()) {
                if (c != null) {
                    Image(bitmap = c, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } else {
                    Box(
                        Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF46567A), Color(0xFF1F2638)))),
                        contentAlignment = Alignment.Center
                    ) {
                        if (appImage != null) Image(bitmap = appImage, contentDescription = title, modifier = Modifier.size(size * 0.46f))
                        else Icon(Icons.Rounded.SportsEsports, null, tint = Color(0x99FFFFFF), modifier = Modifier.size(size * 0.3f))
                    }
                    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Color(0x99000000)).padding(horizontal = size * 0.05f, vertical = size * 0.035f)) {
                        Text(title, color = Color.White, fontSize = (size.value * 0.065f).sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (favorite) {
                    Icon(Icons.Rounded.Favorite, "Favorito", tint = Color(0xFFE65B68), modifier = Modifier.align(Alignment.TopEnd).padding(size * 0.04f).size(size * 0.1f))
                }
            }
        }
    }
}