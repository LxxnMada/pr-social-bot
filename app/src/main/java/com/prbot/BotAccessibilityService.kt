package com.prbot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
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
    private var sheetPkg = ""
    private var expectedHandle: String? = null
    private var followAttempted = false
    private var followConfirmed = false
    private var screenshotRequired = false
    private var screenshotPending = false
    private var screenshotSession = 0L
    

    private var lastReturnAttempt = 0L
    private var returnAttempts = 0

    private var lastRefresh = 0L
    private var refreshGap = 6000L
    private var lastClose = 0L

    private var retryCount = 0
    private var lastRetry = 0L
    private var cancelTries = 0
    private var lastCancel = 0L

    private var currentReward = 0.0
    private var verifiedSinceBreak = 0
    private var pausedUntil = 0L
    private var lastProgress = 0L

    private var lastNote = ""
    private var lastNoteAt = 0L
    private var lastDebug = 0L
    private var lastNextTaskClick = 0L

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
        BotState.load(this)
        config = BotConfigStore.load(this)
        showBubble()
    }

    private fun resetFollowState() {
       screenshotRequired = has(rootNode, "Ajoutez une capture")
       screenshotRequired = false
       screenshotPending = false
       screenshotSession++
        linkClicked = false
        sheetPkg = ""
        expectedHandle = null
        followAttempted = false
        followConfirmed = false
        lastReturnAttempt = 0L
        returnAttempts = 0
    }

    fun startBot() {
        if (running) return
        BotState.load(this)
        running = true
        cycleCount = 0
        resetFollowState()
        retryCount = 0
        cancelTries = 0
        verifiedSinceBreak = 0
        pausedUntil = 0L
        currentReward = 0.0
        lastProgress = System.currentTimeMillis()
        config = BotConfigStore.load(this)
        BotState.resetSession()
        BotState.status = "En cours"
        BotState.log("▶ Démarrage")
        loop()
    }

    fun stopBot(reason: String = "Arrêté") {
        if (running) BotState.log("■ $reason")
        running = false
        pausedUntil = 0L
        BotState.endTime = System.currentTimeMillis()
        BotState.status = reason
        handler.removeCallbacksAndMessages(null)
        handler.post(bubbleTick)
    }

    val isRunning: Boolean get() = running
    val pausedUntilMs: Long get() = pausedUntil

    private fun note(msg: String) {
        val now = System.currentTimeMillis()
        if (msg == lastNote && now - lastNoteAt < 8000) return
        lastNote = msg
        lastNoteAt = now
        BotState.log(msg)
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
            handler.post(bubbleTick)
        } catch (_: Exception) {
            bubble = null
        }
    }

    private fun refreshBubble() {
        val tv = bubble ?: return
        val bg = tv.background as? GradientDrawable
        val now = System.currentTimeMillis()

        when {
            running && pausedUntil > now -> {
                val seconds = ((pausedUntil - now) / 1000).toInt()
                tv.textSize = 13f
                tv.text = "⏸\n${seconds / 60}:" + String.format("%02d", seconds % 60)
                bg?.setColor(0xFF1976D2.toInt())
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

    // ---------- Boucle principale ----------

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

    
private fun tick() {
    val now = System.currentTimeMillis()

    if (pausedUntil > now) return
    if (pausedUntil > 0L) {
        pausedUntil = 0L
        lastProgress = now
        BotState.status = "En cours"
        note("▶ Reprise après la pause")
    }

    if (now - lastProgress > IDLE_MS) {
        stopWithAlert("Aucune nouvelle tâche depuis 20 min")
        return
    }

    val root = rootInActiveWindow ?: return
    val pkg = root.packageName?.toString().orEmpty()
    if (pkg.isEmpty() || pkg == packageName) return

    if (linkClicked && pkg == INSTAGRAM_PACKAGE && isActionBlocked(root)) {
        stopWithAlert("Instagram a affiché un blocage d'action")
        return
    }

    // Le premier Retour est lancé par handleInstagramProfile().
    // On continue jusqu'à trois, même après avoir quitté Instagram.
    if (linkClicked && followConfirmed) {
        if (returnAttempts < 3) {
            if (pkg == INSTAGRAM_PACKAGE || pkg == sheetPkg) {
                returnToPlatform()
            }
            return
        }

        // Laisse l'écran se stabiliser après le troisième Retour.
        if (now - lastReturnAttempt < 600L) return

        if (pkg == INSTAGRAM_PACKAGE) {
            stopWithAlert("Toujours dans Instagram après trois retours")
            return
        }
    }

    if (pkg == INSTAGRAM_PACKAGE) {
        if (linkClicked) handleInstagramProfile(root, now)
        return
    }

    if (linkClicked) {
        if (pkg == sheetPkg && followConfirmed && has(root, "Vérifier mon")) {
            // Vérifie que la feuille ouverte est toujours celle du profil suivi.
            if (findProfileLink(root)?.second != expectedHandle) {
                stopWithAlert("La tâche affichée ne correspond plus au profil suivi")
                return
            }

            if (clickText(root, "Vérifier mon")) recordVerification(now)
        }

        // Sans confirmation Instagram, aucun clic de vérification.
        return
    }

    val title = sheetTitle(root)
    if (title != null && !norm(title).contains("abonnement sur instagram")) {
        if (has(root, "Oui, annuler")) {
            if (now - lastCancel > 1500) {
                lastCancel = now
                note("Autre réseau ($title) : annulation confirmée")
                clickText(root, "Oui, annuler")
            }
        } else if (has(root, "Vérifier mon") && has(root, "Annuler la tâche")) {
            if (now - lastCancel > 1500) {
                lastCancel = now
                note("Autre réseau ($title) : annulation de la tâche")
                clickText(root, "Annuler la tâche")
            }
        } else {
            note("Autre réseau ($title) : fenêtre fermée")
            closeSheet(root)
        }
        return
    }

    if (has(root, "déjà pris cette tâche")) {
        note("Tâche déjà prise, ignorée")
        rememberHandle(root)
        closeSheet(root)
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
        }
        return
    }

    retryCount = 0

    if (has(root, "n'est plus active")) {
        rememberHandle(root)

        if (has(root, "n'est plus active") || cancelTries > 6) {
            cancelTries = 0
            closeSheet(root)
        } else if (has(root, "Oui, annuler")) {
            if (now - lastCancel > 1500) {
                lastCancel = now
                cancelTries++
                note("Annulation confirmée (Oui, annuler)")
                clickText(root, "Oui, annuler")
            }
        } else if (has(root, "Annuler la tâche")) {
            if (now - lastCancel > 1500) {
                lastCancel = now
                cancelTries++
                note("Tâche avec capture : Annuler la tâche")
                clickText(root, "Annuler la tâche")
            }
        } else {
            closeSheet(root)
        }
        return
    }

    cancelTries = 0

    if (!has(root, "Vérifier mon") &&
        (has(root, "Copiez le commentaire") ||
            has(root, "aimez-la") ||
            has(root, "collez le commentaire"))
    ) {
        closeSheet(root)
        return
    }

    // Tâche terminée : tente le bouton suivant.
    if (has(root, "places sont prises")) {
        note("Tâche complète, suivante")
        clickNextTask(root)
        return
    }

    if (has(root, "autre tâche en cours")) {
        note("Ouverture de l'autre tâche en cours")
        clickText(root, "Ouvrir l'autre tâche")
        return
    }

    if (has(root, "Vérifier mon") && has(root, "instagram.com")) {
        val link = findProfileLink(root)
        if (link == null) {
            stopWithAlert("Impossible d'identifier un seul profil dans le lien Instagram")
            return
        }

        val (linkNode, handle) = link
        val reward = findReward(root)

        if (clickNode(linkNode)) {
            resetFollowState()
            currentReward = reward
            expectedHandle = handle
            sheetPkg = pkg
            linkClicked = true
            lastProgress = now
            note("Lien du profil @$handle ouvert")
        }
        return
    }

    // Bouton suivant : même méthode de clic renforcée.
    if (has(root, "Tâche suivante")) {
        clickNextTask(root)
        return
    }

    if (has(root, "Commencer")) {
        note("Commencer cliqué")
        clickText(root, "Commencer")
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


    private fun recordVerification(now: Long) {
        resetFollowState()
        cycleCount++
        BotState.verified++
        BotState.earned += currentReward
        note("Vérification envoyée (récompense affichée : " +
            String.format("%.4f", currentReward) + " \$)")
        currentReward = 0.0
        verifiedSinceBreak++
        lastProgress = now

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
        return match.value to match.key
    }

    private val followLabels = setOf("suivre", "follow")
    private val followedLabels = setOf(
        "abonné(e)", "abonné", "abonnée", "following", "suivi(e)"
    )
    private val requestedLabels = setOf(
        "demandé", "demandé(e)", "demandée", "requested"
    )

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
        for (i in 0 until node.childCount) {
            collectExactLabels(node.getChild(i), labels, out)
        }
    }

    private fun findProfileAction(
        root: AccessibilityNodeInfo,
        handle: String
    ): Pair<AccessibilityNodeInfo, AccessibilityNodeInfo>? {
        val anchors = mutableListOf<AccessibilityNodeInfo>()
        collectExactLabels(root, setOf(handle, "@$handle"), anchors)

        for (anchor in anchors) {
            var parent = anchor.parent
            for (depth in 0 until 5) {
                val header = parent ?: break
                if (header == root) break

                val text = norm(rowText(header))
                val hasProfileStats = postsPattern.containsMatchIn(text) &&
                    followersPattern.containsMatchIn(text)
                val hasSuggestions = listOf(
                    "suggestions pour vous", "comptes suggérés",
                    "suggested for you", "suggested accounts", "discover people"
                ).any { it in text }

                if (hasSuggestions) break
                if (hasProfileStats) {
                    val actions = mutableListOf<AccessibilityNodeInfo>()
                    collectExactLabels(header, followStateLabels, actions)
                    if (actions.size > 1) break
                    val action = actions.singleOrNull()
                    if (action != null) return header to action
                }

                parent = header.parent
            }
        }
        return null
    }

    private fun clickProfileAction(
        node: AccessibilityNodeInfo,
        header: AccessibilityNodeInfo
    ): Boolean {
        var cur: AccessibilityNodeInfo? = node
        // Pas de geste par coordonnées pour le bouton Instagram.
        while (cur != null && cur != header) {
            if (cur.isVisibleToUser && cur.isEnabled && cur.isClickable) {
                return cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            cur = cur.parent
        }
        return false
    }

        private fun handleInstagramProfile(root: AccessibilityNodeInfo, now: Long) {
        val handle = expectedHandle ?: return
        val result = findProfileAction(root, handle)
        if (result == null) {
            note("En-tête de @$handle non reconnu ou bouton ambigu : aucun clic")
            return
        }
        val (header, action) = result

        when {
            matchesLabel(action, requestedLabels) -> {
                stopWithAlert("Demande envoyée à @$handle : abonnement non confirmé")
            }

            matchesLabel(action, followedLabels) -> {
                if (screenshotRequired && !followConfirmed) {
                    if (screenshotPending) return

                    screenshotPending = true
                    val session = screenshotSession

                    captureInstagramWindow(root.windowId) { saved ->
                        // Ignore le résultat si le bot a été arrêté ou redémarré.
                        if (!running || session != screenshotSession) {
                            return@captureInstagramWindow
                        }

                        screenshotPending = false
                        if (!saved) {
                            stopWithAlert("Capture impossible : fais-la manuellement")
                            return@captureInstagramWindow
                        }

                        followConfirmed = true
                        lastProgress = System.currentTimeMillis()
                        // La tâche demande une pièce jointe : ne pas la vérifier sans image.
                        stopWithAlert("Capture enregistrée. Reviens sur PR.Social et joins-la.")
                    }
                    return
                }

                if (!followConfirmed) {
                    followConfirmed = true
                    lastProgress = now
                    note("Abonnement à @$handle détecté, retour sur PR.Social")
                }
            }
        }
    }

    private fun captureInstagramWindow(windowId: Int, done: (Boolean) -> Unit) {
        if (Build.VERSION.SDK_INT < 30) {
            done(false)
            return
        }

    val overlay = bubble
    val previousVisibility = overlay?.visibility
    val session = screenshotSession

    fun isStillOnProfileWindow(): Boolean {
        val active = rootInActiveWindow ?: return false
        return running && session == screenshotSession &&
            active.windowId == windowId &&
            active.packageName?.toString() == INSTAGRAM_PACKAGE
    }

    fun finish(saved: Boolean) {
        if (previousVisibility != null) overlay?.visibility = previousVisibility
        done(saved)
    }

    if (!isStillOnProfileWindow()) {
        done(false)
        return
    }

    overlay?.visibility = android.view.View.INVISIBLE

    // Laisse Android redessiner l'écran sans la bulle.
    // Ce délai ne dépend pas du Handler que stopBot() vide.
    Handler(Looper.getMainLooper()).postDelayed({
        if (!isStillOnProfileWindow()) {
            finish(false)
            return@postDelayed
        }

        try {
            takeScreenshot(
                android.view.Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                        val buffer = result.hardwareBuffer
                        val saved = try {
                            if (!isStillOnProfileWindow()) {
                                false
                            } else {
                                val hardwareBitmap = android.graphics.Bitmap.wrapHardwareBuffer(
                                    buffer, result.colorSpace
                                )
                                if (hardwareBitmap == null) {
                                    false
                                } else {
                                    try {
                                        val bitmap = hardwareBitmap.copy(
                                            android.graphics.Bitmap.Config.ARGB_8888, false
                                        )
                                        if (bitmap == null) false
                                        else try {
                                            saveScreenshotToGallery(bitmap)
                                        } finally {
                                            bitmap.recycle()
                                        }
                                    } finally {
                                        hardwareBitmap.recycle()
                                    }
                                }
                            }
                        } catch (_: Exception) {
                            false
                        } finally {
                            buffer.close()
                        }
                        finish(saved)
                    }

                    override fun onFailure(errorCode: Int) {
                        note("Capture Android indisponible : $errorCode")
                        finish(false)
                    }
                }
            )
        } catch (_: Exception) {
            finish(false)
        }
    }, 350L)
}

private fun saveScreenshotToGallery(bitmap: android.graphics.Bitmap): Boolean {
    val values = android.content.ContentValues().apply {
        put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME,
            "PR-capture-${System.currentTimeMillis()}.png")
        put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "image/png")
        put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/PR Bot")
        put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
    }

    val uri = contentResolver.insert(
        android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values
    ) ?: return false

    var saved = false
    try {
        val written = contentResolver.openOutputStream(uri)?.use { output ->
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output)
        } == true

        if (written) {
            val ready = android.content.ContentValues().apply {
                put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0)
            }
            saved = contentResolver.update(uri, ready, null, null) > 0
        }
        return saved
    } finally {
        if (!saved) contentResolver.delete(uri, null, null)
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

        if (returnAttempts >= 4) {
            stopWithAlert("Abonnement détecté, mais retour sur PR.Social impossible")
            return
        }

        lastReturnAttempt = now
        returnAttempts++

        if (returnAttempts < 4) {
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
            out.add(bounds.top to value)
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
            if (BotState.isSkipped(text)) continue
            if (clickNode(node)) return true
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
    }

    // ---------- Fenêtres et titres ----------

    private fun collectHandles(n: AccessibilityNodeInfo?, out: MutableList<Pair<Int, String>>) {
        if (n == null) return
        val text = n.text?.toString()?.trim().orEmpty()
        if (text.startsWith("@") && text.length > 1 && !text.contains(' ')) {
            val bounds = Rect()
            n.getBoundsInScreen(bounds)
            if (bounds.width() > 0) out.add(bounds.top to text)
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
    }

    private val titleRegex =
        Regex("^(abonnement|j'aime|commentaire|vue|vues|partage|like|follow)\\w* sur .+")

    private fun collectTitles(n: AccessibilityNodeInfo?, out: MutableList<Pair<Int, String>>) {
        if (n == null) return
        val text = n.text?.toString()?.trim().orEmpty()
        if (text.isNotEmpty() && titleRegex.matches(norm(text))) {
            val bounds = Rect()
            n.getBoundsInScreen(bounds)
            out.add(bounds.top to text)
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

    private fun debug(msg: String) {
        val now = System.currentTimeMillis()
        if (now - lastDebug < 3000) return
        lastDebug = now
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }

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
private fun clickNextTask(root: AccessibilityNodeInfo): Boolean {
    val now = System.currentTimeMillis()

    // Évite de multiplier les clics trop rapidement.
    if (now - lastNextTaskClick < 1500L) return false

    val nodes = mutableListOf<AccessibilityNodeInfo>()

    try {
        findAll(root, "Tâche suivante", nodes)
    } catch (_: Exception) {
        return false
    }

    val node = nodes.firstOrNull {
        it.isVisibleToUser && it.isEnabled
    } ?: run {
        note("Bouton Tâche suivante introuvable")
        return false
    }

    lastNextTaskClick = now

    var current: AccessibilityNodeInfo? = node
    var fallbackBounds: Rect? = null
    var depth = 0

    // Recherche le parent cliquable le plus proche.
    while (current != null && depth < 8) {
        if (current.isVisibleToUser && current.isEnabled) {
            val bounds = Rect()
            current.getBoundsInScreen(bounds)

            if (bounds.width() > 0 && bounds.height() > 0) {
                if (current.isClickable) {
                    if (fallbackBounds == null) {
                        fallbackBounds = Rect(bounds)
                    }

                    if (current.performAction(
                            AccessibilityNodeInfo.ACTION_CLICK
                        )
                    ) {
                        note("Tâche suivante : clic envoyé")
                        return true
                    }
                }
            }
        }

        current = current.parent
        depth++
    }

    // Si ACTION_CLICK échoue, tente un clic tactile.
    val bounds = fallbackBounds ?: Rect().also {
        node.getBoundsInScreen(it)
    }

    if (bounds.width() > 0 && bounds.height() > 0) {
        if (tap(bounds.exactCenterX(), bounds.exactCenterY())) {
            note("Tâche suivante : clic tactile envoyé")
            return true
        }
    }

    note("Échec du clic sur Tâche suivante")
    return false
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
            if (cur.isClickable && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            cur = cur.parent
        }

        val bounds = Rect()
        n.getBoundsInScreen(bounds)
        return bounds.width() > 0 && bounds.height() > 0 &&
            tap(bounds.exactCenterX(), bounds.exactCenterY())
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
    }

    override fun onDestroy() {
        running = false
        hideBubble()
        handler.removeCallbacksAndMessages(null)
        instance = null
        super.onDestroy()
    }

    companion object {
        private const val IDLE_MS = 20 * 60_000L
        private const val INSTAGRAM_PACKAGE = "com.instagram.android"

        var instance: BotAccessibilityService? = null
            private set
    }
}
