package com.prbot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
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

    private var linkClicked = false
    private var linkClickedAt = 0L
    private var sheetPkg = ""
    private var expectedHandle: String? = null
    private var followConfirmed = false
    private var screenshotRequired = false
    private var abandoning = false
    @Volatile private var onInstagramTask = false

    private var lastReturnAttempt = 0L
    private var returnAttempts = 0

    private var lastSig = 0
    private var sigSince = 0L
    private var postSubmitActive = false
    private var nextTaskClicked = false
    private var lastNextTaskClick = 0L
    private var followConfirmedAt = 0L
    private var recheckAt = 0L
    private var recheckTries = 0
    private var recheckReopened = false
    private var submittedAt = 0L
    private var postSubmitBackTries = 0
    private var lastPostSubmitBack = 0L
    private var postSubmitArmed = false
    private var lastPostSubmitPendingAt = 0L

    private var strayAt = 0L
    private var strayBacks = 0

    private var lastRefresh = 0L
    private var refreshGap = 6000L
    private var lastClose = 0L

    private var retryCount = 0
    private var lastRetry = 0L
    private var cancelTries = 0
    private var lastCancel = 0L
    private var lastSubmit = 0L
    private var lastOpenPicker = 0L
    private var lastPick = 0L
    private var pickedImage = false
    private var imageTapAt = 0L
    private var imageTapTries = 0
    private var lastConfirmTry = 0L

    private var lastFollowClick = 0L
    private var followClickTries = 0

    private var nextTries = 0
    private var lastNextClick = 0L

    private var lastStartClick = 0L
    private var startClickTries = 0
    private var sameSheetOpenCount = 0
    private var lastSheetOpenAt = 0L
    private var lastStartSheetIdentity: String = ""

    private var lastSimilarClick = 0L
    private var similarClickTries = 0
    private var lastSimilarAt = 0L

    private var currentReward = 0.0
    private var verifiedSinceBreak = 0
    private var pausedUntil = 0L
    private var manualPaused = false
    private var lastProgress = 0L

    private var hourlyPausedUntil = 0L
    private var lastHourlyParse = 0L
    private var lastHourlyNote = 0L

    private var lastNote = ""
    private var lastNoteAt = 0L
    private var lastDebug = 0L

    private var wm: WindowManager? = null
    private var bubble: TextView? = null
    private var logView: TextView? = null
    private var bubbleLp: WindowManager.LayoutParams? = null
    private var logLp: WindowManager.LayoutParams? = null
    private val logLines = mutableListOf<String>()

    private val bubbleTick = object : Runnable {
        override fun run() {
            refreshBubble()
            handler.postDelayed(this, 300)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        BotState.load(this)
        config = BotConfigStore.load(this)
        showBubble()
    }

    private fun resetFollowState() {
        pickedImage = false
        imageTapAt = 0L
        imageTapTries = 0
        lastConfirmTry = 0L
        linkClicked = false
        linkClickedAt = 0L
        sheetPkg = ""
        expectedHandle = null
        followConfirmed = false
        screenshotRequired = false
        onInstagramTask = false
        lastReturnAttempt = 0L
        returnAttempts = 0
        lastFollowClick = 0L
        followClickTries = 0
        followConfirmedAt = 0L
        recheckAt = 0L
        recheckTries = 0
        recheckReopened = false
        submittedAt = 0L
        lastPostSubmitPendingAt = 0L
        cancelCaptureNotification()
    }

    private fun resetPostSubmit() {
        postSubmitActive = false
        nextTaskClicked = false
        lastNextTaskClick = 0L
        postSubmitBackTries = 0
        lastPostSubmitBack = 0L
        postSubmitArmed = false
        lastPostSubmitPendingAt = 0L
        cancelCaptureNotification()
    }

    private fun resetStartGuard() {
        lastStartClick = 0L
        startClickTries = 0
        sameSheetOpenCount = 0
        lastSheetOpenAt = 0L
        lastStartSheetIdentity = ""
    }

    private fun resetSimilarGuard() {
        lastSimilarClick = 0L
        similarClickTries = 0
        lastSimilarAt = 0L
    }

    fun startBot() {
        if (running) return
        manualPaused = false
        BotState.load(this)
        running = true
        cycleCount = 0
        resetFollowState()
        resetPostSubmit()
        resetStartGuard()
        resetSimilarGuard()
        abandoning = false
        retryCount = 0
        cancelTries = 0
        nextTries = 0
        verifiedSinceBreak = 0
        pausedUntil = 0L
        currentReward = 0.0
        lastProgress = System.currentTimeMillis()
        config = BotConfigStore.load(this)
        BotState.resetSession()
        BotState.status = "En cours"
        note("▶ Démarrage")
        loop()
    }

    fun stopBot(reason: String = "Arrêté") {
        if (running) note("■ $reason")
        manualPaused = false
        running = false
        onInstagramTask = false
        pausedUntil = 0L
        hourlyPausedUntil = 0L
        BotState.endTime = System.currentTimeMillis()
        BotState.status = reason
        handler.removeCallbacksAndMessages(null)
        handler.post(bubbleTick)
    }

    val isRunning: Boolean get() = running

    // ---------- Journal et alertes ----------

    private fun note(msg: String) {
        val now = System.currentTimeMillis()
        if (msg == lastNote && now - lastNoteAt < 3000) return
        lastNote = msg
        lastNoteAt = now
        BotState.log(msg)
        pushLog(msg)
    }

    @Suppress("DEPRECATION")
    private fun alert(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        if (config?.vibrate != true) return
        try {
            val v = getSystemService(VIBRATOR_SERVICE) as Vibrator
            val pattern = longArrayOf(0, 300, 150, 300, 150, 600)
            if (Build.VERSION.SDK_INT >= 26) {
                v.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } else {
                v.vibrate(pattern, -1)
            }
        } catch (_: Exception) {}
    }

    private fun stopWithAlert(reason: String) {
        alert(reason)
        stopBot(reason)
    }

    private fun debug(msg: String) {
        val now = System.currentTimeMillis()
        if (now - lastDebug < 3000) return
        lastDebug = now
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }

    // ---------- Notification capture ----------

    private fun notifyCaptureNeeded(handle: String) {
        try {
            val v = getSystemService(VIBRATOR_SERVICE) as Vibrator
            val pattern = longArrayOf(0, 400, 200, 400, 200, 400, 200, 400)
            if (Build.VERSION.SDK_INT >= 26) {
                v.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } else {
                v.vibrate(pattern, -1)
            }
        } catch (_: Exception) {}

        Toast.makeText(this, "📸 Capture requise pour @$handle", Toast.LENGTH_LONG).show()

        try {
            val mgr = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            createCaptureChannel(mgr)

            val intent = packageManager.getLaunchIntentForPackage(packageName)
            val pi = if (Build.VERSION.SDK_INT >= 23) {
                PendingIntent.getActivity(
                    this, 0, intent ?: Intent(),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            } else {
                PendingIntent.getActivity(
                    this, 0, intent ?: Intent(),
                    PendingIntent.FLAG_UPDATE_CURRENT
                )
            }

            val builder = if (Build.VERSION.SDK_INT >= 26) {
                Notification.Builder(this, CAPTURE_CHANNEL_ID)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(this)
            }

            val notif = builder
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .setContentTitle("📸 Capture requise")
                .setContentText("Prends la capture d'écran du profil @$handle puis reviens")
                .setPriority(Notification.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build()

            mgr.notify(CAPTURE_NOTIFICATION_ID, notif)
        } catch (_: Exception) {}
    }

    private fun createCaptureChannel(mgr: NotificationManager) {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(
                CAPTURE_CHANNEL_ID,
                "Capture requise",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Alerte lorsqu'une capture d'écran est nécessaire"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 400, 200, 400, 200, 400, 200, 400)
            }
            mgr.createNotificationChannel(channel)
        }
    }

    private fun cancelCaptureNotification() {
        try {
            val mgr = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            mgr.cancel(CAPTURE_NOTIFICATION_ID)
        } catch (_: Exception) {}
    }

    // ---------- Bulle flottante ----------

    private fun showBubble() {
        if (bubble != null) return
        val manager = getSystemService(WINDOW_SERVICE) as WindowManager
        wm = manager

        val size = (56 * resources.displayMetrics.density).toInt()
        val tv = TextView(this).apply {
            text = "▶"
            textSize = 20f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(0xFF00FF41.toInt())
            gravity = Gravity.CENTER
            includeFontPadding = false
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xE6000000.toInt())
                setStroke((2 * resources.displayMetrics.density).toInt(), 0xFF00FF41.toInt())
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
        bubbleLp = lp

        var startX = 0
        var startY = 0
        var downX = 0f
        var downY = 0f
        var moved = false
        var pendingTap: Runnable? = null

        tv.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = lp.x
                    startY = lp.y
                    downX = event.rawX
                    downY = event.rawY
                    moved = false
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (abs(dx) > 12 || abs(dy) > 12) moved = true
                    if (moved) {
                        lp.x = startX + dx.toInt()
                        lp.y = startY + dy.toInt()
                        manager.updateViewLayout(tv, lp)
                        syncLogPosition()
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        if (pendingTap != null) {
                            handler.removeCallbacks(pendingTap!!)
                            pendingTap = null
                            stopBot("Arrêté depuis la bulle")
                        } else {
                            val tap = Runnable {
                                pendingTap = null
                                if (running) {
                                    manualPaused = !manualPaused
                                    BotState.status = if (manualPaused) "En pause manuelle" else "En cours"
                                    note(if (manualPaused) "⏸ Pause manuelle" else "▶ Reprise du bot")
                                } else {
                                    startBot()
                                }
                                refreshBubble()
                            }
                            pendingTap = tap
                            handler.postDelayed(tap, 300L)
                        }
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
            showLogView(manager)
            handler.post(bubbleTick)
        } catch (_: Exception) {
            bubble = null
        }
    }

    private fun refreshBubble() {
        val tv = bubble ?: return
        val bg = tv.background as? GradientDrawable
        val now = System.currentTimeMillis()
        val pauseEnd = maxOf(pausedUntil, hourlyPausedUntil)

        tv.visibility = if (running && onInstagramTask && pauseEnd <= now && !manualPaused)
            View.INVISIBLE else View.VISIBLE
        logView?.visibility = tv.visibility

        when {
            running && manualPaused -> {
                tv.textSize = 22f
                tv.text = "⏸"
                bg?.setColor(0xFF1976D2.toInt())
            }
            running && pauseEnd > now -> {
                val seconds = ((pauseEnd - now + 999) / 1000).toInt().coerceAtLeast(0)
                tv.textSize = 13f
                if (seconds >= 3600) {
                    tv.text = "⏸\n" + String.format("%d:%02d:%02d",
                        seconds / 3600, (seconds % 3600) / 60, seconds % 60)
                } else {
                    tv.text = "⏸\n" + String.format("%d:%02d",
                        seconds / 60, seconds % 60                )
                }
                bg?.setColor(
                    if (hourlyPausedUntil > now) 0xFF6A1B9A.toInt()
                    else 0xFF1976D2.toInt()
                )
            }
            running -> {
                tv.textSize = 14f
                tv.text = "■\n" + BotState.verified
                bg?.setColor(0xFFD32F2F.toInt())
            }
            else -> {
                tv.textSize = 22f
                tv.text = "▶"
                bg?.setColor(0xFFFF6A1A.toInt())
            }
        }
    }

    private fun hideBubble() {
        handler.removeCallbacks(bubbleTick)
        bubble?.let { view ->
            try { wm?.removeView(view) } catch (_: Exception) {}
        }
        logView?.let { view ->
            try { wm?.removeView(view) } catch (_: Exception) {}
        }
        bubble = null
        logView = null
    }

    private fun showLogView(manager: WindowManager) {
        if (logView != null) return
        val d = resources.displayMetrics
        val lv = TextView(this).apply {
            text = if (logLines.isEmpty()) "> prêt_" else logLines.joinToString("\n")
            textSize = 10f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(0xFF00FF41.toInt())
            setShadowLayer(3f, 0f, 0f, 0xFF000000.toInt())
            val p = (6 * d.density).toInt()
            setPadding(p, p, p, p)
        }
        val lp = WindowManager.LayoutParams(
            (d.widthPixels * 0.62f).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }
        logLp = lp
        logView = lv
        syncLogPosition()
        try {
            manager.addView(lv, lp)
        } catch (_: Exception) {
            logView = null
        }
    }

    private fun syncLogPosition() {
        val lv = logView ?: return
        val llp = logLp ?: return
        val blp = bubbleLp ?: return
        val d = resources.displayMetrics
        val gap = (8 * d.density).toInt()
        var x = blp.x + blp.width + gap
        if (x + llp.width > d.widthPixels) {
            x = (blp.x - llp.width - gap).coerceAtLeast(0)
        }
        llp.x = x
        llp.y = blp.y
        if (lv.isAttachedToWindow) {
            try { wm?.updateViewLayout(lv, llp) } catch (_: Exception) {}
        }
    }

    private fun pushLog(msg: String) {
        val line = if (msg.length > 38) msg.take(37) + "…" else msg
        logLines.add("> $line")
        while (logLines.size > MAX_LOG_LINES) logLines.removeAt(0)
        logView?.text = logLines.joinToString("\n")
    }

    // ============================================================
    // LIMITE HORAIRE
    // ============================================================

    private fun detectHourlyLimitRemaining(root: AccessibilityNodeInfo, now: Long): Long {
        val hasHeader = has(root, "limite horaire atteinte")
        if (!hasHeader) return 0L
        if (now - lastHourlyParse < 700L) {
            return (hourlyPausedUntil - now).coerceAtLeast(0L)
        }
        lastHourlyParse = now
        val texts = mutableListOf<String>()
        collectAllTexts(root, texts)
        val joined = norm(texts.joinToString(" \n "))

        val instagramIndex = joined.indexOf("instagram")
        if (instagramIndex < 0) return 0L
        val xIndex = joined.indexOf("x (twitter)", instagramIndex + 9)
        val instagramText = if (xIndex > instagramIndex) {
            joined.substring(instagramIndex, xIndex)
        } else {
            joined.substring(instagramIndex)
        }

        var remaining = parseHms(instagramText) ?: 0L
        if (remaining <= 0L) remaining = parseHumanDuration(instagramText)
        if (remaining <= 0L && has(root, "réessayer")) remaining = 60_000L

        return if (remaining > 0L) {
            val end = now + remaining + 3_000L
            if (end > hourlyPausedUntil) {
                hourlyPausedUntil = end
                if (now - lastHourlyNote > 5000L) {
                    lastHourlyNote = now
                    note("⏳ Limite horaire Instagram : pause ${remaining / 60_000L} min " +
                        "(reprise ${formatClock(hourlyPausedUntil)})")
                }
            }
            remaining
        } else 0L
    }

    private fun formatClock(ms: Long): String {
        val cal = java.util.Calendar.getInstance()
        cal.timeInMillis = ms
        return String.format("%02d:%02d",
            cal.get(java.util.Calendar.HOUR_OF_DAY),
            cal.get(java.util.Calendar.MINUTE))
    }

    private fun collectAllTexts(n: AccessibilityNodeInfo?, out: MutableList<String>) {
        if (n == null) return
        n.text?.toString()?.takeIf { it.isNotBlank() }?.let { out.add(it) }
        n.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let { out.add(it) }
        for (i in 0 until n.childCount) collectAllTexts(n.getChild(i), out)
    }

    private fun parseHms(s: String): Long? {
        Regex("""(?<!\d)(\d{1,2})\s*:\s*(\d{2})\s*:\s*(\d{2})(?!\d)""")
            .find(s)?.let { m ->
                val h = m.groupValues[1].toLongOrNull() ?: return@let
                val mi = m.groupValues[2].toLongOrNull() ?: return@let
                val sec = m.groupValues[3].toLongOrNull() ?: return@let
                if (h in 0..23 && mi in 0..59 && sec in 0..59) {
                    return (h * 3600 + mi * 60 + sec) * 1000L
                }
            }
        Regex("""(?<!\d)(\d{1,3})\s*:\s*(\d{2})(?!\d)""")
            .find(s)?.let { m ->
                val mi = m.groupValues[1].toLongOrNull() ?: return@let
                val sec = m.groupValues[2].toLongOrNull() ?: return@let
                if (mi in 0..59 && sec in 0..59) {
                    return (mi * 60 + sec) * 1000L
                }
            }
        return null
    }

    private fun parseHumanDuration(s: String): Long {
        val text = norm(s)
        var total = 0L
        Regex("""(\d{1,3})\s*(?:h|heures?|hours?)\b""").find(text)?.let {
            total += (it.groupValues[1].toLongOrNull() ?: 0L) * 3600_000L
        }
        Regex("""(\d{1,3})\s*(?:min(?:ute)?s?|m)\b""").find(text)?.let {
            total += (it.groupValues[1].toLongOrNull() ?: 0L) * 60_000L
        }
        Regex("""(\d{1,3})\s*(?:secondes?|secs?|s)\b""").find(text)?.let {
            total += (it.groupValues[1].toLongOrNull() ?: 0L) * 1000L
        }
        return total
    }

    // ---------- Boucle ----------

    private fun loop() {
        if (!running) return
        config = BotConfigStore.load(this)
        val cfg = config
        val base = (cfg?.pauseBetweenTasksMs ?: 800L).coerceIn(400L, 3000L)

        try {
            tick()
        } catch (e: Exception) {
            debug("Erreur : ${e.message}")
        }

        if (running) {
            val delay = if (linkClicked) 350L else base + jitter(base, cfg?.jitterPercent ?: 10)
            handler.postDelayed({ loop() }, delay)
        }
    }

    // ============================================================
    // GESTION MULTI-COMPTES CHROME
    // ============================================================

    private val chromePackages = setOf(
        "com.android.chrome",
        "com.chrome.beta",
        "com.chrome.dev"
    )

    private fun isChrome(pkg: String): Boolean = pkg in chromePackages

    private var lastTabSwitch = 0L

    /**
     * Bascule vers l'onglet suivant du compte Chrome.
     * On ouvre l'URL pr.social via Chrome pour forcer un nouvel onglet.
     */
    private fun switchToNextChromeAccount() {
        val now = System.currentTimeMillis()
        if (now - lastTabSwitch < (config?.chromeTabSwitchDelayMs ?: 2500L)) return
        lastTabSwitch = now

        val idx = BotState.nextAccount()
        note("↻ Bascule vers compte Chrome ${idx + 1}/${BotState.accountCount()}")

        try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setPackage("com.android.chrome")
                data = android.net.Uri.parse("https://pr.social")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            startActivity(intent)
        } catch (_: Exception) {
            note("⚠ Impossible d'ouvrir Chrome")
        }
    }

    private fun tick() {
        val now = System.currentTimeMillis()
        if (manualPaused) return

        val pauseEnd = maxOf(pausedUntil, hourlyPausedUntil)
        if (pauseEnd > now) return

        if (pausedUntil > 0L && pausedUntil <= now) {
            pausedUntil = 0L
            lastProgress = now
            BotState.status = "En cours"
            note("▶ Reprise après la pause de sécurité")
        }
        if (hourlyPausedUntil > 0L && hourlyPausedUntil <= now) {
            hourlyPausedUntil = 0L
            lastProgress = now
            BotState.status = "En cours"
            note("▶ Reprise après la limite horaire")
        }

        if (now - lastProgress > IDLE_MS) {
            stopWithAlert("Aucune nouvelle tâche depuis 20 min")
            return
                
        val root = rootInActiveWindow ?: return
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg.isEmpty() || pkg == packageName) return

        if (pkg != INSTAGRAM_PACKAGE && !isChrome(pkg)) {
            strayAt = 0L
            strayBacks = 0
        }

        if (isChrome(pkg)) {
            handleChrome(root, now)
            return
        }

        if (!linkClicked && !postSubmitActive && !abandoning) {
            val sig = pkg.hashCode() * 31 + rowText(root).hashCode()
            if (sig != lastSig) {
                lastSig = sig
                sigSince = now
            } else if (now - sigSince > 45000L) {
                sigSince = now
                note("Écran figé 45 s : fermeture de la fenêtre")
                if (sheetTitle(root) != null) closeSheet(root)
                else performGlobalAction(GLOBAL_ACTION_BACK)
                return
            }
        }

        val limitRemaining = detectHourlyLimitRemaining(root, now)
        if (limitRemaining > 0L) return

        onInstagramTask = linkClicked && pkg == INSTAGRAM_PACKAGE

        if (pkg == INSTAGRAM_PACKAGE && linkClicked && isActionBlocked(root)) {
            stopWithAlert("Instagram a affiché un blocage d'action")
            return
        }

        val limit = if (screenshotRequired) FOLLOW_TIMEOUT_SHOT_MS else FOLLOW_TIMEOUT_MS
        if (linkClicked && now - linkClickedAt > limit) {
            note("Tâche non terminée dans le délai : abandon")
            expectedHandle?.let { BotState.skip("@$it", this) }
            resetFollowState()
            resetPostSubmit()
            abandoning = true
            if (pkg == INSTAGRAM_PACKAGE) performGlobalAction(GLOBAL_ACTION_BACK)
            return
        }

        if (linkClicked && screenshotRequired && pkg == sheetPkg && !postSubmitActive &&
            (has(root, "Capture d'écran envoyée") || has(root, "En vérification"))
        ) {
            note("Envoi confirmé par la plateforme")
            recordVerification(now)
            return
        }

        if (!postSubmitActive && !linkClicked &&
            has(root,, "Tâche suivante") && has(root, "Tâche suivante")
        ) {
            if (now - lastNextClick > 1500L) {
                lastNextClick = now
                note("Fenėtration « En vérification » : clic sur « Tâche suivante »")
                note("Fenêtration « En vérification » : clic sur « Tâche suivante »")
                if (!clickText(root, "T! l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l lख्त l l l l l l l l l l l l l l l l l l l l l l l l l l limplied l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l l lprivate fun hideBubble() {
        handler.removeCallbacks(bubbleTick)
        bubble?.let { view ->
            try { wm?.removeView(view) } catch (_: Exception) {}
        }
        logView?.let { view ->
            try { wm?.removeView(view) } catch (_: Exception) {}
        }
        bubble = null
        logView = null
    }

    private fun showLogView(manager: WindowManager) {
        if (logView != null) return
        val d = resources.displayMetrics
        val lv = TextView(this).apply {
            text = if (logLines.isEmpty()) "> prêt_" else logLines.joinToString("\n")
            textSize = 10f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(0xFF00FF41.toInt())
            setShadowLayer(3f, 0f, 0f, 0xFF000000.toInt())
            val p = (6 * d.density).toInt()
            setPadding(p, p, p, p)
        }
        val lp = WindowManager.LayoutParams(
            (d.widthPixels * 0.62f).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }
        logLp = lp
        logView = lv
        syncLogPosition()
        try {
            manager.addView(lv, lp)
        } catch (_: Exception) {
            logView = null
        }
    }

    private fun syncLogPosition() {
        val lv = logView ?: return
        val llp = logLp ?: return
        val blp = bubbleLp ?: return
        val d = resources.displayMetrics
        val gap = (8 * d.density).toInt()
        var x = blp.x + blp.width + gap
        if (x + llp.width > d.widthPixels) {
            x = (blp.x - llp.width - gap).coerceAtLeast(0)
        }
        llp.x = x
        llp.y = blp.y
        if (lv.isAttachedToWindow) {
            try { wm?.updateViewLayout(lv, llp) } catch (_: Exception) {}
        }
    }

    private fun pushLog(msg: String) {
        val line = if (msg.length > 38) msg.take(37) + "…" else msg
        logLines.add("> $line")
        while (logLines.size > MAX_LOG_LINES) logLines.removeAt(0)
        logView?.text = logLines.joinToString("\n")
    }

    // ============================================================
    // LIMITE HORAIRE
    // ============================================================

    private fun detectHourlyLimitRemaining(root: AccessibilityNodeInfo, now: Long): Long {
        val hasHeader = has(root, "limite horaire atteinte")
        if (!hasHeader) return 0L
        if (now - lastHourlyParse < 700L) {
            return (hourlyPausedUntil - now).coerceAtLeast(0L)
        }
        lastHourlyParse = now
        val texts = mutableListOf<String>()
        collectAllTexts(root, texts)
        val joined = norm(texts.joinToString(" \n "))

        val instagramIndex = joined.indexOf("instagram")
        if (instagramIndex < 0) return 0L
        val xIndex = joined.indexOf("x (twitter)", instagramIndex + 9)
        val instagramText = if (xIndex > instagramIndex) {
            joined.substring(instagramIndex, xIndex)
        } else {
            joined.substring(instagramIndex)
        }

        var remaining = parseHms(instagramText) ?: 0L
        if (remaining <= 0L) remaining = parseHumanDuration(instagramText)
        if (remaining <= 0L && has(root, "réessayer")) remaining = 60_000L

        return if (remaining > 0L) {
            val end = now + remaining + 3_000L
            if (end > hourlyPausedUntil) {
                hourlyPausedUntil = end
                if (now - lastHourlyNote > 5000L) {
                    lastHourlyNote = now
                    note("⏳ Limite horaire Instagram : pause ${remaining / 60_000L} min " +
                        "(reprise ${formatClock(hourlyPausedUntil)})")
                }
            }
            remaining
        } else 0L
    }

    private fun formatClock(ms: Long): String {
        val cal = java.util.Calendar.getInstance()
        cal.timeInMillis = ms
        return String.format("%02d:%02d",
            cal.get(java.util.Calendar.HOUR_OF_DAY),
            cal.get(java.util.Calendar.MINUTE))
    }

    private fun collectAllTexts(n: AccessibilityNodeInfo?, out: MutableList<String>) {
        if (n == null) return
        n.text?.toString()?.takeIf { it.isNotBlank() }?.let { out.add(it) }
        n.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let { out.add(it) }
        for (i in 0 until n.childCount) collectAllTexts(n.getChild(i), out)
    }

    private fun parseHms(s: String): Long? {
        Regex("""(?<!\d)(\d{1,2})\s*:\s*(\d{2})\s*:\s*(\d{2})(?!\d)""")
            .find(s)?.let { m ->
                val h = m.groupValues[1].toLongOrNull() ?: return@let
                val mi = m.groupValues[2].toLongOrNull() ?: return@let
                val sec = m.groupValues[3].toLongOrNull() ?: return@let
                if (h in 0..23 && mi in 0..59 && sec in 0..59) {
                    return (h * 3600 + mi * 60 + sec) * 1000L
                }
            }
        Regex("""(?<!\d)(\d{1,3})\s*:\s*(\d{2})(?!\d)""")
            .find(s)?.let { m ->
                val mi = m.groupValues[1].toLongOrNull() ?: return@let
                val sec = m.groupValues[2].toLongOrNull() ?: return@let
                if (mi in 0..59 && sec in 0..59) {
                    return (mi * 60 + sec) * 1000L
                }
            }
        return null
    }

    private fun parseHumanDuration(s: String): Long {
        val text = norm(s)
        var total = 0L
        Regex("""(\d{1,3})\s*(?:h|heures?|hours?)\b""").find(text)?.let {
            total += (it.groupValues[1].toLongOrNull() ?: 0L) * 3600_000L
        }
        Regex("""(\d{1,3})\s*(?:min(?:ute)?s?|m)\b""").find(text)?.let {
            total += (it.groupValues[1].toLongOrNull() ?: 0L) * 60_000L
        }
        Regex("""(\d{1,3})\s*(?:secondes?|secs?|s)\b""").find(text)?.let {
            total += (it.groupValues[1].toLongOrNull() ?: 0L) * 1000L
        }
        return total
    }

    // ---------- Boucle ----------

    private fun loop() {
        if (!running) return
        config = BotConfigStore.load(this)
        val cfg = config
        val base = (cfg?.pauseBetweenTasksMs ?: 800L).coerceIn(400L, 3000L)

        try {
            tick()
        } catch (e: Exception) {
            debug("Erreur : ${e.message}")
        }

        if (running) {
            val delay = if (linkClicked) 350L else base + jitter(base, cfg?.jitterPercent ?: 10)
            handler.postDelayed({ loop() }, delay)
        }
    }

    // ============================================================
    // GESTION MULTI-COMPTES CHROME
    // ============================================================

    private val chromePackages = setOf(
        "com.android.chrome",
        "com.chrome.beta",
        "com.chrome.dev"
    )

    private fun isChrome(pkg: String): Boolean = pkg in chromePackages

    private var lastTabSwitch = 0L

    /**
     * Bascule vers l'onglet suivant du compte Chrome.
     * On ouvre l'URL pr.social via Chrome pour forcer un nouvel onglet.
     */
    private fun switchToNextChromeAccount() {
        val now = System.currentTimeMillis()
        if (now - lastTabSwitch < (config?.chromeTabSwitchDelayMs ?: 2500L)) return
        lastTabSwitch = now

        val idx = BotState.nextAccount()
        note("↻ Bascule vers compte Chrome ${idx + 1}/${BotState.accountCount()}")

        try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setPackage("com.android.chrome")
                data = android.net.Uri.parse("https://pr.social")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            startActivity(intent)
        } catch (_: Exception) {
            note("⚠ Impossible d'ouvrir Chrome")
        }
    }

    private fun tick() {
        val now = System.currentTimeMillis()
        if (manualPaused) return

        val pauseEnd = maxOf(pausedUntil, hourlyPausedUntil)
        if (pauseEnd > now) return

        if (pausedUntil > 0L && pausedUntil <= now) {
            pausedUntil = 0L
            lastProgress = now
            BotState.status = "En cours"
            note("▶ Reprise après la pause de sécurité")
        }
        if (hourlyPausedUntil > 0L && hourlyPausedUntil <= now) {
            hourlyPausedUntil = 0L
            lastProgress = now
            BotState.status = "En cours"
            note("▶ Reprise après la limite horaire")
        }

        if (now - lastProgress > IDLE_MS) {
            stopWithAlert("Aucune nouvelle tâche depuis 20 min")
            return
        }

        val root = rootInActiveWindow ?: return
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg.isEmpty() || pkg == packageName) return

        if (pkg != INSTAGRAM_PACKAGE && !isChrome(pkg)) {
            strayAt = 0L
            strayBacks = 0
        }

        if (isChrome(pkg)) {
            handleChrome(root, now)
            return
        }

        if (!linkClicked && !postSubmitActive && !abandoning) {
            val sig = pkg.hashCode() * 31 + rowText(root).hashCode()
            if (sig != lastSig) {
                lastSig = sig
                sigSince = now
            } else if (now - sigSince > 45000L) {
                sigSince = now
                note("Écran figé 45 s : fermeture de la fenêtre")
                if (sheetTitle(root) != null) closeSheet(root)
                else performGlobalAction(GLOBAL_ACTION_BACK)
                return
            }
        }

        val limitRemaining = detectHourlyLimitRemaining(root, now)
        if (limitRemaining > 0L) return

        onInstagramTask = linkClicked && pkg == INSTAGRAM_PACKAGE

        if (pkg == INSTAGRAM_PACKAGE && linkClicked && isActionBlocked(root)) {
            stopWithAlert("Instagram a affiché un blocage d'action")
            return
        }

        val limit = if (screenshotRequired) FOLLOW_TIMEOUT_SHOT_MS else FOLLOW_TIMEOUT_MS
        if (linkClicked && now - linkClickedAt > limit) {
            note("Tâche non terminée dans le délai : abandon")
            expectedHandle?.let { BotState.skip("@$it", this) }
            resetFollowState()
            resetPostSubmit()
            abandoning = true
            if (pkg == INSTAGRAM_PACKAGE) performGlobalAction(GLOBAL_ACTION_BACK)
            return
        }

        if (linkClicked && screenshotRequired && pkg == sheetPkg && !postSubmitActive &&
            (has(root, "Capture d'écran envoyée") || has(root, "En vérification"))
        ) {
            note("Envoi confirmé par la plateforme")
            recordVerification(now)
            return
        }

        if (!postSubmitActive && !linkClicked &&
            has(root, "En vérification") && has(root, "Tâche suivante")
        ) {
            if (now - lastNextClick > 1500L) {
                lastNextClick = now
                note("Fenêtre « En vérification » : clic sur « Tâche suivante »")
                if (!clickText(root, "Tâche suivante")) tapText(root, "Tâche suivante")
            }
            return
        }

        if (linkClicked && !screenshotRequired && sheetPkg.isNotEmpty() && pkg == sheetPkg &&
            (has(root, "Un peu trop vite") || has(root, "Revérifier"))
        ) {
            if (!recheckReopened) {
                recheckReopened = true
                recheckTries++
                if (recheckTries > 3) {
                    stopWithAlert("Vérification refusée plusieurs fois")
                    return
                }
                followConfirmed = false
                followConfirmedAt = 0L
                followClickTries = 0
                lastFollowClick = 0L
                returnAttempts = 0
                lastReturnAttempt = 0L
                recheckAt = 0L
                resetPostSubmit()
                note("Trop vite : on rouvre le profil")
            }

            if (!followConfirmed) {
                if (now - recheckAt > 2500L) {
                    recheckAt = now
                    val link = findProfileLink(root)
                    if (link == null || link.second != expectedHandle) {
                        stopWithAlert("Profil introuvable pour la revérification")
                        return
                    }
                    if (clickNode(link.first)) linkClickedAt = now
                }
                return
            }

            if (now - recheckAt < 800L) return
            recheckAt = now
            note("Suivi reconfirmé : Revérifier")
            if (clickText(root, "Revérifier") || tapText(root, "Revérifier")) {
                recheckReopened = false
                postSubmitActive = true
                nextTaskClicked = false
                lastNextTaskClick = 0L
                postSubmitBackTries = 0
                lastPostSubmitBack = 0L
                postSubmitArmed = false
                submittedAt = now
                lastPostSubmitPendingAt = now
            }
            return
        }

        // PHASE POST-SOUMISSION
        if (postSubmitActive) {
            val pendingToast = has(root, "envoyé pour vérification")

            if (!nextTaskClicked) {
                if (has(root, "Tâche suivante") && !pendingToast) {
                    if (now - lastNextTaskClick < 1500L) return
                    lastNextTaskClick = now
                    note("Clic sur « Tâche suivante »")
                    if (clickText(root, "Tâche suivante") || tapText(root, "Tâche suivante")) {
                        nextTaskClicked = true
                        postSubmitArmed = false
                        postSubmitBackTries = 0
                        lastPostSubmitBack = 0L
                    }
                    return
                }

                if (pendingToast) {
                    lastPostSubmitPendingAt = now
                    return
                }

                if (lastPostSubmitPendingAt == 0L) lastPostSubmitPendingAt = submittedAt
                if (now - lastPostSubmitPendingAt > 30000L) {
                    note("Bouton « Tâche suivante » introuvable : on continue")
                    nextTaskClicked = true
                    postSubmitArmed = false
                }
                return
            }

            if (!screenshotRequired) {
                resetPostSubmit()
                resetFollowState()
                BotState.status = "En cours"
                note("Retour à la liste des tâches")
                return
            }

            if (pkg == sheetPkg) {
                if (has(root, "Tâche suivante") && !has(root, "envoyé pour vérification") &&
                    now - lastNextTaskClick > 4000L
                ) {
                    lastNextTaskClick = now
                    note("Clic tardif sur « Tâche suivante »")
                    if (!clickText(root, "Tâche suivante")) tapText(root, "Tâche suivante")
                    return
                }

                val sheetStillOpen = has(root, "Envoyer pour vérification") ||
                    has(root, "Vérifier mon") ||
                    has(root, "Ajouter une capture") ||
                    has(root, "Changer") ||
                    has(root, "récompense")

                if (!postSubmitArmed) {
                    if (!sheetStillOpen && now - lastNextTaskClick > 700L) {
                        postSubmitArmed = true
                        lastPostSubmitBack = 0L
                        postSubmitBackTries = 0
                        note("Envoi des 3 retours (après capture)")
                    } else {
                        if (sheetStillOpen && now - lastNextTaskClick > 4000L &&
                            !has(root, "En vérification") && !has(root, "Tâche suivante")
                        ) {
                            note("Nouvelle fenêtre ouverte : fin de la phase post-envoi")
                            resetPostSubmit()
                            resetFollowState()
                            BotState.status = "En cours"
                        }
                        return
                    }
                }

                if (postSubmitBackTries >= 3) {
                    resetPostSubmit()
                    resetFollowState()
                    BotState.status = "En cours"
                    note("Retour à la liste des tâches")
                    return
                }
                if (now - lastPostSubmitBack < 900L) return
                lastPostSubmitBack = now
                postSubmitBackTries++
                performGlobalAction(GLOBAL_ACTION_BACK)
                note("Retour post-capture ($postSubmitBackTries/3)")
                return
            }
            return
        }

        if (linkClicked && pkg == sheetPkg && has(root, "Envoyer pour vérification")) {
            if (followConfirmed) submitScreenshotTask(root, now)
            return
        }

        if (pkg == INSTAGRAM_PACKAGE) {
            if (linkClicked) {
                if (screenshotRequired) {
                    handleInstagramProfile(root, now)
                } else if (followConfirmed) {
                    if (now - followConfirmedAt < 800L) {
                        handleInstagramProfile(root, now)
                    } else {
                        returnToPlatform()
                    }
                } else {
                    handleInstagramProfile(root, now)
                }
            } else {
                if (strayAt == 0L) strayAt = now
                if (now - strayAt > 5000L) {
                    if (strayBacks < 3) {
                        if (now - lastReturnAttempt >= 900L) {
                            lastReturnAttempt = now
                            strayBacks++
                            note("Instagram hors tâche : retour $strayBacks/3")
                            performGlobalAction(GLOBAL_ACTION_BACK)
                        }
                    } else {
                        strayAt = now
                        strayBacks = 0
                    }
                }
            }
            return
        }

        if (linkClicked) {
            if (pkg == sheetPkg) {
                if (screenshotRequired && !followConfirmed &&
                    now - linkClickedAt > 15000L && has(root, "Ajouter une capture")
                ) {
                    followConfirmed = true
                    note("Retour sur PR.Social : capture supposée prise")
                }
                if (screenshotRequired) {
                    if (has(root, "Changer")) {
                        submitScreenshotTask(root, now)
                    } else if (followConfirmed) {
                        pickedImage = false
                        imageTapAt = 0L
                        imageTapTries = 0
                        openScreenshotPicker(root, now)
                    }
                } else if (followConfirmed && has(root, "Vérifier mon")) {
                    if (findProfileLink(root)?.second != expectedHandle) {
                        stopWithAlert("La tâche affichée ne correspond plus au profil suivi")
                        return
                    }
                    if (clickText(root, "Vérifier mon")) recordVerification(now)
                }
            } else if (screenshotRequired && followConfirmed) {
                pickLatestScreenshot(root, now)
            }
            return
        }

        if (abandoning) {
            if (has(root, "Oui, annuler")) {
                if (now - lastCancel > 1500) {
                    lastCancel = now
                    clickText(root, "Oui, annuler")
                }
            } else if (has(root, "Annuler la tâche")) {
                if (now - lastCancel > 1500) {
                    lastCancel = now
                    clickText(root, "Annuler la tâche")
                }
            } else {
                abandoning = false
            }
            return
        }

        val title = sheetTitle(root)
        if (title != null && !norm(title).contains("abonnement sur instagram")) {
            if (has(root, "Oui, annuler")) {
                if (now - lastCancel > 1500L) {
                    lastCancel = now
                    note("Autre tâche ($title) : confirmation de l'annulation")
                    clickText(root, "Oui, annuler")
                }
            } else if (has(root, "Annuler la tâche")) {
                if (now - lastCancel > 1500L) {
                    lastCancel = now
                    note("Autre tâche ($title) : annulation")
                    clickText(root, "Annuler la tâche")
                }
            } else {
                note("Autre tâche ($title) : fermeture de la fenêtre")
                closeSheet(root)
            }
            return
        }

        if (has(root, "Trouver des tâches similaires")) {
            handleSimilarTasksButton(root, now)
            return
        }

        if (has(root, "places sont prises") && has(root, "Tâche suivante")) {
            nextTask(root)
            return
        }
        nextTries = 0

        if (has(root, "autre tâche en cours")) {
            note("Ouverture de l'autre tâche en cours")
            clickText(root, "Ouvrir l'autre tâche")
            return
        }

        if (has(root, "instagram.com") &&
            (has(root, "Vérifier mon") || has(root, "Ajouter une capture") ||
                has(root, "Ajoutez une capture"))
        ) {
            val link = findProfileLink(root)
            if (link == null) {
                stopWithAlert("Impossible d'identifier un seul profil dans le lien Instagram")
                return
            }
            val linkNode = link.first
            val handle = link.second
            val reward = findReward(root)
            val needsShot = has(root, "Ajoutez une capture")

            note("Lien @$handle : tentative d'ouverture")
            if (clickNode(linkNode)) {
                resetFollowState()
                resetPostSubmit()
                resetStartGuard()
                resetSimilarGuard()
                screenshotRequired = needsShot
                currentReward = reward
                expectedHandle = handle
                sheetPkg = pkg
                linkClicked = true
                linkClickedAt = now
                lastProgress = now
                if (needsShot) {
                    note("Profil @$handle ouvert : le bot va suivre, prends ta capture puis reviens")
                } else {
                    note("Profil @$handle ouvert : le bot va suivre")
                }
            }
            return
        }

        if (has(root, "Commencer")) {
            val startTitle = sheetTitle(root)
            if (startTitle != null && norm(startTitle).contains("abonnement sur instagram")) {
                handleStartButton(root, now)
            } else {
                note("Ignoré : ${startTitle ?: "titre illisible"}")
                rememberHandle(root)
                closeSheet(root)
            }
            return
        }

        if (has(root, "Tâche en cours") && has(root, "Continuer")) {
            note("Reprise de la tâche en cours")
            clickText(root, "Continuer")
            return
        }

        if (openNextSubscription(root)) {
            lastProgress = now
            note("Tâche d'abonnement ouverte")
            return
        }

        if (onList(root)) refreshList()
    }

    // ============================================================
    // GESTION CHROME (multi-comptes)
    // ============================================================

    private var chromeLastRefresh = 0L

    private fun handleChrome(root: AccessibilityNodeInfo, now: Long) {
        // Si Chrome est ouvert sur une page "pr.social" → on rafraîchit pour voir les tâches
        // puis on bascule entre comptes après un certain temps.
        if (now - chromeLastRefresh < 3000L) return
        chromeLastRefresh = now

        val isPrSocial = has(root, "pr.social") || has(root, "Récompense") || has(root, "récompense")

        if (isPrSocial) {
            if (has(root, "Tâche en cours") && has(root, "Continuer")) {
                note("Chrome : reprise tâche en cours")
                clickText(root, "Continuer")
                return
            }
            if (openNextSubscription(root)) {
                note("Chrome : tâche ouverte")
                return
            }
            if (onList(root)) {
                // Rafraîchir comme sur l'appli
                refreshList()
                // Toutes les N refresh, on bascule de compte Chrome
                if (BotState.verified > 0 && BotState.verified % 5 == 0) {
                    switchToNextChromeAccount()
                }
            }
        } else {
            // Chrome pas encore sur pr.social : on ouvre l'URL
            note("Chrome : ouverture pr.social")
            try {
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setPackage("com.android.chrome")
                    data = android.net.Uri.parse("https://pr.social")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(intent)
            } catch (_: Exception) {}
        }
    }

    // ---------- Anti-boucle « Tâches similaires » ----------

    private fun handleSimilarTasksButton(root: AccessibilityNodeInfo, now: Long) {
        if (now - lastSimilarAt > 6000L) {
            similarClickTries = 0
            lastSimilarClick = 0L
        }
        lastSimilarAt = now
        if (now - lastSimilarClick < 1500L) return
        lastSimilarClick = now
        similarClickTries++

        if (similarClickTries > 5) {
            note("« Tâches similaires » inopérant : fermeture")
            rememberHandle(root)
            closeSheet(root)
            resetSimilarGuard()
            return
        }

        note("Clic sur « Tâches similaires » (essai $similarClickTries)")
        when {
            similarClickTries % 3 == 1 -> clickText(root, "Trouver des tâches similaires")
            similarClickTries % 3 == 2 -> tapText(root, "Trouver des tâches similaires")
            else -> {
                val nodes = mutableListOf<AccessibilityNodeInfo>()
                findAll(root, "Trouver des tâches similaires", nodes)
                val visible = nodes.firstOrNull { it.isVisibleToUser }
                if (visible != null) {
                    val r = Rect()
                    visible.getBoundsInScreen(r)
                    tap(r.exactCenterX(), r.exactCenterY())
                } else {
                    clickText(root, "Trouver des tâches similaires")
                }
            }
        }
    }

    // ---------- Anti-boucle « Commencer » ----------

    private fun sheetIdentity(root: AccessibilityNodeInfo): String {
        val title = sheetTitle(root) ?: ""
        val handle = findProfileLink(root)?.second ?: ""
        return "$title|$handle"
    }

    private fun handleStartButton(root: AccessibilityNodeInfo, now: Long) {
        if (has(root, "Commencer dans")) {
            lastSheetOpenAt = now
            note("Attente du minuteur « Commencer »")
            return
        }
        if (now - lastStartClick > 8000L) {
            startClickTries = 0
            sameSheetOpenCount = 0
            lastStartSheetIdentity = ""
        }

        val identity = sheetIdentity(root)
        if (identity != lastStartSheetIdentity) {
            lastStartSheetIdentity = identity
            startClickTries = 0
            sameSheetOpenCount = 0
            lastSheetOpenAt = now
        } else if (now - lastSheetOpenAt > 4000L) {
            lastSheetOpenAt = now
            sameSheetOpenCount++
        }

        if (now - lastStartClick < 1500L) return
        lastStartClick = now
        startClickTries++

        if (startClickTries <= 3) {
            note("Commencer cliqué (essai $startClickTries)")
            if (clickText(root, "Commencer")) return
            if (tapText(root, "Commencer")) return
        }

        if (startClickTries <= 5) {
            val nodes = mutableListOf<AccessibilityNodeInfo>()
            findAll(root, "Commencer", nodes)
            val visible = nodes.firstOrNull { it.isVisibleToUser }
            if (visible != null) {
                val r = Rect()
                visible.getBoundsInScreen(r)
                note("Anti-boucle : tap ciblé sur Commencer")
                tap(r.exactCenterX(), r.exactCenterY())
                return
                    }
        }

        if (sameSheetOpenCount >= 3 || startClickTries >= 6) {
            note("Commencer inopérant : fermeture de la sheet pour retenter")
            rememberHandle(root)
            closeSheet(root)
            resetStartGuard()
        }
    }

    private fun recordVerification(now: Long) {
        cycleCount++
        BotState.verified++
        BotState.earned += currentReward
        note("Tâche envoyée (récompense affichée : " +
            String.format("%.4f", currentReward) + " \$)")
        currentReward = 0.0
        verifiedSinceBreak++
        lastProgress = now
        submittedAt = now
        lastPostSubmitPendingAt = now

        postSubmitActive = true
        nextTaskClicked = false
        lastNextTaskClick = 0L
        postSubmitBackTries = 0
        lastPostSubmitBack = 0L
        postSubmitArmed = false

        startClickTries = 0
        sameSheetOpenCount = 0
        lastStartSheetIdentity = ""

        val cfg = config
        val max = cfg?.maxCycles ?: 0
        val every = cfg?.pauseEveryTasks ?: 0

        if (max > 0 && cycleCount >= max) {
            stopBot("Cycles terminés")
        } else if (every > 0 && verifiedSinceBreak >= every) {
            val minutes = (cfg?.pauseMinutes ?: 3).coerceIn(1, 15)
            verifiedSinceBreak = 0
            pausedUntil = now + minutes * 60_000L
            BotState.status = "Pause de sécurité"
            note("⏸ Pause de sécurité : $minutes min")
        }
    }

    // ---------- Tâche à capture ----------
    private val submitLabels = listOf("Envoyer pour vérification", "Envoyer", "Soumettre")

    private fun submitScreenshotTask(root: AccessibilityNodeInfo, now: Long) {
        if (!followConfirmed) return
        if (now - lastSubmit < 2000L) return

        if (findProfileLink(root)?.second != expectedHandle) {
            stopWithAlert("La tâche affichée ne correspond plus au profil suivi")
            return
        }

        lastSubmit = now
        for (label in submitLabels) {
            if (has(root, label)) {
                note("Envoi : clic sur « $label »")
                if (clickText(root, label)) {
                    cancelCaptureNotification()
                    recordVerification(now)
                    return
                }
            }
        }
        note("Bouton d'envoi introuvable")
    }

    private fun openScreenshotPicker(root: AccessibilityNodeInfo, now: Long) {
        if (now - lastOpenPicker < 3000L) return
        if (!has(root, "Ajouter une capture")) return
        lastOpenPicker = now
        note("Ouverture du sélecteur de capture")
        clickText(root, "Ajouter une capture")
    }

    // ---------- Sélecteur : plus récente + OK ----------

    private fun pickLatestScreenshot(root: AccessibilityNodeInfo, now: Long) {
        if (now - lastPick < 800L) return
        lastPick = now

        if (pickedImage) {
            if (now - imageTapAt < 700L) return
            if (now - lastConfirmTry < 800L) return
            lastConfirmTry = now

            val confirmLabels = listOf(
                "OK", "Ok", "ok",
                "Ajouter", "Ajoutez", "Terminé", "Terminer", "Valider", "Confirmer",
                "Sélectionner", "Choisir", "Utiliser",
                "Done", "Add", "Select", "Confirm", "Open", "Ouvrir", "Use"
            )
            for (label in confirmLabels) {
                if (has(root, label) && clickText(root, label)) {
                    note("Sélecteur : confirmation « $label »")
                    return
                }
            }

            imageTapTries++
            if (imageTapTries >= 3) {
                note("Sélecteur : aucun bouton OK trouvé, on retape l'image")
                pickedImage = false
                imageTapTries = 0
            }
            return
        }

        val items = mutableListOf<Rect>()
        collectPickerItems(root, items)
        if (items.isEmpty()) {
            note("Sélecteur : aucune image trouvée")
            return
        }
        val first = items.minWithOrNull(
            compareBy<Rect>({ it.top }, { it.left })
        ) ?: return

        pickedImage = true
        imageTapAt = now
        imageTapTries = 0
        note("Sélecteur : image la plus récente sélectionnée")
        tap(first.exactCenterX(), first.exactCenterY())
    }

    private fun collectPickerItems(n: AccessibilityNodeInfo?, out: MutableList<Rect>) {
        if (n == null) return
        val cls = n.className?.toString().orEmpty()
        val desc = norm(n.contentDescription?.toString())
        val txt = norm(n.text?.toString())
        val resId = n.viewIdResourceName.orEmpty().lowercase()

        val isFolder = "folder" in resId || "album" in resId || "dossier" in txt
        val looksLikeImage = !isFolder && (
            cls.contains("ImageView") ||
                "screenshot" in txt || "capture" in txt || "capture" in desc ||
                "photo" in desc || "image" in desc || "media" in resId
        )

        if (n.isVisibleToUser && looksLikeImage) {
            val r = Rect()
            n.getBoundsInScreen(r)
            val dm = resources.displayMetrics
            val minSize = (dm.widthPixels * 0.12f).toInt()
            val belowBar = r.top > dm.heightPixels * 0.10f
            val aboveNav = r.bottom < dm.heightPixels * 0.90f
            if (r.width() >= minSize && r.height() >= minSize && belowBar && aboveNav) {
                out.add(r)
            }
        }
        for (i in 0 until n.childCount) collectPickerItems(n.getChild(i), out)
    }

    // ---------- Tâche suivante ----------

    private fun nextTask(root: AccessibilityNodeInfo) {
        val now = System.currentTimeMillis()
        if (now - lastNextClick < 1500L) return
        lastNextClick = now
        nextTries++
        note("Tâche suivante (essai $nextTries)")
        when {
            nextTries > 9 -> {
                nextTries = 0
                closeSheet(root)
            }
            nextTries % 3 == 1 -> clickText(root, "Tâche suivante")
            nextTries % 3 == 2 -> tapText(root, "Tâche suivante")
            else -> {
                val d = resources.displayMetrics
                tap(d.widthPixels / 2f, d.heightPixels * 0.93f)
            }
        }
    }

    private fun tapText(root: AccessibilityNodeInfo, text: String): Boolean {
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        try {
            findAll(root, text, nodes)
        } catch (_: Exception) {
            return false
        }
        var best: Rect? = null
        for (n in nodes) {
            if (!n.isVisibleToUser) continue
            val r = Rect()
            n.getBoundsInScreen(r)
            if (r.width() <= 0 || r.height() <= 0) continue
            val b = best
            if (b == null || r.top > b.top) best = r
        }
        val target = best ?: return false
        return tap(target.exactCenterX(), target.exactCenterY())
    }

    // ---------- Profil Instagram ----------

    private val profileLinkRegex = Regex(
        """(?:^|[\s(])(?:https?://)?(?:www\.|m\.)?instagram\.com/([a-z0-9._]{1,30})/?(?=$|[\s?#)])""",
        RegexOption.IGNORE_CASE
    )

    private val nonProfilePaths = setOf(
        "p", "reel", "reels", "stories", "explore", "accounts", "direct", "about", "challenge"
    )

    private fun findProfileLink(root: AccessibilityNodeInfo): Pair<AccessibilityNodeInfo, String>? {
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        findAll(root, "instagram.com", nodes)
        val matches = linkedMapOf<String, AccessibilityNodeInfo>()

        for (node in nodes) {
            for (label in listOf(node.text, node.contentDescription)) {
                for (match in profileLinkRegex.findAll(label?.toString().orEmpty())) {
                    val handle = norm(match.groupValues[1])
                    if (handle !in nonProfilePaths && !matches.containsKey(handle)) {
                        matches[handle] = node
                    }
                }
            }
        }

        val match = matches.entries.singleOrNull() ?: return null
        return Pair(match.value, match.key)
    }

    private val followedLabels = setOf("abonné(e)", "abonné", "abonnée", "following", "suivi(e)", "suivi")
    private val requestedLabels = setOf("demandé", "demandé(e)", "demandée", "requested")
    private val followLabels = setOf("suivre", "follow")
    private val followStateLabels = followLabels + followedLabels + requestedLabels

    private fun matchesLabel(node: AccessibilityNodeInfo, labels: Set<String>): Boolean =
        norm(node.text?.toString()).trim() in labels ||
            norm(node.contentDescription?.toString()).trim() in labels

    private fun collectExactLabels(
        node: AccessibilityNodeInfo?,
        labels: Set<String>,
        out: MutableList<AccessibilityNodeInfo>
    ) {
        if (node == null) return
        if (node.isVisibleToUser && matchesLabel(node, labels)) out.add(node)
        for (i in 0 until node.childCount) collectExactLabels(node.getChild(i), labels, out)
    }

    private fun findProfileAction(
        root: AccessibilityNodeInfo,
        handle: String
    ): AccessibilityNodeInfo? {

        val anchors = mutableListOf<AccessibilityNodeInfo>()
        collectExactLabels(root, setOf(handle, "@$handle"), anchors)
        if (anchors.isEmpty()) return null

        val actions = mutableListOf<AccessibilityNodeInfo>()
        collectExactLabels(root, followStateLabels, actions)
        if (actions.isEmpty()) return null

        val candidates = mutableListOf<Pair<Int, AccessibilityNodeInfo>>()

        for (anchor in anchors) {
            val anchorBounds = Rect()
            anchor.getBoundsInScreen(anchorBounds)

            for (action in actions) {
                val actionBounds = Rect()
                action.getBoundsInScreen(actionBounds)
                if (actionBounds.width() <= 0 || actionBounds.height() <= 0) continue
                val distance = actionBounds.centerY() - anchorBounds.centerY()
                if (distance > 0) candidates.add(Pair(distance, action))
            }
        }

        return candidates.minByOrNull { it.first }?.second
    }

    private fun handleInstagramProfile(root: AccessibilityNodeInfo, now: Long) {
        val handle = expectedHandle
        if (handle == null) {
            note("DIAG : profil ouvert, mais expectedHandle est vide")
            return
        }

        val action = findProfileAction(root, handle)
        if (action == null) {
            val labels = mutableListOf<AccessibilityNodeInfo>()
            collectExactLabels(root, followStateLabels, labels)
            val found = labels.mapNotNull {
                it.text?.toString() ?: it.contentDescription?.toString()
            }.joinToString(", ")
            note("DIAG : bouton introuvable pour @$handle [$found]")
            return
        }
        when {
            matchesLabel(action, requestedLabels) ->
                stopWithAlert("Demande envoyée à @$handle : abonnement non confirmé")

            matchesLabel(action, followLabels) -> {
                if (followConfirmed) {
                    followConfirmed = false
                    note("« Suivre » est revenu : abonnement non pris, nouvel essai")
                }
                if (now - lastFollowClick < 1500L) return
                lastFollowClick = now
                followClickTries++
                if (followClickTries > 5) {
                    note("Bouton Suivre cliqué plusieurs fois, attente de confirmation")
                    return
                }
                note("Clic sur « Suivre » pour @$handle (essai $followClickTries)")
                if (!clickNode(action)) {
                    val r = Rect()
                    action.getBoundsInScreen(r)
                    if (r.width() > 0 && r.height() > 0) {
                        tap(r.exactCenterX(), r.exactCenterY())
                    }
                }
            }

            matchesLabel(action, followedLabels) -> {
                if (!followConfirmed) {
                    followConfirmed = true
                    followConfirmedAt = now
                    lastProgress = now
                    if (screenshotRequired) {
                        note("Abonnement à @$handle confirmé : prends ta capture puis reviens")
                        notifyCaptureNeeded(handle)
                    } else {
                        note("Abonnement à @$handle confirmé, retour sur PR.Social")
                    }
                }
                if (!screenshotRequired) returnToPlatform()
            }
        }
    }

    private val blockTexts = listOf(
        "action bloquée", "action blocked", "réessayez plus tard", "try again later",
        "limitons certaines activités", "we limit how often"
    )

    private fun isActionBlocked(root: AccessibilityNodeInfo): Boolean =
        blockTexts.any { has(root, it) }

    private fun returnToPlatform() {
        val now = System.currentTimeMillis()
        if (now - lastReturnAttempt < 1200) return

        if (returnAttempts >= 6) {
            stopWithAlert("Abonnement détecté, mais retour sur PR.Social impossible")
            return
        }

        lastReturnAttempt = now
        returnAttempts++

        if (returnAttempts % 4 != 0) {
            performGlobalAction(GLOBAL_ACTION_BACK)
        } else {
            try {
                val intent = packageManager.getLaunchIntentForPackage(sheetPkg)
                if (intent != null) {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(intent)
                }
            } catch (_: Exception) {}
        }
    }

    // ---------- Gains ----------

    private fun collectRewards(n: AccessibilityNodeInfo?, out: MutableList<Pair<Int, Double>>) {
        if (n == null) return
        val text = n.text?.toString()?.trim().orEmpty()
        val match = Regex("^\\$\\s?(\\d+(?:[.,]\\d+)?)$").find(text)
        val value = match?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()

        if (value != null) {
            val bounds = Rect()
            n.getBoundsInScreen(bounds)
            out.add(Pair(bounds.top, value))
        }

        for (i in 0 until n.childCount) collectRewards(n.getChild(i), out)
    }

    private fun findReward(root: AccessibilityNodeInfo): Double {
        return try {
            val anchors = mutableListOf<AccessibilityNodeInfo>()
            findAll(root, "récompense", anchors)
            val anchor = anchors.firstOrNull() ?: return 0.0
            val bounds = Rect()
            anchor.getBoundsInScreen(bounds)
            val rewards = mutableListOf<Pair<Int, Double>>()
            collectRewards(root, rewards)
            rewards.filter { it.first >= bounds.top }.minByOrNull { it.first }?.second ?: 0.0
        } catch (_: Exception) {
            0.0
        }
    }

    // ---------- Liste et actualisation ----------

    private fun onList(root: AccessibilityNodeInfo): Boolean =
        has(root, "mieux payées") || has(root, "tâches sur") || has(root, "tâches ·")

    private fun openNextSubscription(root: AccessibilityNodeInfo): Boolean {
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        try {
            findAll(root, "Abonnement sur Instagram", nodes)
        } catch (_: Exception) {
            return false
        }

        for (node in nodes) {
            val text = norm(rowText(rowOf(node)))
            if (BotState.isSkippedText(text)) continue
            if (clickNode(node)) {
                startClickTries = 0
                sameSheetOpenCount = 0
                lastStartSheetIdentity = ""
                resetSimilarGuard()
                return true
            }
        }
        return false
    }

    private fun countText(n: AccessibilityNodeInfo?, text: String): Int {
        if (n == null) return 0
        var count = if (norm(n.text?.toString()).contains(text) ||
            norm(n.contentDescription?.toString()).contains(text)
        ) 1 else 0

        for (i in 0 until n.childCount) count += countText(n.getChild(i), text)
        return count
    }

    private fun rowOf(n: AccessibilityNodeInfo): AccessibilityNodeInfo {
        var cur = n
        for (i in 0 until 4) {
            val parent = cur.parent ?: return cur
            if (countText(parent, "abonnement sur instagram") > 1) return cur
            cur = parent
        }
        return cur
    }

    private fun rowText(n: AccessibilityNodeInfo?): String {
        if (n == null) return ""
        val text = StringBuilder()
        n.text?.let { text.append(it).append(' ') }
        n.contentDescription?.let { text.append(it).append(' ') }
        for (i in 0 until n.childCount) text.append(rowText(n.getChild(i)))
        return text.toString()
    }

    private fun refreshList() {
        val now = System.currentTimeMillis()
        if (now - lastRefresh < refreshGap) return
        lastRefresh = now

        val cfgMs = (config?.refreshMs ?: 6000L).let {
            if (it < 3000L) 6000L else it.coerceAtMost(60000L)
        }
        refreshGap = cfgMs + Random.nextLong(0L, 2000L)

        val display = resources.displayMetrics
        val x = display.widthPixels / 2f
        val path = Path().apply {
            moveTo(x, display.heightPixels * 0.35f)
            lineTo(x, display.heightPixels * 0.80f)
        }

        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 350))
            .build()

        dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                handler.postDelayed({ tapInstagramTab() }, 900L)
            }
        }, null)
    }

    private fun tapInstagramTab() {
        if (!running || linkClicked || postSubmitActive || abandoning) return
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() == INSTAGRAM_PACKAGE) return
        if (!onList(root)) return

        val d = resources.displayMetrics
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        try {
            findAll(root, "instagram", nodes)
        } catch (_: Exception) {}

        val tab = nodes.firstOrNull { n ->
            if (!n.isVisibleToUser) return@firstOrNull false
            val r = Rect()
            n.getBoundsInScreen(r)
            r.top > d.heightPixels * 0.12f && r.top < d.heightPixels * 0.30f
        }

        if (tab != null && clickNode(tab)) {
            note("Onglet Instagram sélectionné")
            return
        }

        note("Onglet Instagram : tap par position")
        tap(d.widthPixels * 0.31f, d.heightPixels * 0.229f)
    }

    // ---------- Fenêtres et titres ----------

    private fun collectHandles(n: AccessibilityNodeInfo?, out: MutableList<Pair<Int, String>>) {
        if (n == null) return
        val text = n.text?.toString()?.trim().orEmpty()
        if (text.startsWith("@") && text.length > 1 && !text.contains(' ')) {
            val bounds = Rect()
            n.getBoundsInScreen(bounds)
            if (bounds.width() > 0) out.add(Pair(bounds.top, text))
        }
        for (i in 0 until n.childCount) collectHandles(n.getChild(i), out)
    }

    private fun rememberHandle(root: AccessibilityNodeInfo) {
        val anchors = mutableListOf<AccessibilityNodeInfo>()
        findAll(root, "récompense", anchors)
        val anchor = anchors.firstOrNull() ?: return
        val bounds = Rect()
        anchor.getBoundsInScreen(bounds)
        val handles = mutableListOf<Pair<Int, String>>()
        collectHandles(root, handles)
        val handle = handles.filter { it.first < bounds.top }.maxByOrNull { it.first } ?: return
        BotState.skip(handle.second, this)
    }

    private fun collectCloseCandidates(
        n: AccessibilityNodeInfo?,
        anchorTop: Int,
        out: MutableList<Pair<Int, AccessibilityNodeInfo>>
    ) {
        if (n == null) return
        if (n.isVisibleToUser && n.isClickable && n.text.isNullOrBlank()) {
            val d = resources.displayMetrics
            val r = Rect()
            n.getBoundsInScreen(r)
            val w = r.width()
            val h = r.height()
            val minS = (d.widthPixels * 0.06f).toInt()
            val maxS = (d.widthPixels * 0.16f).toInt()
            val square = w in minS..maxS && h in minS..maxS && abs(w - h) <= w * 0.3f
            val right = r.centerX() > d.widthPixels * 0.7f
            val above = r.bottom <= anchorTop && anchorTop - r.bottom < d.heightPixels * 0.2f
            if (square && right && above) out.add(Pair(r.top, n))
        }
        for (i in 0 until n.childCount) collectCloseCandidates(n.getChild(i), anchorTop, out)
    }

    private fun closeSheet(root: AccessibilityNodeInfo) {
        val now = System.currentTimeMillis()
        if (now - lastClose < 1500) return
        val anchors = mutableListOf<AccessibilityNodeInfo>()
        findAll(root, "récompense", anchors)
        val anchor = anchors.firstOrNull() ?: return

        lastClose = now
        val bounds = Rect()
        anchor.getBoundsInScreen(bounds)

        val candidates = mutableListOf<Pair<Int, AccessibilityNodeInfo>>()
        try {
            collectCloseCandidates(root, bounds.top, candidates)
        } catch (_: Exception) {}
        val btn = candidates.maxByOrNull { it.first }?.second
        if (btn != null) {
            if (btn.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                note("Fermeture : bouton trouvé")
                return
            }
            val r = Rect()
            btn.getBoundsInScreen(r)
            if (r.width() > 0 && r.height() > 0) {
                note("Fermeture : tap sur le bouton trouvé")
                tap(r.exactCenterX(), r.exactCenterY())
                return
            }
        }

        note("Fermeture : bouton introuvable, tap par position")
        val width = resources.displayMetrics.widthPixels
        tap(width * 0.905f, bounds.exactCenterY() - 155f * (width / 1080f))
    }

    private val titleRegex = Regex("^[^@]{2,30} sur [^@]{1,30}$")

    private fun collectTitles(n: AccessibilityNodeInfo?, out: MutableList<Pair<Int, String>>) {
        if (n == null) return
        val text = n.text?.toString()?.trim().orEmpty()
        val t = norm(text)
        if (text.isNotEmpty() &&
            '$' !in text &&
            ':' !in text &&
            "places" !in t &&
            "tâche" !in t &&
            "taches" !in t &&
            "récompense" !in t &&
            "recompense" !in t &&
            titleRegex.matches(t)
        ) {
            val bounds = Rect()
            n.getBoundsInScreen(bounds)
            out.add(Pair(bounds.top, text))
        }
        for (i in 0 until n.childCount) collectTitles(n.getChild(i), out)
    }

    private data class SheetText(val top: Int, val left: Int, val text: String)

    private val titleNoise = setOf(
        "en cours", "en vérification", "en verification",
        "récompense", "compte", "début", "places restantes"
    )

    private fun collectSheetTexts(n: AccessibilityNodeInfo?, out: MutableList<SheetText>) {
        if (n == null) return
        val text = n.text?.toString()?.trim().orEmpty()
        if (text.isNotEmpty() && n.isVisibleToUser) {
            val b = Rect()
            n.getBoundsInScreen(b)
            if (b.width() > 0) out.add(SheetText(b.top, b.left, text))
        }
        for (i in 0 until n.childCount) collectSheetTexts(n.getChild(i), out)
    }

    private val taskTitleWords = listOf(
        "abonnement", "j'aime", "jaime", "commentaire", "partage", "partager",
        "vue", "vues", "regarder", "start", "like", "follow", "comment", "share",
        "view", "watch", "repost", "enregistrement", "sauvegarde", "story",
        "rejoindre", "join", "voter", "vote", "installer", "install"
    )

    private fun looksLikeTitle(raw: String): Boolean {
        val t = norm(raw)
        if (t.length < 5 || t.length > 45) return false
        if ('$' in t || ':' in t || t.startsWith("@")) return false
        if ("places" in t || "récompense" in t || "tâches" in t) return false
        if (t in titleNoise) return false
        return taskTitleWords.any { t.startsWith(it) } && (" sur " in t || t.startsWith("start"))
    }

    private fun sheetTitle(root: AccessibilityNodeInfo): String? {
        return try {
            val anchors = mutableListOf<AccessibilityNodeInfo>()
            collectExactLabels(root, setOf("récompense"), anchors)
            val anchor = anchors.firstOrNull() ?: return null
            val ab = Rect()
            anchor.getBoundsInScreen(ab)

            val texts = mutableListOf<SheetText>()
            collectSheetTexts(root, texts)

            val maxGap = resources.displayMetrics.heightPixels * 0.18f
            texts.filter { it.top < ab.top && ab.top - it.top <= maxGap && looksLikeTitle(it.text) }
                .maxByOrNull { it.top }?.text
        } catch (_: Exception) {
            null
        }
    }

    // ---------- Lecture, clics et gestes ----------

    private fun norm(s: String?): String =
        (s ?: "").lowercase().replace('\u2019', '\'').replace('\u2018', '\'')

    private fun findAll(n: AccessibilityNodeInfo?, text: String, out: MutableList<AccessibilityNodeInfo>) {
        if (n == null) return
        val target = norm(text)
        if (norm(n.text?.toString()).contains(target) ||
            norm(n.contentDescription?.toString()).contains(target)
        ) out.add(n)

        for (i in 0 until n.childCount) findAll(n.getChild(i), text, out)
    }

    private fun has(root: AccessibilityNodeInfo, text: String): Boolean =
        try {
            val nodes = mutableListOf<AccessibilityNodeInfo>()
            findAll(root, text, nodes)
            nodes.isNotEmpty()
        } catch (_: Exception) {
            false
        }

    private fun clickText(root: AccessibilityNodeInfo, text: String): Boolean {
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        try {
            findAll(root, text, nodes)
        } catch (_: Exception) {
            return false
        }

        for (node in nodes) {
            if (clickNode(node)) return true
        }
        return false
    }

    private fun clickNode(n: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = n
        while (cur != null) {
            try {
                if (cur.isClickable && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true
                }
            } catch (_: Exception) {}
            cur = try {
                cur.parent
            } catch (_: Exception) {
                null
            }
        }

        return try {
            val bounds = Rect()
            n.getBoundsInScreen(bounds)
            bounds.width() > 0 && bounds.height() > 0 &&
                tap(bounds.exactCenterX(), bounds.exactCenterY())
        } catch (_: Exception) {
            false
        }
    }

    private fun jitter(base: Long, pct: Int): Long {
        if (pct <= 0) return 0
        val delta = base * pct / 100
        return Random.nextLong(-delta, delta + 1)
    }

    private fun tap(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onDestroy() {
        running = false
        onInstagramTask = false
        hideBubble()
        handler.removeCallbacksAndMessages(null)
        instance = null
        super.onDestroy()
    }

    companion object {
        private const val IDLE_MS = 20 * 60_000L
        private const val FOLLOW_TIMEOUT_MS = 3 * 60_000L
        private const val FOLLOW_TIMEOUT_SHOT_MS = 6 * 60_000L
        private const val INSTAGRAM_PACKAGE = "com.instagram.android"
        private const val CAPTURE_CHANNEL_ID = "capture_needed"
        private const val CAPTURE_NOTIFICATION_ID = 4242
        private const val MAX_LOG_LINES = 4

        var instance: BotAccessibilityService? = null
            private set
    }
}
