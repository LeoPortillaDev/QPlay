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
    private var closeFlowOverlay: View? = null
    private var closeFlowStage = 0
    private var closeFlowSelection = 1
    private var cover: View? = null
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

    // Tela onde o menu e a tela de espera são desenhados (no DeX, o segundo monitor onde o jogo roda).
    private var dispOverride: android.util.DisplayMetrics? = null
    private val dispMetrics: android.util.DisplayMetrics get() = dispOverride ?: resources.displayMetrics
    private var overlayWm: WindowManager? = null
    private var coverWm: WindowManager? = null

    /** Id do segundo monitor (DeX) onde o jogo ou o QPlay estão, ou null no uso normal pelo celular. */
    private fun dexDisplayId(): Int? {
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
                    if (closeFlowOverlay == null) {
                        if (isSupportedEmulator(foregroundPackage)) startCloseFlow()
                        else if (overlay != null) hideMenu() else showMenu()
                    }
                }
            }
            return true
        }
        if (closeFlowOverlay != null) return handleCloseFlowKey(key, event.action)
        if (overlay != null) return handleOverlayKey(key, event.action)
        return false
    }

    private fun startCloseFlow() {
        if (closeFlowOverlay != null) return
        hideMenu()
        closeFlowStage = 1
        val root = FrameLayout(this).apply {
            setBackgroundColor(0xFFE60012.toInt())
            isFocusable = true
            isFocusableInTouchMode = true
            setOnKeyListener { _, code, event -> handleCloseFlowKey(code, event.action) }
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        val left = TextView(this).apply { text = "▯"; textSize = 104f; setTextColor(-1); typeface = Typeface.DEFAULT_BOLD }
        val right = TextView(this).apply { text = "▮"; textSize = 104f; setTextColor(-1); typeface = Typeface.DEFAULT_BOLD }
        row.addView(left); row.addView(right)
        root.addView(row, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        val brand = TextView(this).apply {
            text = "NINTENDO\nSWITCH"; gravity = Gravity.CENTER; setTextColor(-1)
            textSize = 26f; letterSpacing = 0.12f; typeface = Typeface.create("sans-serif-black", Typeface.BOLD); alpha = 0f
        }
        root.addView(brand, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER).apply { topMargin = dp(210) })
        val wm = pickOverlayDisplay()
        overlayWm = wm
        val params = WindowManager.LayoutParams(-1, -1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            android.graphics.PixelFormat.OPAQUE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        runCatching { wm?.addView(root, params); closeFlowOverlay = root; root.requestFocus() }.onFailure {
            closeFlowOverlay = null; showCloseConfirmation(); return
        }
        left.translationX = -dp(180).toFloat()
        right.translationY = -dp(240).toFloat()
        left.animate().translationX(0f).setDuration(480).setInterpolator(android.view.animation.OvershootInterpolator(1.25f)).start()
        right.animate().translationY(0f).setStartDelay(160).setDuration(480).setInterpolator(android.view.animation.OvershootInterpolator(1.25f)).start()
        brand.animate().alpha(1f).setStartDelay(620).setDuration(280).start()
        handler.postDelayed({ if (closeFlowStage == 1) { removeCloseFlowOverlay(); showCloseConfirmation() } }, 1150)
    }

    private fun showCloseConfirmation() {
        closeFlowStage = 2
        closeFlowSelection = 1
        val root = FrameLayout(this).apply {
            setBackgroundColor(0xA6000000.toInt()); isFocusable = true; isFocusableInTouchMode = true
            setOnKeyListener { _, code, event -> handleCloseFlowKey(code, event.action) }
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(34), dp(30), dp(34), dp(24))
            background = GradientDrawable().apply { setColor(0xFF2D2D2D.toInt()); cornerRadius = dp(14).toFloat() }
        }
        card.addView(TextView(this).apply {
            text = "Fechar este software?"; textSize = 25f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(-1); gravity = Gravity.CENTER
        })
        card.addView(TextView(this).apply {
            text = "Os dados não salvos serão perdidos."; textSize = 16f; setTextColor(0xFFE2E2E2.toInt())
            gravity = Gravity.CENTER; setPadding(0, dp(14), 0, dp(28))
        })
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        val cancel = TextView(this).apply {
            text = "Cancelar"; textSize = 17f; gravity = Gravity.CENTER; setTextColor(-1)
            setPadding(dp(24), dp(14), dp(24), dp(14)); setOnClickListener { cancelCloseFlow() }
        }
        val close = TextView(this).apply {
            text = "Fechar"; textSize = 17f; gravity = Gravity.CENTER; setTextColor(-1)
            setPadding(dp(24), dp(14), dp(24), dp(14)); setOnClickListener { confirmCloseFlow() }
        }
        actions.addView(cancel); actions.addView(close); card.addView(actions)
        root.addView(card, FrameLayout.LayoutParams((dispMetrics.widthPixels * 0.72f).toInt().coerceAtMost(dp(770)), -2, Gravity.CENTER))
        val wm = pickOverlayDisplay(); overlayWm = wm
        val params = WindowManager.LayoutParams(-1, -1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            android.graphics.PixelFormat.TRANSLUCENT)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        runCatching { wm?.addView(root, params); closeFlowOverlay = root; root.requestFocus() }.onFailure {
            closeFlowOverlay = null; endGame(); return
        }
        updateCloseSelection(cancel, close)
    }

    private fun updateCloseSelection(cancel: TextView, close: TextView) {
        listOf(cancel, close).forEachIndexed { index, view ->
            val active = index == closeFlowSelection
            view.background = GradientDrawable().apply {
                setColor(if (active) 0xFF3A3A3A.toInt() else 0xFF2D2D2D.toInt())
                cornerRadius = dp(8).toFloat()
                if (active) setStroke(dp(3), 0xFF00FFC6.toInt())
            }
            view.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
    }

    private fun handleCloseFlowKey(key: Int, action: Int): Boolean {
        if (action != KeyEvent.ACTION_DOWN) return true
        if (closeFlowStage == 1) {
            if (key == KeyEvent.KEYCODE_BUTTON_B || key == KeyEvent.KEYCODE_BACK || key == KeyEvent.KEYCODE_ESCAPE) cancelCloseFlow()
            return true
        }
        when (key) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1 -> {
                closeFlowSelection = 1 - closeFlowSelection
                val row = closeFlowOverlay?.let { findActionsRow(it) }
                val cancel = row?.getChildAt(0) as? TextView
                val close = row?.getChildAt(1) as? TextView
                if (cancel != null && close != null) updateCloseSelection(cancel, close)
            }
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER ->
                if (closeFlowSelection == 1) confirmCloseFlow() else cancelCloseFlow()
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> cancelCloseFlow()
        }
        return true
    }

    private fun findActionsRow(view: View): LinearLayout? {
        if (view is LinearLayout && view.childCount == 2 && view.getChildAt(0) is TextView && view.getChildAt(1) is TextView) return view
        if (view is android.view.ViewGroup) for (i in 0 until view.childCount) findActionsRow(view.getChildAt(i))?.let { return it }
        return null
    }

    private fun cancelCloseFlow() { removeCloseFlowOverlay(); closeFlowStage = 0 }
    private fun confirmCloseFlow() { removeCloseFlowOverlay(); closeFlowStage = 0; endGame() }
    private fun removeCloseFlowOverlay() {
        val view = closeFlowOverlay ?: return
        runCatching { overlayWm?.removeView(view) }
        closeFlowOverlay = null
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
            hideMenu()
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
        hideMenu()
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
            handler.postDelayed({ hideCover() }, 900)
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

    /** Confirma a Home do QPlay sem apagar o último emulador conhecido em segundo plano. */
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
            KeyEvent.KEYCODE_DPAD_UP -> if (down) navigate(0, -1)
            KeyEvent.KEYCODE_DPAD_DOWN -> if (down) navigate(0, 1)
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_BUTTON_L1 -> if (down) navigate(-1, 0)
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_BUTTON_R1 -> if (down) navigate(1, 0)
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER -> if (down) confirm()
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> if (down) cancel()
            KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_BUTTON_X -> if (down && mode == MenuMode.APPS) closeSelectedApp()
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
        if (dx != 0 && dx != lastAxisX) navigate(dx, 0)
        if (dy != 0 && dy != lastAxisY) navigate(0, dy)
        lastAxisX = dx
        lastAxisY = dy
        return true
    }

    private fun navigate(dx: Int, dy: Int) {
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
        if (mode == MenuMode.MAIN) mainItems.getOrNull(selected)?.action?.invoke() else openSelectedApp()
    }

    private fun cancel() {
        if (mode == MenuMode.APPS) leaveApps() else hideMenu()
    }

    private fun isSupportedEmulator(pkg: String?): Boolean {
        if (pkg.isNullOrBlank()) return false
        if (pkg in switchEmulatorPackages ||
            pkg == "dev.nxnative.android" ||
            pkg == "dev.bananative.android" ||
            pkg == "dev.nxnative.android.play"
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
    /* Menu do jogo (painel lateral estilo console)                      */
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

    private fun loadAvatar(): android.graphics.Bitmap? {
        val uri = prefs.getString("profile_avatar_uri", null)?.let(Uri::parse) ?: return null
        return try {
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (bounds.outWidth / sample > 256 || bounds.outHeight / sample > 256) sample *= 2
            val bmp = contentResolver.openInputStream(uri)?.use {
                android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
            } ?: return null
            val orientation = contentResolver.openInputStream(uri)?.use {
                android.media.ExifInterface(it).getAttributeInt(
                    android.media.ExifInterface.TAG_ORIENTATION,
                    android.media.ExifInterface.ORIENTATION_NORMAL
                )
            } ?: android.media.ExifInterface.ORIENTATION_NORMAL
            val degrees = when (orientation) {
                android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
            if (degrees == 0f) bmp else {
                val m = android.graphics.Matrix().apply { postRotate(degrees) }
                android.graphics.Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun buildAvatar(name: String, size: Int): View {
        val oval = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(cAccent)
        }
        val bitmap = loadAvatar()
        if (bitmap != null) {
            return android.widget.ImageView(this).apply {
                scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                setImageBitmap(bitmap)
                background = oval
                clipToOutline = true
                outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
            }
        }
        return TextView(this).apply {
            text = name.trim().take(1).uppercase()
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = oval
        }
    }

    private fun showMenu() {
        if (overlay != null) return
        loadPalette()
        selected = 0
        mode = MenuMode.MAIN
        lastAxisX = 0
        lastAxisY = 0
        overlayWm = pickOverlayDisplay()
        val dm = dispMetrics
        val panelWidth = maxOf((dm.widthPixels * 0.36f).toInt(), dp(270)).coerceAtMost(dm.widthPixels)

        val openedFromQPlayHome = isQPlayHome() && !isSupportedEmulator(foregroundPackage)
        mainItems = if (openedFromQPlayHome) {
            // Na biblioteca: gerenciar o que está aberto.
            // No DeX o seletor de apps do Android não aceita o controle, então "Apps abertos" só aparece no celular.
            val inDex = dexDisplayId() != null
            listOfNotNull(
                MenuItem("Continuar") { hideMenu() },
                if (inDex) null else MenuItem("Apps abertos") { showApps() },
                MenuItem("Fechar tudo (menos o QPlay)") { closeAllExceptFrontend() }
            )
        } else {
            // Dentro de um jogo: só continuar ou fechar.
            listOf(
                MenuItem("Continuar jogo") { hideMenu() },
                MenuItem("Fechar jogo") { endGame() }
            )
        }

        val root = FrameLayout(this).apply {
            setBackgroundColor(0xCC000000.toInt())
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = true
            setOnKeyListener { _, code, event -> handleOverlayKey(code, event.action) }
            setOnGenericMotionListener { _, event -> handleOverlayMotion(event) }
        }

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(22), dp(20), dp(14))
            background = GradientDrawable().apply {
                setColor(cPanel)
                val r = dp(22).toFloat()
                cornerRadii = floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f)
            }
            elevation = dp(10).toFloat()
        }

        // Perfil: foto + nome (os mesmos de Configurações > Perfil) e o que está rodando.
        val name = prefs.getString("display_name", "").orEmpty().ifBlank { "Jogador" }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val avatarSize = dp(54)
        header.addView(buildAvatar(name, avatarSize), LinearLayout.LayoutParams(avatarSize, avatarSize))
        val nameColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
        }
        nameColumn.addView(TextView(this).apply {
            text = name
            setTextColor(cInk)
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        nameColumn.addView(TextView(this).apply {
            text = "Jogando: " + appLabel(foregroundPackage)
            setTextColor(cMuted)
            textSize = 12f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        header.addView(nameColumn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        panel.addView(header)

        val divider = View(this).apply { setBackgroundColor(cAccent) }
        panel.addView(divider, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(3)).apply {
            topMargin = dp(16)
            bottomMargin = dp(10)
        })

        mainViews = mainItems.mapIndexed { index, item ->
            TextView(this).apply {
                text = item.label
                textSize = 16f
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                setPadding(dp(16), dp(12), dp(16), dp(12))
                isClickable = true
                setOnClickListener { selected = index; refreshMain(); confirm() }
                panel.addView(this, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(6) })
            }
        }

        panel.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        val hint = TextView(this).apply {
            setTextColor(cMuted)
            textSize = 12f
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(10), dp(4), dp(0))
        }
        hintView = hint
        panel.addView(hint)
        root.addView(panel, FrameLayout.LayoutParams(panelWidth, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.START))

        // Faixa de "Apps abertos" (aparece ao lado do painel).
        val strip = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        strip.addView(TextView(this).apply {
            text = "Apps abertos"
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(4), 0, 0, dp(12))
        })
        val scroll = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        scroll.addView(row)
        strip.addView(scroll)
        root.addView(
            strip,
            FrameLayout.LayoutParams(
                (dm.widthPixels - panelWidth - dp(44)).coerceAtLeast(dp(160)),
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_VERTICAL or Gravity.START
            ).apply { leftMargin = panelWidth + dp(22) }
        )
        appsStrip = strip
        appsScroll = scroll
        appsRow = row

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            android.graphics.PixelFormat.TRANSLUCENT
        )
        // Cobre também a área da câmera/recorte (faixa lateral que ficava colorida) e as barras do sistema.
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
            overlayWm?.addView(root, params)
            ServiceDiag.menuOpened++
            overlay = root
            root.requestFocus()
            refreshMain()
            root.requestLayout()
            root.invalidate()
        }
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

    /** Vai para a biblioteca mantendo o jogo aberto em segundo plano. */
    private fun goToLibrary() {
        hideMenu()
        foregroundPackage = null
        openLibrary()
    }

    private fun endGame() {
        // DeX (segundo monitor): o Recents não funciona igual; encerra o app do jogo por Informações do app.
        val dex = dexDisplayId()
        val gamePkg = foregroundPackage ?: prefs.getString("last_emulator_pkg", null)
        if (dex != null && gamePkg != null && canForceStop()) {
            hideMenu()
            foregroundPackage = null
            prefs.edit().remove("dirty_pkg").apply()
            dexCloseApps(listOf(gamePkg), "Fechando o software...", dex)
            return
        }
        // Mesmo comando do "Fechar tudo" da biblioteca (que já funciona), com o aviso de encerramento.
        hideMenu()
        foregroundPackage = null
        prefs.edit().remove("dirty_pkg").apply()
        if (canSwipe()) {
            closeAllExceptFrontend("Fechando o software...")
            return
        }
        endGameLegacy()
    }

    private fun endGameLegacy() {
        // Se o serviço já "esqueceu" o emulador, usa o último que o QPlay abriu.
        val emulator = foregroundPackage ?: prefs.getString("last_emulator_pkg", null)
        hideMenu()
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
        showCover("Fechando o software...", touchable = false)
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
    fun forceStop(pkg: String, message: String = "Fechando o software...", done: () -> Unit) {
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
            windowsOnAllDisplays.get(displayId).orEmpty().mapNotNull { it.root }
        }.getOrDefault(emptyList())

        fun finishAll() {
            bringQPlayToFront(displayId)
            // As janelas de Informações do app ficam abertas no DeX; traz o QPlay de novo caso ainda esteja atrás.
            handler.postDelayed({ bringQPlayToFront(displayId) }, 700)
            val remaining = (4000L - (System.currentTimeMillis() - coverShownAt)).coerceAtLeast(0L)
            handler.postDelayed({ hideCover() }, remaining + 900)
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
            val tick = object : Runnable {
                override fun run() {
                    tries++
                    var finished = false
                    for (root in displayRoots()) {
                        if (stage == 0) {
                            val button = findClickable(root, FORCE_LABELS)
                            if (button != null) {
                                if (!button.isEnabled) { finished = true }
                                else if (button.performAction(AccessibilityNodeInfo.ACTION_CLICK)) stage = 1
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
                    if (!finished && tries > 24) {
                        ServiceDiag.forceStop = "DeX: " + (if (stage == 0) "não achei Forçar parada" else "não achei a confirmação") + " ($pkg)"
                        runCatching { (getSystemService(ACTIVITY_SERVICE) as ActivityManager).killBackgroundProcesses(pkg) }
                        finished = true
                    }
                    if (finished) {
                        // Fecha a janela de Informações do app (Voltar fecha a tarefa) e segue para o próximo.
                        if (focusedPackage()?.contains("settings", ignoreCase = true) == true) {
                            performGlobalAction(GLOBAL_ACTION_BACK)
                        }
                        handler.postDelayed({ next() }, 500)
                    } else handler.postDelayed(this, 180)
                }
            }
            handler.postDelayed(tick, 600)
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
        if (cover != null) return
        coverWm = pickOverlayDisplay()
        coverShownAt = System.currentTimeMillis()
        loadPalette()
        val view = FrameLayout(this).apply {
            setBackgroundColor(0xFF141414.toInt())
            isClickable = touchable
        }
        val banner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(28), dp(20), dp(28), dp(20))
            background = rounded(0xFF262626.toInt(), dp(8))
        }
        val spinner = TextView(this).apply {
            text = "⠿"
            textSize = 30f
            setTextColor(0xFF00FFC6.toInt())
            gravity = Gravity.CENTER
        }
        banner.addView(spinner, LinearLayout.LayoutParams(dp(44), dp(44)).apply { rightMargin = dp(18) })
        banner.addView(TextView(this).apply {
            text = message
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 21f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER_VERTICAL
        })
        view.addView(banner, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ).apply { topMargin = dp(22); leftMargin = dp(16); rightMargin = dp(16) })
        spinner.animate().rotationBy(360f).setDuration(900).setInterpolator(android.view.animation.LinearInterpolator())
            .withEndAction(object : Runnable {
                override fun run() {
                    if (cover === view) spinner.animate().rotationBy(360f).setDuration(900)
                        .setInterpolator(android.view.animation.LinearInterpolator()).withEndAction(this).start()
                }
            }).start()
        // Não pode tomar o foco: a parada forçada precisa ler a tela do Android que está por baixo.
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        runCatching {
            coverWm?.addView(view, params)
            cover = view
        }
        // Segurança: a tela de aviso nunca fica presa.
        handler.postDelayed({ hideCover() }, 15000)
    }

    private fun hideCover() {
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
        removeCloseFlowOverlay()
        hideCover()
        foregroundPackage = null
        super.onDestroy()
    }
}
