package com.prbot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs
import kotlin.random.Random

class BotAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    @Volatile private var running = false
    private var cycleCount = 0
    private var config: BotConfig? = null

    // État du cycle
    private var linkClicked = false
    private var linkClickedAt = 0L
    private var sheetPkg = ""
    private var leftApp = false

    private var wm: WindowManager? = null
    private var bubble: TextView? = null
    private val bubbleTick = object : Runnable {
        override fun run() {
            refreshBubble()
            handler.postDelayed(this, 500)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        config = BotConfigStore.load(this)
        showBubble()
    }

    fun startBot() {
        if (running) return
        running = true
        cycleCount = 0
        linkClicked = false
        leftApp = false
        config = BotConfigStore.load(this)
        loop()
    }

    fun stopBot() {
        running = false
        handler.removeCallbacksAndMessages(null)
        handler.post(bubbleTick)
    }

    val isRunning: Boolean get() = running
    val cycles: Int get() = cycleCount
    val taskIndex: Int get() = 0
    val maxCycles: Int get() = config?.maxCycles ?: 0
    val taskTotal: Int get() = 1

    // ---------- Bulle flottante ----------

    private fun showBubble() {
        if (bubble != null) return
        val manager = getSystemService(WINDOW_SERVICE) as WindowManager
        wm = manager

        val size = (56 * resources.displayMetrics.density).toInt()
        val tv = TextView(this).apply {
            text = "▶"
            textSize = 22f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFFFF6A1A.toInt())
            }
        }

        val lp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 400
        }

        var startX = 0; var startY = 0
        var downX = 0f; var downY = 0f
        var moved = false

        tv.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = lp.x; startY = lp.y
                    downX = e.rawX; downY = e.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (abs(dx) > 12 || abs(dy) > 12) moved = true
                    if (moved) {
                        lp.x = startX + dx.toInt()
                        lp.y = startY + dy.toInt()
                        manager.updateViewLayout(tv, lp)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        if (running) stopBot() else startBot()
                        refreshBubble()
                    }
                    true
                }
                else -> false
            }
        }

        try {
            manager.addView(tv, lp)
            bubble = tv
            handler.post(bubbleTick)
        } catch (e: Exception) {
            bubble = null
        }
    }

    private fun refreshBubble() {
        val tv = bubble ?: return
        val bg = tv.background as? GradientDrawable
        if (running) {
            tv.text = "■"
            bg?.setColor(0xFFD32F2F.toInt())
        } else {
            tv.text = "▶"
            bg?.setColor(0xFFFF6A1A.toInt())
        }
    }

    private fun hideBubble() {
        handler.removeCallbacks(bubbleTick)
        bubble?.let { try { wm?.removeView(it) } catch (_: Exception) {} }
        bubble = null
    }

    // ---------- Boucle : lit l'écran et agit ----------

    private fun loop() {
        if (!running) return
        val cfg = config
        val base = (cfg?.pauseBetweenTasksMs ?: 800L).coerceIn(400L, 3000L)
        try { tick() } catch (e: Exception) { debug("Erreur : ${e.message}") }
        if (running) {
            val pct = cfg?.jitterPercent ?: 10
            handler.postDelayed({ loop() }, base + jitter(base, pct))
        }
    }

    private fun tick() {
        val root = rootInActiveWindow
        if (root == null) { debug("ROOT NULL : le service ne lit pas l'écran"); return }

        val pkg = root.packageName?.toString() ?: ""
        if (pkg == packageName) return // on est dans PR Bot

        // Diagnostic (à supprimer quand tout marche)
        val dump = mutableListOf<String>()
        collect(root, dump)
        debug("${dump.size} · Commencer=${has(root, "Commencer")} · " + dump.takeLast(5).joinToString(" | "))

        // Tu es parti faire l'action à la main (Instagram) : on attend ton retour
        if (linkClicked && sheetPkg.isNotEmpty() && pkg != sheetPkg) {
            leftApp = true
            return
        }

        // 1. Tâche complète -> suivante
        if (has(root, "places sont prises")) {
            linkClicked = false
            leftApp = false
            clickText(root, "Tâche suivante")
            return
        }

        // 2. Lien du profil/de la publication (feuille « En cours »)
        if (!linkClicked && has(root, "Vérifier mon") && has(root, "instagram.com")) {
            if (clickText(root, "instagram.com")) {
                linkClicked = true
                linkClickedAt = System.currentTimeMillis()
                sheetPkg = pkg
                leftApp = false
            }
            return
        }

        // 3. Retour sur la plateforme -> Vérifier
        if (linkClicked && has(root, "Vérifier mon")) {
            val waited = System.currentTimeMillis() - linkClickedAt
            if (leftApp || waited > 30000) {
                if (clickText(root, "Vérifier mon")) {
                    linkClicked = false
                    leftApp = false
                    cycleCount++
                    val max = config?.maxCycles ?: 0
                    if (max > 0 && cycleCount >= max) {
                        handler.postDelayed({ stopBot() }, 2500)
                    }
                }
            }
            return
        }

        // 4. Après vérification -> Tâche suivante
        if (has(root, "Tâche suivante")) {
            clickText(root, "Tâche suivante")
            return
        }

        // 5. Feuille d'une tâche libre -> Commencer
        if (has(root, "Commencer")) {
            clickText(root, "Commencer")
            return
        }

        // 6. Liste : ouvre la première tâche Abonnement ou J'aime
        if (clickText(root, "Abonnement sur")) return
        clickText(root, "J'aime sur")
    }

    // ---------- Diagnostic ----------

    private var lastDebug = 0L
    private fun debug(msg: String) {
        val now = System.currentTimeMillis()
        if (now - lastDebug < 3000) return
        lastDebug = now
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }

    private fun collect(n: AccessibilityNodeInfo?, out: MutableList<String>) {
        if (n == null) return
        val t = (n.text ?: n.contentDescription)?.toString()
        if (!t.isNullOrBlank()) {
            val r = Rect()
            n.getBoundsInScreen(r)
            out.add("${r.top}:${t.take(16)}")
        }
        for (i in 0 until n.childCount) collect(n.getChild(i), out)
    }

    // ---------- Lecture et clic par texte (parcours manuel de l'arbre) ----------

    private fun findAll(n: AccessibilityNodeInfo?, text: String, out: MutableList<AccessibilityNodeInfo>) {
        if (n == null) return
        val t = text.lowercase()
        if ((n.text?.toString()?.lowercase() ?: "").contains(t) ||
            (n.contentDescription?.toString()?.lowercase() ?: "").contains(t)) out.add(n)
        for (i in 0 until n.childCount) findAll(n.getChild(i), text, out)
    }

    private fun has(root: AccessibilityNodeInfo, text: String): Boolean =
        try {
            val l = mutableListOf<AccessibilityNodeInfo>()
            findAll(root, text, l)
            l.isNotEmpty()
        } catch (e: Exception) { false }

    private fun clickText(root: AccessibilityNodeInfo, text: String): Boolean {
        val l = mutableListOf<AccessibilityNodeInfo>()
        try { findAll(root, text, l) } catch (e: Exception) { return false }
        for (n in l) {
            if (clickNode(n)) return true
        }
        return false
    }

    // Clique le nœud ou son parent cliquable ; sinon tape au centre de sa position réelle
    private fun clickNode(n: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = n
        while (cur != null) {
            if (cur.isClickable && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            cur = cur.parent
        }
        val r = Rect()
        n.getBoundsInScreen(r)
        if (r.width() > 0 && r.height() > 0) {
            tap(r.exactCenterX(), r.exactCenterY())
            return true
        }
        return false
    }

    // ---------- Gestes ----------

    private fun jitter(base: Long, pct: Int): Long {
        if (pct <= 0) return 0
        val delta = base * pct / 100
        return Random.nextLong(-delta, delta + 1)
    }

    private fun tap(x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        dispatchGesture(gesture, null, null)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() { running = false }

    override fun onDestroy() {
        running = false
        hideBubble()
        handler.removeCallbacksAndMessages(null)
        instance = null
        super.onDestroy()
    }

    companion object {
        var instance: BotAccessibilityService? = null
            private set
    }
}
