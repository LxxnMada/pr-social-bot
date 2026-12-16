package com.prbot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.graphics.Color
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

    // Tâche en cours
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

    // Phase post-soumission
    private var postSubmitActive = false
    private var nextTaskClicked = false
    private var lastNextTaskClick = 0L
    private var submittedAt = 0L
    private var postSubmitBackTries = 0
    private var lastPostSubmitBack = 0L
    private var postSubmitArmed = false
    private var lastPostSubmitPendingAt = 0L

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

    // === Tâche suivante (anti-boucle) ===
    private var nextTries = 0
    private var lastNextClick = 0L

    // === Follow retry renforcé ===
    private var lastFollowClick = 0L
    private var followClickTries = 0
    private var lastFollowTapFallback = 0L
    private var followDetectedAt = 0L

    // === Onglet Instagram (logo) ===
    private var lastInstagramTabClick = 0L
    private var instagramTabTries = 0
    private var lastInstagramTabIdentity = ""
    private var onInstagramTab = false

    // === Watchdog crash / inactivité ===
    private var lastActionAt = 0L
    private var lastWatchdogAlert = 0L
    private var watchdogStartedAt = 0L
    private var watchdogStuckSince = 0L
    private var watchdogAlerted = false
    private var crashAlerted = false
    private var lastTickAt = 0L

    // Anti-boucle sur ouverture de tâche
    private var lastStartClick = 0L
    private var startClickTries = 0
    private var sameSheetOpenCount = 0
    private var lastSheetOpenAt = 0L
    private var lastStartSheetIdentity: String = ""

    // Anti-boucle "Trouver des tâches similaires"
    private var lastSimilarClick = 0L
    private var similarClickTries = 0
    private var lastSimilarAt = 0L
    private var lastSimilarReset = 0L

    private var currentReward = 0.0
    private var verifiedSinceBreak = 0
    private var pausedUntil = 0L
    private var lastProgress = 0L

    // ==== Limite horaire (pause plateforme) ====
    private var hourlyPausedUntil = 0L
    private var lastHourlyParse = 0L
    private var lastHourlyNote = 0L
    private var lastHourlyDetected: Long = 0L

    private var lastNote = ""
    private var lastNoteAt = 0L
    private var lastDebug = 0L

    private var wm: WindowManager? = null
    private var bubble: TextView? = null
    private val bubbleTick = object : Runnable {
        override fun run() {
            refreshBubble()
            // ✅ On se re-post uniquement si le service est encore vivant
            if (bubble != null) handler.postDelayed(this, 300)
        }
    }

    // Flag pour éviter les callbacks en double
    private var loopScheduled = false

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
        lastFollowTapFallback = 0L
        followDetectedAt = 0L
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

    private fun resetInstagramTabGuard() {
        lastInstagramTabClick = 0L
        instagramTabTries = 0
        lastInstagramTabIdentity = ""
        onInstagramTab = false
    }

    private fun resetWatchdog() {
        lastActionAt = System.currentTimeMillis()
        watchdogStuckSince = 0L
        watchdogAlerted = false
        crashAlerted = false
        lastTickAt = System.currentTimeMillis()
    }

    fun startBot() {
        if (running) return
        BotState.load(this)
        running = true
        loopScheduled = false
        cycleCount = 0
        resetFollowState()
        resetPostSubmit()
        resetStartGuard()
        resetSimilarGuard()
        resetInstagramTabGuard()
        resetWatchdog()
        abandoning = false
        retryCount = 0
        cancelTries = 0
        nextTries = 0
        lastNextClick = 0L
        verifiedSinceBreak = 0
        pausedUntil = 0L
        hourlyPausedUntil = 0L
        currentReward = 0.0
        lastProgress = System.currentTimeMillis()
        watchdogStartedAt = lastProgress
        config = BotConfigStore.load(this)
        BotState.resetSession()
        BotState.status = "En cours"
        BotState.log("▶ Démarrage")

        // ✅ On purge les callbacks de la boucle (pas la bulle : elle se re-post)
        handler.removeCallbacksAndMessages(null)
        // On relance proprement bulle + boucle
        if (bubble != null) handler.post(bubbleTick)
        scheduleLoop(200L)
    }

    fun stopBot(reason: String = "Arrêté") {
        if (running) BotState.log("■ $reason")
        running = false
        loopScheduled = false
        onInstagramTask = false
        pausedUntil = 0L
        hourlyPausedUntil = 0L
        BotState.endTime = System.currentTimeMillis()
        BotState.status = reason

        // ✅ On purge tout (boucle + bulle), puis on relance la bulle
        handler.removeCallbacksAndMessages(null)
        if (bubble != null) handler.post(bubbleTick)
    }

    val isRunning: Boolean get() = running

    val pausedUntilMs: Long get() = maxOf(pausedUntil, hourlyPausedUntil)

    // ---------- Journal et alertes ----------

    private fun note(msg: String) {
        val now = System.currentTimeMillis()
        if (msg == lastNote && now - lastNoteAt < 3000) return
        lastNote = msg
        lastNoteAt = now
        BotState.log(msg)
    }

    private fun markAction() {
        lastActionAt = System.currentTimeMillis()
        watchdogStuckSince = 0L
        watchdogAlerted = false
        crashAlerted = false
    }

    @Suppress("DEPRECATION")
    private fun vibrate(pattern: LongArray) {
        try {
            val v = getSystemService(VIBRATOR_SERVICE) as Vibrator
            if (Build.VERSION.SDK_INT >= 26) {
                v.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } else {
                v.vibrate(pattern, -1)
            }
        } catch (_: Exception) {}
    }

    @Suppress("DEPRECATION")
    private fun alert(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        if (config?.vibrate != true) return
        vibrate(longArrayOf(0, 300, 150, 300, 150, 600))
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

    // ---------- Notification générique ----------

    private fun createBotChannel(mgr: NotificationManager) {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(
                BOT_CHANNEL_ID,
                "Bot PR.Social",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Alertes du bot (crash, inactivité, capture)"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 500, 200, 500, 200, 800)
            }
            mgr.createNotificationChannel(channel)
        }
    }

    private fun postBotNotification(id: Int, title: String, text: String) {
        try {
            val mgr = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            createBotChannel(mgr)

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
                Notification.Builder(this, BOT_CHANNEL_ID)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(this)
            }

            val notif = builder
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setPriority(Notification.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build()

            mgr.notify(id, notif)
        } catch (_: Exception) {}
    }

    // ---------- Notification « capture requise » ----------

    private fun notifyCaptureNeeded(handle: String) {
        vibrate(longArrayOf(0, 400, 200, 400, 200, 400, 200, 400))
        Toast.makeText(this, "📸 Capture requise pour @$handle", Toast.LENGTH_LONG).show()
        postBotNotification(
            CAPTURE_NOTIFICATION_ID,
            "📸 Capture requise",
            "Prends la capture d'écran du profil @$handle puis reviens"
        )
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
            textSize = 22f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            includeFontPadding = false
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

        var startX = 0
        var startY = 0
        var downX = 0f
        var downY = 0f
        var moved = false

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
            handler.removeCallbacks(bubbleTick)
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

        tv.visibility = if (running && onInstagramTask && pauseEnd <= now)
            View.INVISIBLE else View.VISIBLE

        when {
            running && pauseEnd > now -> {
                val seconds = ((pauseEnd - now + 999) / 1000).toInt().coerceAtLeast(0)
                tv.textSize = 13f
                if (seconds >= 3600) {
                    tv.text = "⏸\n" + String.format("%d:%02d:%02d",
                        seconds / 3600, (seconds % 3600) / 60, seconds % 60)
                } else {
                    tv.text = "⏸\n" + String.format("%d:%02d",
                        seconds / 60, seconds % 60)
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
            try {
                wm?.removeView(view)
            } catch (_: Exception) {}
        }
        bubble = null
    }

    // ============================================================
    // LIMITE HORAIRE — détection + lecture du minuteur
    // ============================================================

    private fun detectHourlyLimitRemaining(root: AccessibilityNodeInfo, now: Long): Long {
        val hasHeader = has(root, "une pause pour protéger") ||
            has(root, "limite horaire atteinte") ||
            (has(root, "limite horaire") && has(root, "réessayer"))
        lastHourlyDetected = if (hasHeader) now else 0L
        if (!hasHeader) return 0L

        if (now - lastHourlyParse < 700L) {
            return (hourlyPausedUntil - now).coerceAtLeast(0L)
        }
        lastHourlyParse = now

        val texts = mutableListOf<String>()
        collectAllTexts(root, texts)
        val joined = texts.joinToString(" \n ")

        var remaining = parseHms(joined) ?: 0L
        if (remaining <= 0L) remaining = parseHumanDuration(joined)
        if (remaining <= 0L && has(root, "réessayer")) remaining = 60_000L

        return if (remaining > 0L) {
            val end = now + remaining + 3_000L
            if (end > hourlyPausedUntil) {
                hourlyPausedUntil = end
                // ✅ FIX critique : la pause horaire rafraîchit lastProgress
                lastProgress = now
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

    // ============================================================
    // WATCHDOG — crash / inactivité
    // ============================================================

    private fun runWatchdog(now: Long) {
        if (!running) return
        val pauseEnd = maxOf(pausedUntil, hourlyPausedUntil)
        if (pauseEnd > now) {
            lastActionAt = now
            watchdogStuckSince = 0L
            watchdogAlerted = false
            return
        }

        if (lastActionAt == 0L) lastActionAt = now

        if (now - lastActionAt > STUCK_MS) {
            if (watchdogStuckSince == 0L) watchdogStuckSince = now

            if (now - watchdogStuckSince > CRASH_MS && !crashAlerted) {
                crashAlerted = true
                watchdogAlerted = true
                vibrate(longArrayOf(0, 800, 300, 800, 300, 800, 300, 800))
                note("🚨 Bot bloqué depuis ${(now - watchdogStuckSince) / 1000}s")
                postBotNotification(
                    CRASH_NOTIFICATION_ID,
                    "🚨 Bot bloqué",
                    "Le bot ne fait rien depuis ${((now - watchdogStuckSince) / 1000).toInt()}s. " +
                        "Il est peut-être crashé ou bloqué."
                )
            } else if (!watchdogAlerted) {
                watchdogAlerted = true
                vibrate(longArrayOf(0, 400, 200, 400))
                note("⚠ Bot inactif depuis ${(now - lastActionAt) / 1000}s")
                postBotNotification(
                    STUCK_NOTIFICATION_ID,
                    "⚠ Bot inactif",
                    "Aucune action depuis ${((now - lastActionAt) / 1000).toInt()}s."
                )
            }
        } else {
            watchdogStuckSince = 0L
        }
    }

    // ---------- Boucle principale (corrigée) ----------

    private fun scheduleLoop(delayMs: Long) {
        if (!running) return
        if (loopScheduled) return
        loopScheduled = true
        handler.postDelayed({
            loopScheduled = false
            if (running) loop()
        }, delayMs.coerceAtLeast(50L))
    }

    private fun loop() {
        if (!running) return
        config = BotConfigStore.load(this)
        val cfg = config
        val base = (cfg?.pauseBetweenTasksMs ?: 800L).coerceIn(400L, 3000L)

        val now = System.currentTimeMillis()
        lastTickAt = now
        runWatchdog(now)

        try {
            tick()
        } catch (e: Exception) {
            note("💥 Erreur bot : ${e.message}")
            if (!crashAlerted) {
                crashAlerted = true
                vibrate(longArrayOf(0, 800, 300, 800, 300, 800))
                postBotNotification(
                    CRASH_NOTIFICATION_ID,
                    "💥 Le bot a planté",
                    "Erreur : ${e.message ?: "inconnue"}"
                )
            }
        }

        // ✅ TOUJOURS reprogrammer si encore en cours (même si tick() a planté)
        if (running) {
            val delay = try {
                if (linkClicked) 350L else base + jitter(base, cfg?.jitterPercent ?: 10)
            } catch (_: Exception) {
                base
            }
            scheduleLoop(delay)
        }
    }

    private fun tick() {
        val now = System.currentTimeMillis()

        // ✅ Pendant une pause, on rafraîchit lastProgress (sinon IDLE au réveil)
        val pauseEnd = maxOf(pausedUntil, hourlyPausedUntil)
        if (pauseEnd > now) {
            lastProgress = now
            return
        }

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

        // ✅ Sécurité : au lieu de tuer le bot, on rafraîchit la liste
        if (now - lastProgress > IDLE_MS) {
            note("⏱ Aucune nouvelle tâche depuis 20 min : nouvelle tentative")
            lastProgress = now
        }

        val root = rootInActiveWindow ?: return
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg.isEmpty() || pkg == packageName) return

        // ==== PRIORITÉ : limite horaire ====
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
            markAction()
            if (pkg == INSTAGRAM_PACKAGE) performGlobalAction(GLOBAL_ACTION_BACK)
            return
        }

        // ============================================================
        // PHASE POST-SOUMISSION
        // ============================================================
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
                        markAction()
                    }
                    return
                }

                if (pendingToast) {
                    lastPostSubmitPendingAt = now
                    return
                }

                if (lastPostSubmitPendingAt == 0L) lastPostSubmitPendingAt = submittedAt
                if (now - lastPostSubmitPendingAt > 5000L) {
                    note("Bouton « Tâche suivante » introuvable : on continue")
                    nextTaskClicked = true
                    postSubmitArmed = false
                }
                return
            }

            // TÂCHE SANS CAPTURE
            if (!screenshotRequired) {
                resetPostSubmit()
                resetFollowState()
                BotState.status = "En cours"
                note("Retour à la liste des tâches")
                markAction()
                return
            }

            // TÂCHE AVEC CAPTURE : 3 BACK
            if (pkg == sheetPkg) {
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
                        return
                    }
                }

                if (postSubmitBackTries >= 3) {
                    resetPostSubmit()
                    resetFollowState()
                    BotState.status = "En cours"
                    note("Retour à la liste des tâches")
                    markAction()
                    return
                }
                if (now - lastPostSubmitBack < 900L) return
                lastPostSubmitBack = now
                postSubmitBackTries++
                performGlobalAction(GLOBAL_ACTION_BACK)
                note("Retour post-capture ($postSubmitBackTries/3)")
                markAction()
                return
            }
            return
        }

        // ============================================================
        // Bouton « Envoyer pour vérification »
        // ============================================================
        if (linkClicked && pkg == sheetPkg && has(root, "Envoyer pour vérification")) {
            if (followConfirmed) submitScreenshotTask(root, now)
            return
        }

        if (pkg == INSTAGRAM_PACKAGE) {
            if (linkClicked) {
                if (screenshotRequired) {
                    handleInstagramProfile(root, now)
                } else if (followConfirmed) {
                    returnToPlatform()
                } else {
                    handleInstagramProfile(root, now)
                }
            }
            return
        }

        // Sur PR.Social (ou sélecteur)
        if (linkClicked) {
            if (pkg == sheetPkg) {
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
                    if (clickText(root, "Vérifier mon")) {
                        recordVerification(now)
                        markAction()
                    }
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
                    markAction()
                }
            } else if (has(root, "Annuler la tâche")) {
                if (now - lastCancel > 1500) {
                    lastCancel = now
                    clickText(root, "Annuler la tâche")
                    markAction()
                }
            } else {
                abandoning = false
            }
            return
        }

        // Titre : uniquement Abonnement sur Instagram
        val title = sheetTitle(root)
        if (title != null && !norm(title).contains("abonnement sur instagram")) {
            if (has(root, "Oui, annuler")) {
                if (now - lastCancel > 1500) {
                    lastCancel = now
                    note("Autre réseau ($title) : annulation confirmée")
                    clickText(root, "Oui, annuler")
                    markAction()
                }
            } else if ((has(root, "Vérifier mon") || has(root, "Ajouter une capture")) &&
                has(root, "Annuler la tâche")
            ) {
                if (now - lastCancel > 1500) {
                    lastCancel = now
                    note("Autre réseau ($title) : annulation de la tâche")
                    clickText(root, "Annuler la tâche")
                    markAction()
                }
            } else {
                if (now - lastClose > 1500) {
                    note("Autre réseau ($title) : fenêtre fermée")
                    closeSheet(root)
                    lastCancel = now
                    markAction()
                }
            }
            return
        }

        if (has(root, "déjà pris cette tâche")) {
            note("Tâche déjà prise, ignorée")
            rememberHandle(root)
            closeSheet(root)
            markAction()
            return
        }

        if (has(root, "Impossible de commencer")) {
            if (now - lastRetry > 2500) {
                lastRetry = now
                retryCount++
                if (retryCount > 3) {
                    note("Échec de démarrage répété, tâche abandonnée")
                    rememberHandle(root)
                    retryCount = 0
                    closeSheet(root)
                } else {
                    note("Réessayer (essai $retryCount)")
                    clickText(root, "Réessayer")
                }
                markAction()
            }
            return
        }
        retryCount = 0

        if (has(root, "n'est plus active")) {
            rememberHandle(root)
            closeSheet(root)
            markAction()
            return
        }

        if (!has(root, "Vérifier mon") && !has(root, "Ajouter une capture") &&
            (has(root, "Copiez le commentaire") ||
                has(root, "aimez-la") ||
                has(root, "collez le commentaire"))
        ) {
            closeSheet(root)
            markAction()
            return
        }

        // ============================================================
        // "Trouver des tâches similaires"
        // ============================================================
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
            markAction()
            return
        }

        // Feuille « En cours » : ouverture du lien du profil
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
                markAction()
                if (needsShot) {
                    note("Profil @$handle ouvert : le bot va suivre, prends ta capture puis reviens")
                } else {
                    note("Profil @$handle ouvert : le bot va suivre")
                }
            }
            return
        }

        // Bouton « Commencer » avec anti-boucle
        if (has(root, "Commencer")) {
            handleStartButton(root, now)
            return
        }

        if (has(root, "Tâche en cours") && has(root, "Continuer")) {
            note("Reprise de la tâche en cours")
            clickText(root, "Continuer")
            markAction()
            return
        }

        // === bouton "Trouver des tâches" sur l'onglet Instagram ===
        if (pkg == INSTAGRAM_PACKAGE && (has(root, "Trouver des tâches") ||
                has(root, "tâches disponibles") ||
                has(root, "Tâches"))
        ) {
            handleInstagramFindTasks(root, now)
            return
        }

        // === onglet Instagram (logo) dans la barre de navigation ===
        if (has(root, "Instagram") && onList(root)) {
            handleInstagramTab(root, now)
            return
        }

        if (openNextSubscription(root)) {
            lastProgress = now
            note("Tâche d'abonnement ouverte")
            markAction()
            return
        }

        if (onList(root)) refreshList()
    }

    // ============================================================
    // === Gestion de l'onglet Instagram (logo) ===
    // ============================================================

    private fun handleInstagramTab(root: AccessibilityNodeInfo, now: Long) {
        val identity = "tab_ig"
        if (identity != lastInstagramTabIdentity) {
            lastInstagramTabIdentity = identity
            instagramTabTries = 0
        }

        if (now - lastInstagramTabClick < 2000L) return

        if (instagramTabTries >= 3) {
            if (onInstagramTab) return
            instagramTabTries = 0
            return
        }

        val candidates = mutableListOf<AccessibilityNodeInfo>()
        findAll(root, "Instagram", candidates)

        val display = resources.displayMetrics
        val bottomThreshold = display.heightPixels * 0.82f

        for (node in candidates) {
            if (!node.isVisibleToUser) continue
            val r = Rect()
            node.getBoundsInScreen(r)
            if (r.top < bottomThreshold) continue

            if (onList(root)) {
                lastInstagramTabClick = now
                instagramTabTries++
                if (clickNode(node)) {
                    onInstagramTab = true
                    markAction()
                    note("Onglet Instagram cliqué (essai $instagramTabTries)")
                    return
                }
            }
        }
    }

    private fun handleInstagramFindTasks(root: AccessibilityNodeInfo, now: Long) {
        if (now - lastInstagramTabClick < 2500L) return
        lastInstagramTabClick = now

        val labels = listOf(
            "Trouver des tâches",
            "Trouver des taches",
            "tâches disponibles",
            "Découvrir des tâches"
        )

        for (label in labels) {
            if (has(root, label)) {
                if (clickText(root, label) || tapText(root, label)) {
                    onInstagramTab = false
                    instagramTabTries = 0
                    markAction()
                    note("« $label » cliqué depuis l'onglet Instagram")
                    return
                }
            }
        }
    }

    // ---------- Anti-boucle « Trouver des tâches similaires » ----------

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
            note("« Tâches similaires » inopérant : fermeture de la fenêtre")
            rememberHandle(root)
            closeSheet(root)
            resetSimilarGuard()
            markAction()
            return
        }

        note("Clic sur « Trouver des tâches similaires » (essai $similarClickTries)")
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
        markAction()
    }

    // ---------- Anti-boucle sur « Commencer » ----------

    private fun sheetIdentity(root: AccessibilityNodeInfo): String {
        val title = sheetTitle(root) ?: ""
        val handle = findProfileLink(root)?.second ?: ""
        return "$title|$handle"
    }

    private fun handleStartButton(root: AccessibilityNodeInfo, now: Long) {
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
            if (clickText(root, "Commencer")) { markAction(); return }
            if (tapText(root, "Commencer")) { markAction(); return }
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
                markAction()
                return
            }
        }

        if (sameSheetOpenCount >= 3 || startClickTries >= 6) {
            note("Commencer inopérant : fermeture de la sheet pour retenter")
            rememberHandle(root)
            closeSheet(root)
            resetStartGuard()
            markAction()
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
            BotState.log("⏸ Pause de sécurité : $minutes min")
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
                    markAction()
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
        markAction()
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
                    markAction()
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
        markAction()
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
        markAction()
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

    private val postsPattern = Regex("""\b(?:publications?|posts?)\b""")
    private val followersPattern = Regex("""\b(?:abonnés|abonnées|followers)\b""")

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

    private fun findProfileAction(root: AccessibilityNodeInfo, handle: String): AccessibilityNodeInfo? {
        val anchors = mutableListOf<AccessibilityNodeInfo>()
        collectExactLabels(root, setOf(handle, "@$handle"), anchors)

        for (anchor in anchors) {
            var parent = anchor.parent
            for (depth in 0 until 5) {
                val header = parent ?: break
                if (header == root) break

                val text = norm(rowText(header))
                val hasStats = postsPattern.containsMatchIn(text) &&
                    followersPattern.containsMatchIn(text)
                val hasSuggestions = listOf(
                    "suggestions pour vous", "comptes suggérés",
                    "suggested for you", "suggested accounts", "discover people"
                ).any { it in text }

                if (hasSuggestions) break
                if (hasStats) {
                    val actions = mutableListOf<AccessibilityNodeInfo>()
                    collectExactLabels(header, followStateLabels, actions)
                    if (actions.size > 1) break
                    val action = actions.singleOrNull()
                    if (action != null) return action
                }
                parent = header.parent
            }
        }
        return null
    }

    private fun handleInstagramProfile(root: AccessibilityNodeInfo, now: Long) {
        val handle = expectedHandle ?: return
        val action = findProfileAction(root, handle)
        if (action == null) return

        if (followDetectedAt == 0L) followDetectedAt = now

        when {
            matchesLabel(action, requestedLabels) ->
                stopWithAlert("Demande envoyée à @$handle : abonnement non confirmé")

            matchesLabel(action, followLabels) -> {
                if (now - lastFollowClick < 1500L) return
                lastFollowClick = now
                followClickTries++
                if (followClickTries > 6) {
                    note("Bouton Suivre cliqué plusieurs fois, attente de confirmation")
                    return
                }

                note("Clic sur « Suivre » pour @$handle (essai $followClickTries)")

                var clicked = false
                when (followClickTries % 3) {
                    1 -> clicked = clickNode(action)
                    2 -> {
                        val r = Rect()
                        action.getBoundsInScreen(r)
                        if (r.width() > 0 && r.height() > 0) {
                            clicked = tap(r.exactCenterX(), r.exactCenterY())
                        }
                    }
                    else -> {
                        val parent = action.parent
                        val target = parent ?: action
                        val r = Rect()
                        target.getBoundsInScreen(r)
                        if (r.width() > 0 && r.height() > 0) {
                            clicked = tap(r.exactCenterX(), r.exactCenterY())
                        }
                    }
                }

                if (clicked) {
                    markAction()
                } else {
                    if (now - lastFollowTapFallback > 800L) {
                        lastFollowTapFallback = now
                        val r = Rect()
                        action.getBoundsInScreen(r)
                        if (r.width() > 0 && r.height() > 0) {
                            tap(r.exactCenterX(), r.exactCenterY())
                            markAction()
                        }
                    }
                }
            }

            matchesLabel(action, followedLabels) -> {
                if (!followConfirmed) {
                    followConfirmed = true
                    lastProgress = now
                    markAction()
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
        markAction()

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
        has(root, "mieux payées") ||
            has(root, "tâches sur") ||
            has(root, "tâches ·") ||
            has(root, "tâches disponibles") ||
            has(root, "aucune tâche") ||
            has(root, "trouver des tâches") ||
            (has(root, "abonnement sur instagram") && !has(root, "récompense"))

    private fun openNextSubscription(root: AccessibilityNodeInfo): Boolean {
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        try {
            findAll(root, "Abonnement sur Instagram", nodes)
        } catch (_: Exception) {
            return false
        }

        for (node in nodes) {
            val text = norm(rowText(rowOf(node)))
            if (BotState.isSkipped(text)) continue
            if (clickNode(node)) {
                startClickTries = 0
                sameSheetOpenCount = 0
                lastStartSheetIdentity = ""
                resetSimilarGuard()
                markAction()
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
        dispatchGesture(gesture, null, null)
        markAction()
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

    private fun closeSheet(root: AccessibilityNodeInfo) {
        val now = System.currentTimeMillis()
        if (now - lastClose < 1500) return
        val anchors = mutableListOf<AccessibilityNodeInfo>()
        findAll(root, "récompense", anchors)
        val anchor = anchors.firstOrNull() ?: return

        lastClose = now
        val bounds = Rect()
        anchor.getBoundsInScreen(bounds)
        val width = resources.displayMetrics.widthPixels
        tap(width * 0.905f, bounds.exactCenterY() - 155f * (width / 1080f))
        markAction()
    }

    // Tout titre « <action> sur <réseau> » (Regarder sur Telegram, etc.)
    private val titleRegex = Regex("^[^@]{2,30} sur [^@]{2,30}$")

    private fun collectTitles(n: AccessibilityNodeInfo?, out: MutableList<Pair<Int, String>>) {
        if (n == null) return
        val text = n.text?.toString()?.trim().orEmpty()
        if (text.isNotEmpty() && titleRegex.matches(norm(text))) {
            val bounds = Rect()
            n.getBoundsInScreen(bounds)
            out.add(Pair(bounds.top, text))
        }
        for (i in 0 until n.childCount) collectTitles(n.getChild(i), out)
    }

    private fun sheetTitle(root: AccessibilityNodeInfo): String? {
        return try {
            val anchors = mutableListOf<AccessibilityNodeInfo>()
            findAll(root, "récompense", anchors)
            val anchor = anchors.firstOrNull() ?: return null
            val bounds = Rect()
            anchor.getBoundsInScreen(bounds)
            val titles = mutableListOf<Pair<Int, String>>()
            collectTitles(root, titles)
            titles.filter { it.first < bounds.top }.maxByOrNull { it.first }?.second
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
            } catch (_: Exception) {
            }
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

    override fun onInterrupt() {
        running = false
        loopScheduled = false
        onInstagramTask = false
        handler.removeCallbacksAndMessages(null)
        if (bubble != null) handler.post(bubbleTick)
    }

    override fun onDestroy() {
        running = false
        loopScheduled = false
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
        private const val BOT_CHANNEL_ID = "bot_alerts"
        private const val CAPTURE_NOTIFICATION_ID = 4242
        private const val STUCK_NOTIFICATION_ID = 4243
        private const val CRASH_NOTIFICATION_ID = 4244

        private const val STUCK_MS = 45_000L
        private const val CRASH_MS = 90_000L

        var instance: BotAccessibilityService? = null
            private set
    }
}