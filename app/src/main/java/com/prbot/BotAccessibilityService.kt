package com.prbot

import android.view.accessibility.AccessibilityNodeInfo
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.TextView
import kotlin.math.abs
import kotlin.random.Random

class BotAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    @Volatile private var running = false
    private var cycleCount = 0
    private var currentTask = 0
    private var config: BotConfig? = null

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
        currentTask = 0
        config = BotConfigStore.load(this)
        step()
    }

    fun stopBot() {
        running = false
        handler.removeCallbacksAndMessages(null)
        handler.post(bubbleTick) // relance le rafraîchissement de la bulle
    }

    val isRunning: Boolean get() = running
    val cycles: Int get() = cycleCount
    val taskIndex: Int get() = currentTask
    val maxCycles: Int get() = config?.maxCycles ?: 0
    val taskTotal: Int get() = config?.tasks?.size ?: 0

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
package com.prbot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import kotlin.math.abs
import kotlin.random.Random

class BotAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    @Volatile private var running = false
    private var cycleCount = 0
    private var currentTask = 0
    private var config: BotConfig? = null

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
        currentTask = 0
        config = BotConfigStore.load(this)
        step()
    }

    fun stopBot() {
        running = false
        handler.removeCallbacksAndMessages(null)
        handler.post(bubbleTick)
    }

    val isRunning: Boolean get() = running
    val cycles: Int get() = cycleCount
    val taskIndex: Int get() = currentTask
    val maxCycles: Int get() = config?.maxCycles ?: 0
    val taskTotal: Int get() = config?.tasks?.size ?: 0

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

    // ---------- Logique du bot ----------

    private fun step() {
        if (!running) return
        val cfg = config ?: return
        if (cfg.tasks.isEmpty()) { running = false; return }

        val task = cfg.tasks[currentTask]
        skipFullTasks(0) {
            executeSequence(task, 0) {
                handler.postDelayed({
                    if (!running) return@postDelayed
                    if (cfg.simulateScroll) fakeScroll()
                    currentTask++
                    if (currentTask >= cfg.tasks.size) {
                        currentTask = 0
                        cycleCount++
                        if (cfg.maxCycles > 0 && cycleCount >= cfg.maxCycles) {
                            running = false; return@postDelayed
                        }
                    }
                    step()
                }, cfg.pauseBetweenTasksMs + jitter(cfg.pauseBetweenTasksMs, cfg.jitterPercent))
            }
        }
    }

    // ---------- Détection des tâches complètes ----------

    // Vrai si la feuille affiche « Toutes les places sont prises »
    private fun isTaskFull(): Boolean {
        val root = rootInActiveWindow ?: return false
        return try {
            root.findAccessibilityNodeInfosByText("places sont prises").isNotEmpty()
        } catch (e: Exception) { false }
    }

    // Clique sur l'élément contenant ce texte (ou son parent cliquable)
    private fun clickByText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val nodes = try {
            root.findAccessibilityNodeInfosByText(text)
        } catch (e: Exception) { return false }
        for (n in nodes) {
            var cur: AccessibilityNodeInfo? = n
            while (cur != null) {
                if (cur.isClickable && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                cur = cur.parent
            }
        }
        return false
    }

    // Tant que la tâche est complète, passe à la suivante (20 essais max)
    private fun skipFullTasks(attempt: Int, onReady: () -> Unit) {
        if (!running) return
        if (isTaskFull()) {
            if (attempt >= 20) { running = false; return }
            if (!clickByText("Tâche suivante")) tap(540f, 2012f) {}
            handler.postDelayed({ skipFullTasks(attempt + 1, onReady) }, 1800)
        } else {
            onReady()
        }
    }

    // ---------- Gestes ----------

    private fun executeSequence(points: List<ClickPoint>, idx: Int, onDone: () -> Unit) {
        if (!running || idx >= points.size) { onDone(); return }
        val p = points[idx]
        val cfg = config!!
        tap(p.x, p.y) {
            handler.postDelayed({
                executeSequence(points, idx + 1, onDone)
            }, p.delayMs + jitter(p.delayMs, cfg.jitterPercent))
        }
    }

    private fun jitter(base: Long, pct: Int): Long {
        if (pct <= 0) return 0
        val delta = base * pct / 100
        return Random.nextLong(-delta, delta + 1)
    }

    private fun tap(x: Float, y: Float, onDone: () -> Unit) {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) = onDone()
            override fun onCancelled(g: GestureDescription?) = onDone()
        }, null)
    }

    private fun fakeScroll() {
        val display = resources.displayMetrics
        val cx = display.widthPixels / 2f
        val startY = display.heightPixels * 0.7f
        val endY = display.heightPixels * 0.3f
        val path = Path().apply { moveTo(cx, startY); lineTo(cx, endY) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 400))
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
