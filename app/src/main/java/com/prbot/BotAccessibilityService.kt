package com.prbot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import kotlin.random.Random

class BotAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    @Volatile private var running = false
    private var cycleCount = 0
    private var currentTask = 0
    private var config: BotConfig? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        config = BotConfigStore.load(this)
    }

    fun startBot() {
        if (running) return
        running = true
        cycleCount = 0
        currentTask = 0
        config = BotConfigStore.load(this)
        step()
    }

    fun stopBot() { running = false; handler.removeCallbacksAndMessages(null) }

    val isRunning: Boolean get() = running
    val cycles: Int get() = cycleCount
    val taskIndex: Int get() = currentTask
    val maxCycles: Int get() = config?.maxCycles ?: 0
    val taskTotal: Int get() = config?.tasks?.size ?: 0

    private fun step() {
        if (!running) return
        val cfg = config ?: return
        if (cfg.tasks.isEmpty()) { running = false; return }

        val task = cfg.tasks[currentTask]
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
        handler.removeCallbacksAndMessages(null)
        instance = null
        super.onDestroy()
    }

    companion object {
        var instance: BotAccessibilityService? = null
            private set
    }
}
