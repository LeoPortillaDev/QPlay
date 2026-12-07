package com.qplay.launcher

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.net.Uri
import androidx.compose.ui.graphics.Color as ComposeColor
import android.os.Build
import androidx.compose.ui.graphics.toArgb
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import android.app.ActivityManager
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** Estado do serviço mostrado em Configurações > Controles, para descobrir por que o HOME falha. */
object ServiceDiag {
    @Volatile var lastKey = "nenhuma ainda"
    @Volatile var lastKeyAt = 0L
    @Volatile var homeSeen = 0
    @Volatile var homeIgnored = 0
    @Volatile var menuOpened = 0
    @Volatile var foreground = "nenhum"
    @Volatile var lastWindow = "—"
    @Volatile var forceStop = "—"

    fun summary(serviceOn: Boolean): String {
        if (!serviceOn) return "Serviço desligado ou ainda não conectado."
        val ago = if (lastKeyAt == 0L) "—" else "há ${(System.currentTimeMillis() - lastKeyAt) / 1000}s"
        return "Último botão: $lastKey ($ago)\n" +
            "Emulador reconhecido: $foreground\n" +
            "Última janela: $lastWindow\n" +
            "HOME/MENU recebidos: $homeSeen · menu aberto: $menuOpened · ignorados (sem emulador): $homeIgnored\n" +
            "Última parada forçada: $forceStop"
    }
}

/**
 * Captura o botão de menu somente enquanto um emulador conhecido está em primeiro plano.
 * O menu é desenhado sobre o jogo e aceita teclas e eixos de controles compatíveis.
 */
class GameMenuAccessibilityService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private var foregroundPackage: String? = null
        set(value) {
            field = value
            ServiceDiag.foreground = value ?: "nenhum"
        }
    private var overlay: View? = null
    private var cover: View? = null
    private var coverSpinRunnable: Runnable? = null
    private var launchCover: View? = null
    private var launchCoverHideRunnable: Runnable? = null
    private var launchCoverActive = false
    private var launchCoverShownAt = 0L
    private var lastGameEventAt = 0L
    private var coverShownAt = 0L
    private var lastHomeAt = 0L
    private var lastHomeDownAt = 0L
    private var windowManager: WindowManager? = null
    private var selected = 0
    private var lastAxisX = 0
    private var lastAxisY = 0

    private enum class MenuMode { MAIN, APPS }
    private class MenuItem(val label: String, val action: () -> Unit)

    private var mode = MenuMode.MAIN
    private var mainItems: List<MenuItem> = emptyList()
    private var mainViews: List<TextView> = emptyList()
    private var cardViews: List<LinearLayout> = emptyList()
    private var cardPackages: List<String> = emptyList()
    private var appsSelected = 0
    // Evita comandos repetidos de fechamento no mesmo cartao.
    private var closingPackage: String? = null
    private var nativeRecentsMode = false
    private var recentsSince = 0L
    private var appsStrip: View? = null
    private var appsScroll: android.widget.HorizontalScrollView? = null
    private var appsRow: LinearLayout? = null
    private var hintView: TextView? = null
    private val recentApps = mutableListOf<String>()

    // Estado do menu estilo Nintendo Switch (Horizon OS)
    private var switchSelectedIndex = 1 // 0 = Voltar ao menu (QPlay), 1 = Fechar (endGame)
    private var switchActionViews: List<FrameLayout> = emptyList()
    private var switchLabelViews: List<TextView> = emptyList()
    private var switchBorderViews: List<View> = emptyList()
    private var switchClosingBanner: View? = null
    private var switchPulseRunnable: Runnable? = null
    private var switchSpinRunnable: Runnable? = null
    private var isClosingSoftware = false
    private var overlayParams: WindowManager.LayoutParams? = null
    private var menuOpenedFromGame = false

    // Cores do menu (seguem o tema e a cor de destaque escolhidos no QPlay)
    private var dark = false
    private var cAccent = 0xFF1FC6B5.toInt()
    private var cPanel = 0xFFF5F5F5.toInt()
    private var cInk = 0xFF2D2D2D.toInt()
    private var cMuted = 0xFF8A8A8A.toInt()
    private var cCard = 0xFFFFFFFF.toInt()

    companion object {
        @Volatile var instance: GameMenuAccessibilityService? = null
        private val FORCE_LABELS = listOf("forçar parada", "forçar encerramento", "force stop", "forzar detención")
        private val CONFIRM_LABELS = listOf("ok", "forçar parada", "forçar encerramento", "force stop", "sim", "yes", "parar")
    }

    private fun dp(value: Int): Int = (value * dispMetrics.density).toInt()

    /** Texto em px na densidade da tela onde o menu aparece (no DeX é a da TV, não a do celular), como o dp(). */
    private fun spx(value: Float): Float = value * dispMetrics.density * resources.configuration.fontScale

    // Tela onde o menu e a tela de espera são desenhados (no DeX, o segundo monitor onde o jogo roda).
    private var dispOverride: android.util.DisplayMetrics? = null
    private val dispMetrics: android.util.DisplayMetrics get() = dispOverride ?: resources.displayMetrics
    private var overlayWm: WindowManager? = null
    private var coverWm: WindowManager? = null

    /** Id do segundo monitor (DeX) onde o jogo ou o QPlay estão, ou null no uso normal pelo celular. */
    private var stickyDexId: Int? = null
    private var stickyDexAt = 0L

    private fun dexDisplayId(): Int? {
        val now = System.currentTimeMillis()
        val found = dexDisplayIdNow()
        if (found != null) {
            stickyDexId = found
            stickyDexAt = now
            return found
        }
        // A leitura das janelas do monitor externo falha de vez em quando (janela sem conteúdo no instante).
        // Enquanto o monitor existir, continuamos tratando como DeX; sem isso o fechamento caía no
        // caminho do celular (Recents) e não fechava nada.
        val st = stickyDexId ?: return null
        val exists = runCatching {
            (getSystemService(DISPLAY_SERVICE) as android.hardware.display.DisplayManager).getDisplay(st) != null
        }.getOrDefault(false)
        if (exists && now - stickyDexAt < 600_000L) return st
        stickyDexId = null
        return null
    }

    private fun dexDisplayIdNow(): Int? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return runCatching {
            val all = windowsOnAllDisplays
            var found: Int? = null
            for (i in 0 until all.size()) {
                val id = all.keyAt(i)
                if (id == android.view.Display.DEFAULT_DISPLAY) continue
                val hasGame = all.valueAt(i).any { w ->
                    val p = w.root?.packageName?.toString()
                    p != null && (isSupportedEmulator(p) || p == packageName)
                }
                if (hasGame) { found = id; break }
            }
            found
        }.getOrNull()
    }

    private fun pickOverlayDisplay(): WindowManager? {
        val target = dexDisplayId() ?: android.view.Display.DEFAULT_DISPLAY
        if (target != android.view.Display.DEFAULT_DISPLAY) {
            val display = runCatching {
                (getSystemService(DISPLAY_SERVICE) as android.hardware.display.DisplayManager).getDisplay(target)
            }.getOrNull()
            if (display != null) {
                val ctx = runCatching { createDisplayContext(display) }.getOrNull()
                val wm = ctx?.getSystemService(WINDOW_SERVICE) as? WindowManager
                if (ctx != null && wm != null) {
                    dispOverride = ctx.resources.displayMetrics
                    return wm
                }
            }
        }
        dispOverride = null
        return windowManager
    }

    private val prefs: SharedPreferences by lazy { getSharedPreferences("qplay_library", MODE_PRIVATE) }
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "game_menu_enabled") applyKeyFilter()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        prefs.registerOnSharedPreferenceChangeListener(prefsListener)
        instance = this
        applyKeyFilter()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    /**
     * Liga/desliga o filtro de teclas do serviço (Configurações > Controles > "Menu do jogo pelo botão HOME").
     * Desligado, o serviço deixa de interceptar qualquer tecla do controle: serve para isolar problemas de controle nos jogos.
     */
    private fun applyKeyFilter() {
        val info = serviceInfo ?: return
        val enabled = prefs.getBoolean("game_menu_enabled", true)
        info.flags = if (enabled) {
            info.flags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
        } else {
            info.flags and AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS.inv()
        }
        serviceInfo = info
        if (!enabled) {
            hideMenu()
            foregroundPackage = null
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        if (launchCoverActive && event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            pkg != packageName && !isSystemPackage(pkg) &&
            event.className?.toString().orEmpty().endsWith("Activity")
        ) {
            // Cada nova tela do jogo (ex.: o Peanuts abre uma Activity e depois outra) reinicia a contagem de "estável".
            lastGameEventAt = System.currentTimeMillis()
        }
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            pkg != packageName && !isSystemPackage(pkg) &&
            event.className?.toString().orEmpty().endsWith("Activity")
        ) noteRecent(pkg)
        if (isSupportedEmulator(pkg)) {
            foregroundPackage = pkg
            return
        }
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val windowClass = event.className?.toString().orEmpty()
        ServiceDiag.lastWindow = "$pkg / ${windowClass.substringAfterLast('.')}"
        when {
            // Janela do próprio QPlay: só a tela principal conta como "voltei à biblioteca" (o menu também é do QPlay).
            pkg == packageName -> if (windowClass.endsWith("MainActivity")) foregroundPackage = null
            // Barras do sistema, teclado e janelas Samsung por cima do jogo não tiram o emulador da frente.
            isSystemPackage(pkg) -> Unit
            // Outra tela cheia (launcher, outro app) assumiu: libera o HOME para o Android.
            // Avisos, toasts e diálogos não são "Activity" e não contam.
            windowClass.endsWith("Activity") -> foregroundPackage = null
        }
    }

    override fun onInterrupt() = Unit

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val key = event.keyCode
        if (nativeRecentsMode && recentsActive()) {
            // HOME (ou START) no seletor de apps: sai dele e volta para a biblioteca do QPlay.
            if (key == KeyEvent.KEYCODE_HOME || key == KeyEvent.KEYCODE_BUTTON_MODE ||
                key == KeyEvent.KEYCODE_MENU || key == KeyEvent.KEYCODE_BUTTON_START
            ) {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    nativeRecentsMode = false
                    openLibrary()
                }
                return true
            }
            // B sempre volta para a biblioteca do QPlay. Antes ele repassava o BACK ao Android,
            // que às vezes voltava para o app anterior e às vezes não: por isso parecia aleatório.
            if (key == KeyEvent.KEYCODE_BUTTON_B || key == KeyEvent.KEYCODE_BACK || key == KeyEvent.KEYCODE_ESCAPE) {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    nativeRecentsMode = false
                    openLibrary()
                }
                return true
            }
            // Não bloquear ACTION_UP nem repetições: o seletor nativo do Android precisa
            // receber o ciclo completo das teclas para manter foco e navegação do controle.
            if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount > 0) return false
            when (key) {
                KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_DPAD_UP -> {
                    swipeAwayFocusedRecentTask()
                    return true
                }
                // A abre o app do cartão em foco, em tela cheia (toque no cartão). Sem cartão em foco, vale o A nativo.
                KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    if (tapFocusedRecentTask()) {
                        nativeRecentsMode = false
                        return true
                    }
                    return false
                }
                // Direcional lateral e demais teclas pertencem ao seletor nativo.
                else -> return false
            }
        }
        val isHome = key == KeyEvent.KEYCODE_HOME ||
            key == KeyEvent.KEYCODE_BUTTON_MODE ||
            key == KeyEvent.KEYCODE_MENU
        if (isHome && event.action == KeyEvent.ACTION_UP) {
            ServiceDiag.lastKey = "${KeyEvent.keyCodeToString(key)} (soltar) · dispositivo ${event.deviceId}"
            ServiceDiag.lastKeyAt = System.currentTimeMillis()
        }
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            ServiceDiag.lastKey = "${KeyEvent.keyCodeToString(key)} · dispositivo ${event.deviceId}"
            ServiceDiag.lastKeyAt = System.currentTimeMillis()
            if (isHome) {
                ServiceDiag.homeSeen++
                if (!isSupportedEmulator(foregroundPackage)) ServiceDiag.homeIgnored++
            }
        }
        if (isHome && overlay == null && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            // Atualiza o pacote quando possível; a Home do próprio QPlay também deve abrir o menu.
            refreshForeground()
        }
        val qplayHome = isQPlayHome()
        if (isHome && (isSupportedEmulator(foregroundPackage) || qplayHome)) {
            // HOME abre o menu; com o menu aberto, HOME de novo fecha.
            // Alguns controles mandam mais de um código por aperto: ignora repetições em menos de meio segundo.
            val now = System.currentTimeMillis()
            if (event.action == KeyEvent.ACTION_DOWN) lastHomeDownAt = now
            // Alguns controles só entregam o "soltar" do botão HOME: se não veio o DOWN, vale o UP.
            val trigger = (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) ||
                (event.action == KeyEvent.ACTION_UP && now - lastHomeDownAt > 1500)
            if (trigger) {
                if (now - lastHomeAt > 450) {
                    lastHomeAt = now
                    if (overlay != null) {
                        if (!isClosingSoftware) hideMenu()
                    } else {
                        showMenu()
                    }
                }
            }
            return true
        }
        if (overlay != null) return handleOverlayKey(key, event.action)
        return false
    }

    /**
     * O modo "seletor de apps" só vale enquanto o seletor está mesmo na tela. Antes ele só era desligado pelo B;
     * se você saísse por outro caminho, o HOME deixava de funcionar e o direcional para cima disparava gestos sozinho.
     */
    private fun recentsActive(): Boolean {
        if (!nativeRecentsMode) return false
        if (System.currentTimeMillis() - recentsSince > 120_000L) {
            nativeRecentsMode = false
            return false
        }
        val active = focusedPackage()
        val left = active != null &&
            (active == packageName || isSupportedEmulator(active) ||
                (!isSystemPackage(active) && !active.contains("launcher", ignoreCase = true)))
        if (left) {
            nativeRecentsMode = false
            return false
        }
        return true
    }

    private fun tapAt(x: Float, y: Float): Boolean {
        val path = android.graphics.Path().apply { moveTo(x, y) }
        val gesture = android.accessibilityservice.GestureDescription.Builder()
            .addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        return runCatching { dispatchGesture(gesture, null, null) }.getOrDefault(false)
    }

    /**
     * Fecha tudo pelos apps recentes (botão "Fechar tudo", por baixo do aviso) e volta à biblioteca.
     * O QPlay também é fechado pelo Android e reaberto em seguida; nada se perde (tudo fica salvo).
     */
    private fun closeAllExceptFrontend(message: String = "Fechando os apps…") {
        val dex = dexDisplayId()
        if (dex != null && canForceStop()) {
            foregroundPackage = null
            prefs.edit().remove("dirty_pkg").apply()
            val peanuts = listOfNotNull(prefs.getString("peanuts_pkg", null), prefs.getString("last_emulator_pkg", null)) +
                listOf("dev.nxnative.android", "dev.bananative.android", "dev.nxnative.android.play")
            dexCloseApps((switchEmulatorPackages + peanuts).filter { it != packageName }.distinct(), message, dex)
            return
        }
        if (!canSwipe()) {
            android.widget.Toast.makeText(this, "Desligue e ligue o serviço do QPlay em Acessibilidade (nova permissão).", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        showCover(message, touchable = false)
        nativeRecentsMode = false
        val opened = runCatching { performGlobalAction(GLOBAL_ACTION_RECENTS) }.getOrDefault(false)
        if (!opened) {
            hideCover()
            return
        }
        handler.postDelayed({
            val root = runCatching { rootInActiveWindow }.getOrNull()
            var done = false
            if (root != null) {
                for (label in listOf("Fechar tudo", "Limpar tudo", "Close all", "Clear all")) {
                    val node = root.findAccessibilityNodeInfosByText(label)?.firstOrNull() ?: continue
                    var target: AccessibilityNodeInfo? = node
                    var depth = 0
                    while (target != null && !target.isClickable && depth < 4) {
                        target = target.parent
                        depth++
                    }
                    done = (target != null && target.isClickable && target.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                    if (!done) {
                        val r = android.graphics.Rect()
                        node.getBoundsInScreen(r)
                        done = tapAt(r.centerX().toFloat(), r.centerY().toFloat())
                    }
                    break
                }
            }
            ServiceDiag.forceStop = if (done) "fechar tudo: botão acionado" else "fechar tudo: botão não encontrado"
        }, 1300)
        handler.postDelayed({
            openLibrary()
            whenQPlayFront(7000L) { hideCover() }
        }, 3000)
    }

    /** O seletor nativo só dá foco ao controle na segunda vez; aqui damos o foco ao cartão central logo ao abrir. */
    private fun focusFirstRecentCard() {
        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return
        if (findFocusedNode(root) != null) return
        val dm = resources.displayMetrics
        var best: AccessibilityNodeInfo? = null
        var bestDistance = Int.MAX_VALUE
        fun visit(node: AccessibilityNodeInfo) {
            val r = android.graphics.Rect()
            node.getBoundsInScreen(r)
            val cardSized = r.width() in (dm.widthPixels * 0.12f).toInt()..(dm.widthPixels * 0.85f).toInt() &&
                r.height() > dm.heightPixels * 0.25f
            if (cardSized && node.isFocusable) {
                val distance = Math.abs(r.centerX() - dm.widthPixels / 2)
                if (distance < bestDistance) {
                    bestDistance = distance
                    best = node
                }
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let { visit(it) }
        }
        visit(root)
        best?.let {
            it.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            it.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
        }
    }

    /** Toca no cartão em foco do seletor de apps: o Android abre o app em tela cheia. */
    private fun tapFocusedRecentTask(): Boolean {
        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return false
        val focused = findFocusedNode(root) ?: return false
        val bounds = android.graphics.Rect()
        focused.getBoundsInScreen(bounds)
        val dm = resources.displayMetrics
        // Ignora "foco" em contêineres grandes (a tela toda): só cartões.
        if (bounds.width() <= 0 || bounds.height() <= 0 || bounds.width() > dm.widthPixels * 0.85f) return false
        val path = android.graphics.Path().apply {
            moveTo(bounds.centerX().toFloat(), bounds.centerY().toFloat())
        }
        val gesture = android.accessibilityservice.GestureDescription.Builder()
            .addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        return runCatching { dispatchGesture(gesture, null, null) }.getOrDefault(false)
    }

    /** Depois de fechar um cartão: se não sobrou nenhum app no seletor, volta para a biblioteca. */
    private fun afterRecentsSwipe() {
        if (!nativeRecentsMode) return
        val root = runCatching { rootInActiveWindow }.getOrNull()
        val labels = listOf("Fechar tudo", "Limpar tudo", "Close all", "Clear all")
        val hasCards = root != null && labels.any { label ->
            root.findAccessibilityNodeInfosByText(label)?.isNotEmpty() == true
        }
        if (!hasCards) {
            nativeRecentsMode = false
            openLibrary()
        }
    }

    /**
     * Pacote da janela de aplicativo que tem o foco, em qualquer tela. No DeX o jogo fica no segundo
     * monitor e rootInActiveWindow só enxerga a tela do celular, por isso procuramos em todas as telas.
     */
    private fun focusedPackage(): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val all = windowsOnAllDisplays
                for (i in 0 until all.size()) {
                    for (w in all.valueAt(i)) {
                        if (w.isFocused && w.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION) {
                            val p = w.root?.packageName?.toString()
                            if (p != null) return p
                        }
                    }
                }
            }
        }
        return runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull()
    }

    private fun isQPlayHome(): Boolean =
        runCatching { focusedPackage() == packageName }.getOrDefault(false)

    /** Janela realmente ativa agora (precisa da permissão de ler a tela; sem ela, vale o último estado conhecido). */
    private fun refreshForeground() {
        val active = focusedPackage() ?: return
        when {
            isSupportedEmulator(active) -> foregroundPackage = active
            active == packageName -> Unit
            isSystemPackage(active) -> Unit
            else -> foregroundPackage = null
        }
    }

    /** Teclas do controle com o menu aberto: nenhuma chega ao jogo enquanto ele estiver visível. */
    private fun handleOverlayKey(key: Int, action: Int): Boolean {
        val down = action == KeyEvent.ACTION_DOWN
        var handled = true
        when (key) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_BUTTON_L1 ->
                if (down && !isClosingSoftware) navigate(-1, 0)
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_BUTTON_R1 ->
                if (down && !isClosingSoftware) navigate(1, 0)
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER ->
                if (down && !isClosingSoftware) confirm()
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE ->
                if (down && !isClosingSoftware) cancel()
            KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_BUTTON_X ->
                if (down && !isClosingSoftware && mode == MenuMode.APPS) closeSelectedApp()
            else -> handled = false
        }
        return handled || overlay != null
    }

    /** Alguns controles enviam o direcional como eixo (HAT) em vez de tecla. */
    private fun handleOverlayMotion(event: MotionEvent): Boolean {
        val isJoystick = event.isFromSource(InputDevice.SOURCE_JOYSTICK) ||
            event.isFromSource(InputDevice.SOURCE_GAMEPAD)
        if (!isJoystick || event.action != MotionEvent.ACTION_MOVE) return false

        val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
        val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
        val x = if (hatX != 0f) hatX else event.getAxisValue(MotionEvent.AXIS_X)
        val y = if (hatY != 0f) hatY else event.getAxisValue(MotionEvent.AXIS_Y)
        val dx = if (x < -0.6f) -1 else if (x > 0.6f) 1 else 0
        val dy = if (y < -0.6f) -1 else if (y > 0.6f) 1 else 0
        if (dx != 0 && dx != lastAxisX && !isClosingSoftware) navigate(dx, 0)
        if (dy != 0 && dy != lastAxisY && !isClosingSoftware) navigate(0, dy)
        lastAxisX = dx
        lastAxisY = dy
        return true
    }

    private fun navigate(dx: Int, dy: Int) {
        if (overlay != null && switchActionViews.isNotEmpty()) {
            val step = if (dx != 0) dx else dy
            if (step == 0) return
            switchSelectedIndex = (switchSelectedIndex + step).coerceIn(0, switchActionViews.lastIndex)
            refreshSwitchSelection()
            return
        }
        if (mode == MenuMode.MAIN) {
            val step = if (dy != 0) dy else dx
            if (step == 0) return
            selected = (selected + step).coerceIn(0, mainItems.lastIndex)
            refreshMain()
        } else {
            if (dx != 0) {
                appsSelected = (appsSelected + dx).coerceIn(0, (cardPackages.size - 1).coerceAtLeast(0))
                refreshApps()
            } else if (dy < 0) {
                closeSelectedApp()   // "para cima" fecha o app, como arrastar o cartão no seletor de apps
            }
        }
    }

    private fun confirm() {
        if (overlay != null && switchActionViews.isNotEmpty()) {
            triggerSwitchOption(switchSelectedIndex)
            return
        }
        if (mode == MenuMode.MAIN) mainItems.getOrNull(selected)?.action?.invoke() else openSelectedApp()
    }

    private fun cancel() {
        if (overlay != null && switchActionViews.isNotEmpty()) {
            hideMenu()
            return
        }
        if (mode == MenuMode.APPS) leaveApps() else hideMenu()
    }

    private fun isSupportedEmulator(pkg: String?): Boolean {
        if (pkg.isNullOrBlank()) return false
        if (pkg in switchEmulatorPackages ||
            pkg == "dev.nxnative.android" ||
            pkg == "dev.bananative.android" ||
            pkg == "dev.nxnative.android.play" ||
            pkg.contains("cherry", true)
        ) return true
        // Builds personalizadas (ex.: Peanuts com outro nome de pacote): o QPlay grava o pacote que detectou
        // e o último emulador que ele mesmo abriu.
        return pkg == prefs.getString("peanuts_pkg", null) || pkg == prefs.getString("last_emulator_pkg", null)
    }

    private fun isSystemPackage(pkg: String): Boolean =
        pkg == "android" ||
            pkg.startsWith("com.android.systemui") ||
            pkg.startsWith("com.samsung.android.") ||
            pkg.startsWith("com.sec.android.") ||
            pkg.contains("inputmethod", ignoreCase = true)

    /* ---------------------------------------------------------------- */
    /* Menu do jogo (estilo Nintendo Switch / Horizon OS)                */
    /* ---------------------------------------------------------------- */

    private fun loadPalette() {
        dark = prefs.getBoolean("dark_mode", false)
        val saved = runCatching { prefs.getLong("accent_color", 0L) }.getOrDefault(0L)
        cAccent = if (saved != 0L) ComposeColor(saved.toULong()).toArgb() else 0xFF1FC6B5.toInt()
        cPanel = if (dark) 0xFF3A3A3A.toInt() else 0xFFF5F5F5.toInt()
        cInk = if (dark) 0xFFF4F4F4.toInt() else 0xFF2D2D2D.toInt()
        cMuted = if (dark) 0xFFB5B5B5.toInt() else 0xFF8A8A8A.toInt()
        cCard = if (dark) 0xFF4A4A4A.toInt() else 0xFFFFFFFF.toInt()
    }

    private fun appLabel(pkg: String?): String {
        if (pkg == null) return "QPlay"
        return try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (_: Exception) {
            pkg
        }
    }

    private fun showMenu() {
        if (overlay != null) return
        loadPalette()
        selected = 0
        switchSelectedIndex = 1 // Padrão em "Fechar" como no HTML; DPAD/L1/R1 alterna com "Voltar ao menu"
        isClosingSoftware = false
        menuOpenedFromGame = isSupportedEmulator(foregroundPackage)
        mode = MenuMode.MAIN
        lastAxisX = 0
        lastAxisY = 0
        overlayWm = pickOverlayDisplay()
        val dm = dispMetrics

        val cyan = 0xFF00FFC6.toInt()
        val blue = 0xFF38B6FF.toInt()
        val cardBg = 0xFF2D2D2D.toInt()
        val borderGrey = 0xFF454545.toInt()
        val bannerBg = 0xFF262626.toInt()

        val root = FrameLayout(this).apply {
            setBackgroundColor(0xA6000000.toInt())
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = true
            setOnKeyListener { _, code, event -> handleOverlayKey(code, event.action) }
            setOnGenericMotionListener { _, event -> handleOverlayMotion(event) }
            setOnClickListener {
                if (!isClosingSoftware) hideMenu()
            }
        }

        val modalWidth = dp(680).coerceAtMost((dm.widthPixels * 0.82f).toInt())
        val modalCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            background = GradientDrawable().apply {
                setColor(cardBg)
                cornerRadius = dp(12).toFloat()
            }
            elevation = dp(24).toFloat()
            scaleX = 0.96f
            scaleY = 0.96f
            alpha = 0f
        }

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(30), dp(34), dp(30), dp(34))
        }
        body.addView(TextView(this).apply {
            text = "Fechar este software?"
            setTextColor(0xFFFFFFFF.toInt())
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, spx(21f))
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        })
        body.addView(TextView(this).apply {
            text = "Os dados não salvos serão perdidos."
            setTextColor(0xFFB8B8B8.toInt())
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, spx(14f))
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, 0)
        })
        modalCard.addView(body)

        // Divisória superior dos botões
        modalCard.addView(View(this).apply {
            setBackgroundColor(borderGrey)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)))

        // Linha de ações: "Voltar ao menu" (QPlay) e "Fechar" (endGame)
        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(64))
        }

        val optionTitles = listOf("Voltar ao menu", "Fechar")
        val builtButtons = mutableListOf<FrameLayout>()
        val builtLabels = mutableListOf<TextView>()
        val builtBorders = mutableListOf<View>()

        optionTitles.forEachIndexed { idx, title ->
            val slot = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
                isClickable = true
                setOnClickListener {
                    if (isClosingSoftware) return@setOnClickListener
                    switchSelectedIndex = idx
                    refreshSwitchSelection()
                    triggerSwitchOption(idx)
                }
            }

            val selectionBorderView = View(this).apply {
                background = GradientDrawable().apply {
                    setColor(0x00000000)
                    cornerRadius = dp(6).toFloat()
                    setStroke(dp(2), cyan)
                }
                visibility = View.INVISIBLE
            }
            slot.addView(selectionBorderView, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })

            val labelView = TextView(this).apply {
                text = title
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, spx(17f))
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setTextColor(0xFFFFFFFF.toInt())
            }
            slot.addView(labelView, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ))

            actionsRow.addView(slot)
            builtButtons.add(slot)
            builtLabels.add(labelView)
            builtBorders.add(selectionBorderView)

            if (idx == 0) {
                actionsRow.addView(View(this).apply {
                    setBackgroundColor(borderGrey)
                }, LinearLayout.LayoutParams(dp(1), LinearLayout.LayoutParams.MATCH_PARENT))
            }
        }

        switchActionViews = builtButtons
        switchLabelViews = builtLabels
        switchBorderViews = builtBorders
        modalCard.addView(actionsRow)

        root.addView(modalCard, FrameLayout.LayoutParams(
            modalWidth,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        ))

        // Banner superior "Fechando o software..." com spinner circular pontilhado
        val bannerHeight = dp(84)
        val banner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(bannerBg)
            setPadding(dp(56), 0, dp(56), 0)
            translationY = -bannerHeight.toFloat()
            elevation = dp(18).toFloat()
        }
        banner.addView(TextView(this).apply {
            text = "Fechando o software..."
            setTextColor(0xFFFFFFFF.toInt())
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, spx(22f))
            typeface = Typeface.DEFAULT_BOLD
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val spinnerHolder = FrameLayout(this)
        val dotCount = 8
        val radiusPx = dp(13).toFloat()
        val dotSize = dp(6)
        for (i in 0 until dotCount) {
            val angleRad = Math.toRadians(i * 45.0)
            val dot = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0xFFFFFFFF.toInt())
                }
                alpha = (1f - i * 0.11f).coerceAtLeast(0.12f)
                translationX = (Math.cos(angleRad) * radiusPx).toFloat()
                translationY = (Math.sin(angleRad) * radiusPx).toFloat()
            }
            spinnerHolder.addView(dot, FrameLayout.LayoutParams(dotSize, dotSize, Gravity.CENTER))
        }
        banner.addView(spinnerHolder, FrameLayout.LayoutParams(dp(38), dp(38)))
        switchClosingBanner = banner

        root.addView(banner, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            bannerHeight,
            Gravity.TOP
        ))

        // Pulso da borda ciano/azul no botão em foco
        var pulsePhase = 0f
        val pulseRunnable = object : Runnable {
            override fun run() {
                if (overlay == null || isClosingSoftware) return
                pulsePhase += 0.14f
                val t = ((Math.sin(pulsePhase.toDouble()) + 1.0) * 0.5).toFloat()
                val blended = blendColor(cyan, blue, t)
                switchBorderViews.getOrNull(switchSelectedIndex)?.let { border ->
                    (border.background as? GradientDrawable)?.setStroke(dp(3), blended)
                }
                handler.postDelayed(this, 33L)
            }
        }
        switchPulseRunnable = pulseRunnable

        // Rotação do spinner pontilhado do banner
        var spinAngle = 0f
        val spinRunnable = object : Runnable {
            override fun run() {
                if (overlay == null) return
                spinAngle = (spinAngle + 14f) % 360f
                spinnerHolder.rotation = spinAngle
                handler.postDelayed(this, 24L)
            }
        }
        switchSpinRunnable = spinRunnable

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            android.graphics.PixelFormat.TRANSLUCENT
        )
        params.screenOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        // Cobre também a área da câmera/recorte e as barras do sistema.
        params.flags = params.flags or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        @Suppress("DEPRECATION")
        root.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY

        runCatching {
            overlayParams = params
            overlayWm?.addView(root, params)
            ServiceDiag.menuOpened++
            overlay = root
            root.requestFocus()
            refreshSwitchSelection()
            modalCard.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(180L).start()
            handler.post(pulseRunnable)
            handler.post(spinRunnable)
            root.requestLayout()
            root.invalidate()
        }
    }

    private fun refreshSwitchSelection() {
        val cyan = 0xFF00FFC6.toInt()
        switchLabelViews.forEachIndexed { idx, tv ->
            val selectedNow = idx == switchSelectedIndex
            tv.setTextColor(if (selectedNow) cyan else 0xFFFFFFFF.toInt())
            switchBorderViews.getOrNull(idx)?.visibility = if (selectedNow) View.VISIBLE else View.INVISIBLE
        }
    }

    private fun triggerSwitchOption(index: Int) {
        if (index == 0) {
            // Opção 1: Voltar ao menu (nosso app QPlay)
            playSwitchCloseSound(onlyConfirm = true)
            goToLibrary()
            return
        }

        // Fecha o jogo se o menu veio de um emulador; na biblioteca, fecha o QPlay.
        if (isClosingSoftware) return
        isClosingSoftware = true
        playSwitchCloseSound(onlyConfirm = false)
        switchActionViews.getOrNull(index)?.animate()
            ?.scaleX(0.98f)?.scaleY(0.98f)?.setDuration(90L)
            ?.withEndAction {
                switchActionViews.getOrNull(index)?.animate()
                    ?.scaleX(1f)?.scaleY(1f)?.setDuration(90L)?.start()
            }?.start()
        handler.postDelayed({
            beginClosingUi()
            if (menuOpenedFromGame) endGame() else closeQPlayFromLauncher()
        }, 420L)
    }

    private fun playSwitchCloseSound(onlyConfirm: Boolean) {
        runCatching {
            val sampleRate = 22050
            val durationSec = if (onlyConfirm) 0.10 else 0.45
            val numSamples = (sampleRate * durationSec).toInt()
            val pcm = ShortArray(numSamples)

            for (i in 0 until numSamples) {
                val t = i.toDouble() / sampleRate
                var sample = 0.0

                // 1. Som de confirmação (Botão A no modal): 880Hz -> 1320Hz
                if (t < 0.08) {
                    val p = t / 0.08
                    val freq = 880.0 * Math.pow(1320.0 / 880.0, p)
                    val env = (1.0 - p) * 0.35
                    sample += Math.sin(2.0 * Math.PI * freq * t) * env
                }

                // 2. Som grave/seco de fechamento de software (0.25s depois): 420Hz -> 140Hz
                if (!onlyConfirm && t in 0.25..0.43) {
                    val p = (t - 0.25) / 0.18
                    val freq = 420.0 * Math.pow(140.0 / 420.0, p)
                    val env = (1.0 - p) * 0.45
                    sample += (2.0 * Math.abs(2.0 * ((freq * t) - Math.floor((freq * t) + 0.5))) - 1.0) * env
                }

                pcm[i] = (sample.coerceIn(-1.0, 1.0) * Short.MAX_VALUE).toInt().toShort()
            }

            val track = android.media.AudioTrack.Builder()
                .setAudioAttributes(
                    android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_GAME)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    android.media.AudioFormat.Builder()
                        .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(pcm.size * 2)
                .setTransferMode(android.media.AudioTrack.MODE_STATIC)
                .build()

            track.write(pcm, 0, pcm.size)
            track.play()
            handler.postDelayed({
                runCatching { track.stop(); track.release() }
            }, (durationSec * 1000).toLong() + 120L)
        }
    }

    private fun blendColor(c1: Int, c2: Int, t: Float): Int {
        val clamped = t.coerceIn(0f, 1f)
        val a = ((android.graphics.Color.alpha(c1) * (1f - clamped)) + (android.graphics.Color.alpha(c2) * clamped)).toInt()
        val r = ((android.graphics.Color.red(c1) * (1f - clamped)) + (android.graphics.Color.red(c2) * clamped)).toInt()
        val g = ((android.graphics.Color.green(c1) * (1f - clamped)) + (android.graphics.Color.green(c2) * clamped)).toInt()
        val b = ((android.graphics.Color.blue(c1) * (1f - clamped)) + (android.graphics.Color.blue(c2) * clamped)).toInt()
        return android.graphics.Color.argb(a, r, g, b)
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius.toFloat()
    }

    private fun refreshMain() {
        mainViews.forEachIndexed { index, view ->
            val active = index == selected
            view.background = if (active) rounded(cAccent, dp(12)) else null
            view.setTextColor(if (active) 0xFFFFFFFF.toInt() else cInk)
            view.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        hintView?.text = if (mode == MenuMode.MAIN) "Cima/Baixo: escolher   A: selecionar   B: voltar ao jogo" else
            "Esq/Dir: escolher   X ou Cima: fechar app   A: abrir   B: voltar"
    }

    /* ------------------------ Apps abertos ------------------------ */

    private fun noteRecent(pkg: String) {
        recentApps.remove(pkg)
        recentApps.add(0, pkg)
        while (recentApps.size > 8) recentApps.removeAt(recentApps.lastIndex)
    }

    /**
     * Abre os aplicativos recentes nativos do Android; o menu lateral do QPlay continua sendo a tela principal.
     */
    private fun showApps() {
        hideMenu()
        nativeRecentsMode = true
        recentsSince = System.currentTimeMillis()
        android.widget.Toast.makeText(
            this,
            "X: fechar   A: abrir   B ou HOME: voltar ao QPlay",
            android.widget.Toast.LENGTH_LONG
        ).show()
        val opened = runCatching { performGlobalAction(GLOBAL_ACTION_RECENTS) }.getOrDefault(false)
        if (opened) {
            handler.postDelayed({ if (nativeRecentsMode) focusFirstRecentCard() }, 900)
            handler.postDelayed({ if (nativeRecentsMode) focusFirstRecentCard() }, 1700)
        }
        if (!opened) {
            nativeRecentsMode = false
            handler.post { showMenu() }
            ServiceDiag.forceStop = "Android nao abriu a tela de recentes"
        }
    }

    /**
     * Tenta dispensar o cartão focado simulando o gesto vertical usado pelo Android.
     * A navegação esquerda/direita e a abertura com A permanecem sob controle do Android.
     */
    private fun swipeAwayFocusedRecentTask() {
        val root = rootInActiveWindow
        if (root == null) {
            ServiceDiag.forceStop = "recentes sem janela acessivel"
            return
        }
        val focused = findFocusedNode(root)
        if (focused == null) {
            ServiceDiag.forceStop = "nenhum cartao focado em recentes"
            return
        }
        val bounds = android.graphics.Rect()
        focused.getBoundsInScreen(bounds)
        if (bounds.width() <= 0 || bounds.height() <= 0) {
            ServiceDiag.forceStop = "cartao selecionado sem coordenadas"
            return
        }
        val x = bounds.centerX().toFloat()
        val startY = bounds.centerY().toFloat()
        val endY = (bounds.top - dp(24)).coerceAtLeast(dp(8)).toFloat()
        val path = android.graphics.Path().apply {
            moveTo(x, startY)
            lineTo(x, endY)
        }
        val gesture = android.accessibilityservice.GestureDescription.Builder()
            .addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, 320))
            .build()
        val sent = runCatching {
            dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: android.accessibilityservice.GestureDescription?) {
                    ServiceDiag.forceStop = "gesto de fechar enviado ao Android"
                    handler.postDelayed({ afterRecentsSwipe() }, 1200)
                }
                override fun onCancelled(gestureDescription: android.accessibilityservice.GestureDescription?) {
                    ServiceDiag.forceStop = "Android cancelou o gesto"
                }
            }, handler)
        }.getOrDefault(false)
        if (!sent) ServiceDiag.forceStop = "nao foi possivel enviar o gesto"
    }

    private fun findFocusedNode(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isAccessibilityFocused || node.isFocused) return AccessibilityNodeInfo.obtain(node)
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            val found = findFocusedNode(child)
            if (found != null) return found
        }
        return null
    }

    private fun leaveApps() {
        mode = MenuMode.MAIN
        appsStrip?.visibility = View.GONE
        refreshMain()
    }

    private fun refreshApps() {
        cardViews.forEachIndexed { index, card ->
            val active = index == appsSelected
            card.background = GradientDrawable().apply {
                setColor(cCard)
                cornerRadius = dp(14).toFloat()
                if (active) setStroke(dp(3), cAccent)
            }
            card.findViewWithTag<View>("closeHint")?.visibility = if (active) View.VISIBLE else View.INVISIBLE
        }
        cardViews.getOrNull(appsSelected)?.let { card ->
            appsScroll?.post { appsScroll?.smoothScrollTo((card.left - dp(24)).coerceAtLeast(0), 0) }
        }
    }

    private fun openSelectedApp() {
        val pkg = cardPackages.getOrNull(appsSelected) ?: return
        val current = foregroundPackage
        hideMenu()
        if (pkg == current) return
        val intent = packageManager.getLaunchIntentForPackage(pkg)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) ?: return
        runCatching { startActivity(intent) }
    }

    /**
     * Fecha somente o cartao selecionado. Os demais emuladores continuam em segundo plano,
     * permitindo alternar entre Lemon e Peanuts sem encerrar a outra sessao.
     */
    private fun closeSelectedApp() {
        val pkg = cardPackages.getOrNull(appsSelected) ?: return
        if (closingPackage != null) return
        closingPackage = pkg

        cardViews.getOrNull(appsSelected)?.findViewWithTag<TextView>("closeHint")?.apply {
            text = "Fechando..."
            visibility = View.VISIBLE
        }

        if (pkg == foregroundPackage) foregroundPackage = null
        if (prefs.getString("dirty_pkg", null) == pkg) {
            prefs.edit().remove("dirty_pkg").apply()
        }

        if (canForceStop()) {
            // A parada forcada atua apenas no pacote escolhido, sem encerrar os outros emuladores.
            forceStop(pkg) {
                recentApps.remove(pkg)
                closingPackage = null
            }
        } else {
            runCatching {
                (getSystemService(ACTIVITY_SERVICE) as ActivityManager).killBackgroundProcesses(pkg)
            }
            recentApps.remove(pkg)
            closingPackage = null
            openLibrary()
        }
    }
    /* ------------------------ Ações do menu ------------------------ */

    private fun openLibrary() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        runCatching { startActivity(intent) }
    }

    /** Fecha apenas a tarefa do QPlay quando o menu foi aberto na biblioteca. */
    private fun closeQPlayFromLauncher() {
        handler.postDelayed({
            hideMenu()
            runCatching {
                (getSystemService(ACTIVITY_SERVICE) as ActivityManager).appTasks
                    .firstOrNull()?.finishAndRemoveTask()
            }
            handler.postDelayed({ performGlobalAction(GLOBAL_ACTION_HOME) }, 180L)
        }, 1500L)
    }

    /** Converte o próprio menu na tela de encerramento, sem criar um segundo overlay. */
    private fun beginClosingUi() {
        coverShownAt = System.currentTimeMillis()
        val root = overlay as? FrameLayout ?: return
        // Mantém a confirmação visível e escurece o fundo, como na referência.
        root.setBackgroundColor(0xFF252525.toInt())
        root.isClickable = false
        root.isFocusable = false
        // Sem isto o Android só enxerga o menu (janela ativa) e não consegue ler/clicar nas telas por baixo
        // ("Fechar tudo" dos recentes, "Forçar parada"): o fechamento deixava de acontecer.
        overlayParams?.let { p ->
            p.flags = p.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            runCatching { overlayWm?.updateViewLayout(root, p) }
        }
        // Segurança: a tela de encerramento nunca fica presa.
        handler.postDelayed({ if (isClosingSoftware) hideMenu() }, 20000L)
        // A barra permanece no topo durante o encerramento.
        switchClosingBanner?.animate()?.translationY(0f)?.setDuration(220L)?.start()
    }

    /** Vai para a biblioteca mantendo o jogo aberto em segundo plano. */
    private fun goToLibrary() {
        hideMenu()
        foregroundPackage = null
        openLibrary()
    }

    private fun endGame() {
        // Fecha somente o pacote do jogo atual. Não usar "Fechar tudo" no fluxo do jogo.
        val dex = dexDisplayId()
        val gamePkg = foregroundPackage ?: prefs.getString("last_emulator_pkg", null)
        foregroundPackage = null
        prefs.edit().remove("dirty_pkg").apply()
        if (dex != null && gamePkg != null && canForceStop()) {
            dexCloseApps(listOf(gamePkg), "Fechando o software...", dex)
            return
        }
        // Celular: mesmo comando do "Fechar tudo (menos o QPlay)", que é o caminho que funciona.
        if (canSwipe()) {
            closeAllExceptFrontend("Fechando o software...")
            return
        }
        // Reserva: Informações do app + Forçar parada.
        if (gamePkg != null && canForceStop()) {
            forceStop(gamePkg, "Fechando o software...") {
                whenQPlayFront(7000L) { hideCover() }
            }
            return
        }
        if (canSwipe()) {
            closeGameViaRecents(gamePkg)
            return
        }
        endGameLegacy()
    }

    private fun endGameLegacy() {
        // Se o serviço já "esqueceu" o emulador, usa o último que o QPlay abriu.
        val emulator = foregroundPackage ?: prefs.getString("last_emulator_pkg", null)
        // Não remover o overlay: o spinner precisa permanecer enquanto o jogo fecha.
        foregroundPackage = null
        if (canSwipe()) {
            // Mesmo caminho que você faz com o dedo (apps recentes > arrastar o cartão para cima),
            // feito por baixo da tela de aviso do QPlay.
            prefs.edit().remove("dirty_pkg").apply()
            closeGameViaRecents(emulator)
            return
        }
        if (emulator != null && prefs.getBoolean("force_stop_accessibility", true) && canForceStop()) {
            prefs.edit().remove("dirty_pkg").apply()
            forceStop(emulator) { }
            return
        }
        performGlobalAction(GLOBAL_ACTION_BACK)
        handler.postDelayed({ openLibrary() }, 250)
        if (emulator != null) {
            handler.postDelayed({
                runCatching { (getSystemService(ACTIVITY_SERVICE) as ActivityManager).killBackgroundProcesses(emulator) }
            }, 1200)
        }
    }

    /** O serviço foi (re)ativado com a permissão de gestos? */
    fun canSwipe(): Boolean {
        val caps = serviceInfo?.capabilities ?: return false
        return (caps and AccessibilityServiceInfo.CAPABILITY_CAN_PERFORM_GESTURES) != 0
    }

    /**
     * Encerra o jogo escondido: abre os apps recentes por baixo do aviso, arrasta o cartão do jogo para cima
     * (o jogo em primeiro plano é o cartão central) e volta para a biblioteca.
     */
    private fun closeGameViaRecents(pkg: String?) {
        // O aviso precisa deixar o toque passar, senão o gesto cairia nele em vez do seletor de apps.
        showCover("Encerrando o jogo…", touchable = false)
        nativeRecentsMode = false
        val opened = runCatching { performGlobalAction(GLOBAL_ACTION_RECENTS) }.getOrDefault(false)
        if (!opened) {
            ServiceDiag.forceStop = "Android nao abriu a tela de recentes"
            hideCover()
            performGlobalAction(GLOBAL_ACTION_BACK)
            handler.postDelayed({ openLibrary() }, 250)
            return
        }
        // Com pacote desconhecido não procura pelo nome (poderia achar o cartão do QPlay): arrasta o cartão central.
        val label = if (pkg == null) "" else appLabel(pkg)
        handler.postDelayed({ swipeCardAway(label) }, 1300)
        handler.postDelayed({
            if (pkg != null) {
                runCatching { (getSystemService(ACTIVITY_SERVICE) as ActivityManager).killBackgroundProcesses(pkg) }
            }
            openLibrary()
            handler.postDelayed({ hideCover() }, 900)
        }, 2900)
    }

    private fun swipeCardAway(label: String) {
        val dm = resources.displayMetrics
        var x = dm.widthPixels / 2f
        val root = runCatching { rootInActiveWindow }.getOrNull()
        if (root != null && label.isNotBlank()) {
            val node = root.findAccessibilityNodeInfosByText(label)?.firstOrNull()
            if (node != null) {
                val r = android.graphics.Rect()
                node.getBoundsInScreen(r)
                if (r.width() > 0 && r.centerX() in 0..dm.widthPixels) x = r.centerX().toFloat()
            }
        }
        val path = android.graphics.Path().apply {
            moveTo(x, dm.heightPixels * 0.5f)
            lineTo(x, dm.heightPixels * 0.06f)
        }
        val gesture = android.accessibilityservice.GestureDescription.Builder()
            .addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, 280))
            .build()
        val sent = runCatching { dispatchGesture(gesture, null, null) }.getOrDefault(false)
        ServiceDiag.forceStop = if (sent) "gesto de encerrar enviado (recentes)" else "nao foi possivel enviar o gesto"
    }

    private fun hideMenu() {
        switchPulseRunnable?.let { handler.removeCallbacks(it) }
        switchSpinRunnable?.let { handler.removeCallbacks(it) }
        switchPulseRunnable = null
        switchSpinRunnable = null
        isClosingSoftware = false
        menuOpenedFromGame = false
        switchActionViews = emptyList()
        switchLabelViews = emptyList()
        switchBorderViews = emptyList()
        switchClosingBanner = null

        val view = overlay ?: return
        runCatching { overlayWm?.removeView(view) }
        overlay = null
        mainViews = emptyList()
        cardViews = emptyList()
        appsStrip = null
        appsScroll = null
        appsRow = null
        hintView = null
        mode = MenuMode.MAIN
        lastAxisX = 0
        lastAxisY = 0
    }

    /* ---------------------------------------------------------------- */
    /* Parada forçada do emulador (Informações do app > Forçar parada)   */
    /* ---------------------------------------------------------------- */

    /** Só funciona se o serviço foi (re)ativado depois de ganhar a permissão de ler a tela. */
    fun canForceStop(): Boolean {
        val caps = serviceInfo?.capabilities ?: return false
        return (caps and AccessibilityServiceInfo.CAPABILITY_CAN_RETRIEVE_WINDOW_CONTENT) != 0
    }

    /**
     * Abre as Informações do app do emulador, toca em "Forçar parada" e confirma.
     * É o mesmo que o usuário faria com o dedo; o Android não oferece API pública para encerrar outro app em primeiro plano.
     * Ao terminar, traz o QPlay de volta e chama [done].
     */
    fun forceStop(pkg: String, message: String = "Encerrando o jogo…", done: () -> Unit) {
        showCover(message)
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
        try {
            startActivity(intent)
        } catch (_: Exception) {
            ServiceDiag.forceStop = "não abriu as Informações do app"
            hideCover()
            done()
            return
        }
        var stage = 0
        var tries = 0
        val tick = object : Runnable {
            override fun run() {
                tries++
                var finished = false
                val root = rootInActiveWindow
                if (root != null) {
                    if (stage == 0) {
                        val button = findClickable(root, FORCE_LABELS)
                        if (button != null) {
                            if (!button.isEnabled) {
                                ServiceDiag.forceStop = "botão desativado (emulador já estava parado)"
                                finished = true
                            } else if (button.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                                stage = 1
                            }
                        }
                    } else {
                        val ok = findClickable(root, CONFIRM_LABELS)
                        if (ok != null && ok.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                            ServiceDiag.forceStop = "concluída"
                            finished = true
                        }
                    }
                }
                if (!finished && tries > 24) {
                    ServiceDiag.forceStop = if (stage == 0) "não achei o botão Forçar parada" else "não achei a confirmação"
                    finished = true
                }
                if (finished) finishForceStop(pkg, done) else handler.postDelayed(this, 180)
            }
        }
        handler.postDelayed(tick, 500)
    }

    /** Traz o QPlay para a frente (no DeX, no monitor externo), por cima das janelas de Informações do app. */
    private fun bringQPlayToFront(displayId: Int?) {
        runCatching {
            (getSystemService(ACTIVITY_SERVICE) as ActivityManager).appTasks.firstOrNull()?.moveToFront()
        }
        val back = Intent(this, MainActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }
        if (displayId != null) {
            val options = android.app.ActivityOptions.makeBasic().setLaunchDisplayId(displayId).toBundle()
            if (runCatching { startActivity(back, options) }.isSuccess) return
        }
        runCatching { startActivity(back) }
    }

    /**
     * Modo DeX: para cada app, abre as Informações do app no monitor externo, toca em "Forçar parada" e confirma,
     * lendo as janelas daquele monitor. O caminho do celular (Recents) não é tocado.
     */
    private fun dexCloseApps(pkgs: List<String>, message: String, displayId: Int) {
        showCover(message)
        val queue = ArrayDeque(pkgs.filter { p ->
            runCatching { packageManager.getPackageInfo(p, 0) }.isSuccess
        })
        fun displayRoots(): List<AccessibilityNodeInfo> = runCatching {
            val all = windowsOnAllDisplays
            val ids = (0 until all.size()).map { all.keyAt(it) }.sortedBy { if (it == displayId) 0 else 1 }
            ids.flatMap { id -> all.get(id).orEmpty().mapNotNull { it.root } }
        }.getOrDefault(emptyList())

        fun finishAll() {
            bringQPlayToFront(displayId)
            // As janelas de Informações do app ficam abertas no DeX; traz o QPlay de novo caso ainda esteja atrás.
            handler.postDelayed({ bringQPlayToFront(displayId) }, 700)
            val remaining = (2500L - (System.currentTimeMillis() - coverShownAt)).coerceAtLeast(0L)
            handler.postDelayed({ whenQPlayFront(7000L) { hideCover() } }, remaining)
        }

        fun next() {
            val pkg = queue.removeFirstOrNull()
            if (pkg == null) { finishAll(); return }
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
            val options = android.app.ActivityOptions.makeBasic().setLaunchDisplayId(displayId).toBundle()
            if (runCatching { startActivity(intent, options) }.isFailure) {
                ServiceDiag.forceStop = "DeX: não abriu as Informações do app"
                next()
                return
            }
            var stage = 0
            var tries = 0
            var disabledSince = 0L
            val tick = object : Runnable {
                override fun run() {
                    tries++
                    var finished = false
                    for (root in displayRoots()) {
                        if (stage == 0) {
                            val button = findClickable(root, FORCE_LABELS)
                            if (button != null) {
                                if (!button.isEnabled) {
                                    // A tela de Informações carrega o botão desativado por um instante; só vale "já parado"
                                    // se ele continuar desativado por 1 s (antes isso encerrava cedo demais e o app ficava aberto).
                                    if (disabledSince == 0L) disabledSince = System.currentTimeMillis()
                                    if (System.currentTimeMillis() - disabledSince >= 1000L) {
                                        ServiceDiag.forceStop = "DeX: já estava parado ($pkg)"
                                        finished = true
                                    }
                                } else {
                                    disabledSince = 0L
                                    if (button.performAction(AccessibilityNodeInfo.ACTION_CLICK)) stage = 1
                                }
                                break
                            }
                        } else {
                            val ok = findClickable(root, CONFIRM_LABELS)
                            if (ok != null && ok.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                                ServiceDiag.forceStop = "DeX: concluída ($pkg)"
                                finished = true
                                break
                            }
                        }
                    }
                    if (!finished && tries > 40) {
                        ServiceDiag.forceStop = "DeX: " + (if (stage == 0) "não achei Forçar parada" else "não achei a confirmação") + " ($pkg)"
                        runCatching { (getSystemService(ACTIVITY_SERVICE) as ActivityManager).killBackgroundProcesses(pkg) }
                        finished = true
                    }
                    if (finished) {
                        // Fecha a janela de Informações do app (Voltar fecha a tarefa) e segue para o próximo.
                        if (focusedPackage()?.contains("settings", ignoreCase = true) == true) {
                            performGlobalAction(GLOBAL_ACTION_BACK)
                        }
                        handler.postDelayed({ next() }, 250)
                    } else handler.postDelayed(this, 150)
                }
            }
            handler.postDelayed(tick, 500)
        }
        next()
    }

    private fun finishForceStop(pkg: String, done: () -> Unit) {
        val result = ServiceDiag.forceStop
        val ok = result == "concluída" || result.startsWith("botão desativado")
        if (!ok) {
            // Mostra o motivo na hora e tenta o método simples como reserva.
            android.widget.Toast.makeText(this, "Não consegui encerrar o app: $result", android.widget.Toast.LENGTH_LONG).show()
            runCatching { (getSystemService(ACTIVITY_SERVICE) as ActivityManager).killBackgroundProcesses(pkg) }
        }
        performGlobalAction(GLOBAL_ACTION_BACK)
        handler.postDelayed({
            // No celular, igual a antes; no DeX, também traz o QPlay para a frente no monitor externo.
            val dexId = dexDisplayId()
            if (dexId != null) {
                bringQPlayToFront(dexId)
            } else {
                val intent = Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                runCatching { startActivity(intent) }
            }
            // Com o QPlay de volta à frente, o Android permite que ele abra o próximo jogo.
            // O aviso fica pelo menos 4 s na tela; o próximo jogo só abre depois disso.
            val remaining = (4000L - (System.currentTimeMillis() - coverShownAt)).coerceAtLeast(0L)
            handler.postDelayed({
                done()
                handler.postDelayed({ hideCover() }, 900)
            }, 550 + remaining)
        }, 300)
    }

    /** Tela de aviso do QPlay por cima das telas do Android enquanto o jogo é encerrado, para não aparecerem. */
    private fun showCover(message: String, touchable: Boolean = true) {
        // Quando o menu já está aberto, ele próprio vira a tela animada de encerramento.
        if (isClosingSoftware && overlay != null) return
        if (cover != null) return
        coverWm = pickOverlayDisplay()
        coverShownAt = System.currentTimeMillis()
        loadPalette()

        val root = FrameLayout(this).apply {
            setBackgroundColor(0xFF242424.toInt())
            isClickable = touchable
        }

        // Barra superior no mesmo padrão da tela aprovada: texto à esquerda e spinner à direita.
        val topBar = FrameLayout(this).apply {
            setBackgroundColor(0xFF242424.toInt())
        }
        val header = TextView(this).apply {
            text = "Fechando o software..."
            setTextColor(0xFFFFFFFF.toInt())
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, spx(26f))
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(36), 0, dp(12), 0)
        }
        topBar.addView(header, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT,
            Gravity.START
        ))

        val spinnerHolder = FrameLayout(this)
        val dotCount = 10
        val radius = dp(17).toFloat()
        val dotSize = dp(8)
        for (i in 0 until dotCount) {
            val angle = Math.toRadians(i * 36.0)
            val dot = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0xFFFFFFFF.toInt())
                }
                alpha = (1f - i * 0.075f).coerceAtLeast(0.18f)
                translationX = (Math.cos(angle) * radius).toFloat()
                translationY = (Math.sin(angle) * radius).toFloat()
            }
            spinnerHolder.addView(dot, FrameLayout.LayoutParams(dotSize, dotSize, Gravity.CENTER))
        }
        topBar.addView(spinnerHolder, FrameLayout.LayoutParams(dp(54), dp(54), Gravity.END or Gravity.CENTER_VERTICAL).apply {
            rightMargin = dp(34)
        })
        root.addView(topBar, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, dp(108), Gravity.TOP
        ))
        root.addView(View(this).apply { setBackgroundColor(0xFF303030.toInt()) },
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(1), Gravity.TOP).apply {
                topMargin = dp(108)
            })

        // Modal central preserva a confirmação que aparece na referência.
        val modal = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(0xFF2D2D2D.toInt())
                cornerRadius = dp(18).toFloat()
            }
            elevation = dp(20).toFloat()
            isClickable = true
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(28), dp(34), dp(28), dp(34))
        }
        body.addView(TextView(this).apply {
            text = "Fechar este software?"
            setTextColor(0xFFFFFFFF.toInt())
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, spx(24f))
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        })
        body.addView(TextView(this).apply {
            text = "Os dados não salvos serão perdidos."
            setTextColor(0xFFB8B8B8.toInt())
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, spx(18f))
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, 0)
        })
        modal.addView(body, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        modal.addView(View(this).apply { setBackgroundColor(0xFF454545.toInt()) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)))
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        listOf("Voltar ao menu", "Fechar").forEachIndexed { index, label ->
            val button = FrameLayout(this).apply {
                background = GradientDrawable().apply {
                    setColor(0xFF2D2D2D.toInt())
                    if (index == 1) setStroke(dp(3), 0xFF00DCC5.toInt())
                }
                addView(TextView(this@GameMenuAccessibilityService).apply {
                    text = label
                    setTextColor(if (index == 1) 0xFF00E8C4.toInt() else 0xFFFFFFFF.toInt())
                    setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, spx(20f))
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            }
            actions.addView(button, LinearLayout.LayoutParams(0, dp(76), 1f))
        }
        modal.addView(actions)
        root.addView(modal, FrameLayout.LayoutParams(
            (dispMetrics.widthPixels * 0.82f).toInt().coerceAtLeast(dp(300)),
            dp(350),
            Gravity.CENTER
        ))

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                (if (touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),
            android.graphics.PixelFormat.OPAQUE
        )
        params.screenOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        runCatching {
            coverWm?.addView(root, params)
            cover = root
        }

        var angle = 0f
        val spinner = object : Runnable {
            override fun run() {
                if (cover !== root) return
                angle = (angle + 14f) % 360f
                spinnerHolder.rotation = angle
                handler.postDelayed(this, 24L)
            }
        }
        coverSpinRunnable = spinner
        handler.post(spinner)

        // Segurança: a tela nunca fica presa; o fluxo normal também a remove ao concluir.
        handler.postDelayed({ hideCover() }, 12000L)
    }

    /**
     * Exibe a tela preta aprovada acima do jogo enquanto o Android inicia o emulador.
     * O serviço mantém o overlay visível mesmo depois que a Activity do QPlay vai para segundo plano.
     */
    fun showGameLaunchCover() {
        hideGameLaunchCover()
        val wm = pickOverlayDisplay() ?: return
        val root = FrameLayout(this).apply { setBackgroundColor(0xFF0D0D0D.toInt()) }
        val brand = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val joyPair = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val left = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                setColor(android.graphics.Color.TRANSPARENT)
                setStroke(dp(3), 0xFFFFFFFF.toInt())
                cornerRadii = floatArrayOf(dp(13).toFloat(), dp(13).toFloat(), 0f, 0f, 0f, 0f, dp(13).toFloat(), dp(13).toFloat())
            }
        }
        left.addView(View(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFFFFFFFF.toInt()) }
        }, FrameLayout.LayoutParams(dp(7), dp(7), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(10) })
        val right = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                setColor(0xFFFFFFFF.toInt())
                cornerRadii = floatArrayOf(0f, 0f, dp(13).toFloat(), dp(13).toFloat(), dp(13).toFloat(), dp(13).toFloat(), 0f, 0f)
            }
        }
        right.addView(View(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF0D0D0D.toInt()) }
        }, FrameLayout.LayoutParams(dp(7), dp(7), Gravity.CENTER))
        joyPair.addView(left, LinearLayout.LayoutParams(dp(23), dp(54)))
        joyPair.addView(right, LinearLayout.LayoutParams(dp(23), dp(54)).apply { leftMargin = dp(6) })
        brand.addView(joyPair)
        val wordmark = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
            addView(TextView(this@GameMenuAccessibilityService).apply {
                text = "NINTENDO"
                setTextColor(0xFFFFFFFF.toInt())
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, spx(9f))
                typeface = Typeface.DEFAULT_BOLD
                letterSpacing = 0.22f
            })
            addView(TextView(this@GameMenuAccessibilityService).apply {
                text = "SWITCH"
                setTextColor(0xFFFFFFFF.toInt())
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, spx(23f))
                typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            })
        }
        brand.addView(wordmark)
        root.addView(brand, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.END
        ).apply { rightMargin = dp(84); bottomMargin = dp(72) })
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            android.graphics.PixelFormat.OPAQUE
        )
        params.screenOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        runCatching { wm.addView(root, params); launchCover = root; coverWm = wm }
        launchCoverActive = true
        val bob = android.animation.ObjectAnimator.ofFloat(right, View.TRANSLATION_Y, -dp(9).toFloat(), 0f).apply {
            duration = 675L
            repeatMode = android.animation.ValueAnimator.REVERSE
            repeatCount = android.animation.ValueAnimator.INFINITE
            start()
        }
        root.tag = bob
        val timeout = Runnable { hideGameLaunchCover() }
        launchCoverHideRunnable = timeout
        handler.postDelayed(timeout, 8000L)
        // Assim que o emulador estiver mesmo na frente, a tela sai logo (não espera o prazo).
        launchCoverShownAt = System.currentTimeMillis()
        lastGameEventAt = 0L
        val poll = object : Runnable {
            override fun run() {
                if (!launchCoverActive || launchCover !== root) return
                val now = System.currentTimeMillis()
                val front = focusedPackage()
                val gameInFront = front != null && front != packageName && isSupportedEmulator(front)
                // O jogo "iniciou" quando o emulador está na frente e parou de trocar de tela por um tempo.
                val quiet = lastGameEventAt != 0L && now - lastGameEventAt >= 1300L
                val shownLongEnough = now - launchCoverShownAt >= 2200L
                // Se nenhuma troca de tela foi anunciada, basta o emulador estar na frente por mais alguns segundos.
                val noEventsButFront = gameInFront && lastGameEventAt == 0L && now - launchCoverShownAt >= 4500L
                if ((gameInFront && quiet && shownLongEnough) || noEventsButFront) { hideGameLaunchCover(); return }
                handler.postDelayed(this, 250L)
            }
        }
        handler.postDelayed(poll, 400L)
    }

    fun hideGameLaunchCover() {
        launchCoverHideRunnable?.let { handler.removeCallbacks(it) }
        launchCoverHideRunnable = null
        launchCoverActive = false
        val view = launchCover ?: return
        (view.tag as? android.animation.ObjectAnimator)?.cancel()
        view.animate().alpha(0f).setDuration(550L).withEndAction {
            runCatching { coverWm?.removeView(view) }
            if (launchCover === view) launchCover = null
        }.start()
    }

    /** Executa [then] quando o QPlay estiver mesmo na frente (tenta trazê-lo de novo se demorar) ou ao fim do prazo. */
    private fun whenQPlayFront(timeoutMs: Long, then: () -> Unit) {
        val start = System.currentTimeMillis()
        var ticks = 0
        val r = object : Runnable {
            override fun run() {
                val elapsed = System.currentTimeMillis() - start
                if (focusedPackage() == packageName) {
                    ServiceDiag.forceStop = "voltou ao QPlay em ${elapsed} ms"
                    handler.postDelayed({ then() }, 350L)
                    return
                }
                if (elapsed > timeoutMs) {
                    ServiceDiag.forceStop = "QPlay não confirmou a volta (prazo)"
                    then()
                    return
                }
                ticks++
                if (ticks % 6 == 0) bringQPlayToFront(dexDisplayId())
                handler.postDelayed(this, 250L)
            }
        }
        handler.post(r)
    }

    private fun hideCover() {
        coverSpinRunnable?.let { handler.removeCallbacks(it) }
        coverSpinRunnable = null
        if (isClosingSoftware && overlay != null) {
            hideMenu()
            return
        }
        val view = cover ?: return
        runCatching { coverWm?.removeView(view) }
        cover = null
    }

    private fun findClickable(root: AccessibilityNodeInfo, labels: List<String>): AccessibilityNodeInfo? {
        for (label in labels) {
            val nodes = root.findAccessibilityNodeInfosByText(label) ?: continue
            for (node in nodes) {
                val text = node.text?.toString()?.trim().orEmpty()
                if (!text.equals(label, ignoreCase = true)) continue
                var target: AccessibilityNodeInfo? = node
                var depth = 0
                while (target != null && !target.isClickable && depth < 4) {
                    target = target.parent
                    depth++
                }
                if (target != null && target.isClickable) return target
            }
        }
        return null
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        runCatching { prefs.unregisterOnSharedPreferenceChangeListener(prefsListener) }
        hideMenu()
        hideCover()
        foregroundPackage = null
        super.onDestroy()
    }
}