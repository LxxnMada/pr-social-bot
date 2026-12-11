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

    // État du cycle
    private var linkClicked = false
    private var linkClickedAt = 0L
    private var sheetPkg = ""
    private var leftApp = false

    // Retour automatique après ton suivi
    private var lastReturnAttempt = 0L
    private var returnAttempts = 0

    // Actualisation
    private var lastRefresh = 0L
    private var refreshGap = 6000L
    private var lastClose = 0L

    // Erreurs de démarrage et annulations
    private var retryCount = 0
    private var lastRetry = 0L
    private var cancelTries = 0
    private var lastCancel = 0L

    // Gains, pauses de sécurité, inactivité
    private var currentReward = 0.0
    private var verifiedSinceBreak = 0
    private var pausedUntil = 0L
    private var lastProgress = 0L

    // Journal (anti-doublons)
    private var lastNote = ""
    private var lastNoteAt = 0L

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

    fun startBot() {
        if (running) return
        BotState.load(this)
        running = true
        cycleCount = 0
        linkClicked = false
        leftApp = false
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
        if (running) {
            BotState.log("■ $reason")
        }
        running = false
        pausedUntil = 0L
        BotState.endTime = System.currentTimeMillis()
        BotState.status = reason
        handler.removeCallbacksAndMessages(null)
        handler.post(bubbleTick)
    }

    val isRunning: Boolean get() = running
    val pausedUntilMs: Long get() = pausedUntil

    // ---------- Journal et alertes ----------

    private fun note(msg: String) {
        val n = System.currentTimeMillis()
        if (msg == lastNote && n - lastNoteAt < 8000) return
        lastNote = msg
        lastNoteAt = n
        BotState.log(msg)
    }

    @Suppress("DEPRECATION")
    private fun alert(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        if (config?.vibrate == true) {
            try {
                val v = getSystemService(VIBRATOR_SERVICE) as Vibrator
                val pattern = longArrayOf(0, 300, 150, 300, 150, 600)
                if (Build.VERSION.SDK_INT >= 26) {
                    v.vibrate(VibrationEffect.createWaveform(pattern, -1))
                } else {
                    v.vibrate(pattern, -1)
                }
            } catch (e: Exception) { }
        }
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
        val now = System.currentTimeMillis()
        if (running && pausedUntil > now) {
            val s = ((pausedUntil - now) / 1000).toInt()
            tv.textSize = 13f
            tv.text = "⏸\n" + (s / 60) + ":" + String.format("%02d", s % 60)
            bg?.setColor(0xFF1976D2.toInt())
        } else if (running) {
            tv.textSize = 14f
            tv.text = "■\n" + BotState.verified
            bg?.setColor(0xFFD32F2F.toInt())
        } else {
            tv.textSize = 22f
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
        config = BotConfigStore.load(this)
        val cfg = config
        val base = (cfg?.pauseBetweenTasksMs ?: 800L).coerceIn(400L, 3000L)
        try { tick() } catch (e: Exception) { debug("Erreur : ${e.message}") }
        if (running) {
            val pct = cfg?.jitterPercent ?: 10
            // Pendant que tu es sur Instagram, on lit l'écran 3 fois par seconde
            val delay = if (linkClicked) 350L else base + jitter(base, pct)
            handler.postDelayed({ loop() }, delay)
        }
    }

    private fun tick() {
        val now = System.currentTimeMillis()

        // Pause de sécurité
        if (pausedUntil > now) return
        if (pausedUntil > 0L) {
            pausedUntil = 0L
            lastProgress = now
            BotState.status = "En cours"
            note("▶ Reprise après la pause")
        }

        // Plus de tâches disponibles depuis longtemps
        if (now - lastProgress > IDLE_MS) {
            stopWithAlert("Aucune nouvelle tâche depuis 20 min")
            return
        }

        val root = rootInActiveWindow ?: return

        val pkg = root.packageName?.toString() ?: ""
        if (pkg == packageName) return // on est dans PR Bot

        // Blocage d'action Instagram -> arrêt immédiat
        if (pkg.contains("instagram") && isActionBlocked(root)) {
            stopWithAlert("Instagram a affiché un blocage d'action")
            return
        }

        // Tu es dans Instagram : dès que le suivi est détecté, retour immédiat
        if (linkClicked && sheetPkg.isNotEmpty() && pkg != sheetPkg) {
            leftApp = true
            if (hasFollowedButton(root)) {
                note("Suivi détecté, retour sur PR.Social")
                returnToPlatform()
            }
            return
        }
        // 0. Fenêtre d'une tâche qui n'est PAS « Abonnement sur Instagram » -> on la ferme ou on l'annule
        val title = sheetTitle(root)
        if (title != null && !norm(title).contains("abonnement sur instagram")) {
            linkClicked = false
            leftApp = false
            if (has(root, "Oui, annuler")) {
                if (now - lastCancel > 1500) {
                    lastCancel = now
                    note("Autre réseau ($title) : annulation confirmée")
                    clickText(root, "Oui, annuler")
                }
            } else if (has(root, "Vérifier mon") && has(root, "Annuler la tâche")) {
                // déjà démarrée (comme sur ta capture GitHub) -> on l'annule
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
        // 1. Tâche déjà prise -> on la mémorise, on ferme la fenêtre
        if (has(root, "déjà pris cette tâche")) {
            note("Tâche déjà prise, ignorée")
            rememberHandle(root)
            closeSheet(root)
            return
        }

        // 2. Erreur de démarrage (connexion instable) -> Réessayer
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

        // 3. Tâche avec capture d'écran, ou annulée/inactive -> on l'annule puis on passe
        if (has(root, "n'est plus active") || has(root, "Ajoutez une capture")) {
            rememberHandle(root)
            linkClicked = false
            leftApp = false
            val inactive = has(root, "n'est plus active")

            if (inactive || cancelTries > 6) {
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

        // 4. Fenêtre J'aime / Commentaire non commencée -> on ferme (abonnements uniquement)
        if (!has(root, "Vérifier mon") &&
            (has(root, "Copiez le commentaire") || has(root, "aimez-la") || has(root, "collez le commentaire"))) {
            closeSheet(root)
            return
        }

        // 5. Tâche complète -> suivante
        if (has(root, "places sont prises")) {
            note("Tâche complète, suivante")
            linkClicked = false
            leftApp = false
            clickText(root, "Tâche suivante")
            return
        }

        // 6. Une autre tâche est en cours -> on l'ouvre
        if (has(root, "autre tâche en cours")) {
            note("Ouverture de l'autre tâche en cours")
            linkClicked = false
            leftApp = false
            clickText(root, "Ouvrir l'autre tâche")
            return
        }

        // 7. Lien du profil (feuille « En cours »)
        if (!linkClicked && has(root, "Vérifier mon") && has(root, "instagram.com")) {
            val reward = findReward(root)
            if (clickText(root, "instagram.com")) {
                currentReward = reward
                linkClicked = true
                linkClickedAt = now
                sheetPkg = pkg
                leftApp = false
                returnAttempts = 0
                lastProgress = now
                note("Lien du profil ouvert")
            }
            return
        }

        // 8. Retour sur la plateforme -> Vérifier
        if (linkClicked && has(root, "Vérifier mon")) {
            val waited = now - linkClickedAt
            if (leftApp || waited > 30000) {
                if (clickText(root, "Vérifier mon")) {
                    linkClicked = false
                    leftApp = false
                    cycleCount++
                    BotState.verified++
                    BotState.earned += currentReward
                    note("Vérification envoyée (+" + String.format("%.4f", currentReward) + " \$)")
                    currentReward = 0.0
                    verifiedSinceBreak++
                    lastProgress = now

                    val cfg = config
                    val max = cfg?.maxCycles ?: 0
                    val every = cfg?.pauseEveryTasks ?: 0
                    if (max > 0 && cycleCount >= max) {
                        handler.postDelayed({ stopBot("Cycles terminés") }, 2500)
                    } else if (every > 0 && verifiedSinceBreak >= every) {
                        val minutes = (cfg?.pauseMinutes ?: 3).coerceIn(1, 15)
                        verifiedSinceBreak = 0
                        pausedUntil = now + minutes * 60_000L
                        BotState.status = "Pause de sécurité"
                        BotState.log("⏸ Pause de sécurité : $minutes min")
                    }
                }
            }
            return
        }

        // 9. Après vérification -> Tâche suivante
        if (has(root, "Tâche suivante")) {
            clickText(root, "Tâche suivante")
            return
        }

        // 10. Feuille d'une tâche libre -> Commencer
        if (has(root, "Commencer")) {
            note("Commencer cliqué")
            clickText(root, "Commencer")
            return
        }

        // 11. Liste avec bandeau « Tâche en cours » -> Continuer
        if (has(root, "Tâche en cours") && has(root, "Continuer")) {
            note("Reprise de la tâche en cours")
            linkClicked = false
            leftApp = false
            clickText(root, "Continuer")
            return
        }

        // 12. Liste : première tâche Abonnement Instagram non ignorée, sinon actualiser
        if (openNextSubscription(root)) {
            lastProgress = now
            note("Tâche d'abonnement ouverte")
            return
        }
        if (onList(root)) refreshList()
    }

    // ---------- Blocage d'action Instagram ----------

    private val blockTexts = listOf(
        "action bloquée", "action blocked", "réessayez plus tard", "try again later",
        "limitons certaines activités", "we limit how often"
    )

    private fun isActionBlocked(root: AccessibilityNodeInfo): Boolean =
        blockTexts.any { has(root, it) }

    // ---------- Gains ----------

    private fun collectRewards(n: AccessibilityNodeInfo?, out: MutableList<Pair<Int, Double>>) {
        if (n == null) return
        val t = n.text?.toString()?.trim() ?: ""
        val m = Regex("^\\$\\s?(\\d+(?:[.,]\\d+)?)$").find(t)
        if (m != null) {
            val r = Rect()
            n.getBoundsInScreen(r)
            val v = m.groupValues[1].replace(',', '.').toDoubleOrNull()
            if (v != null) out.add(Pair(r.top, v))
        }
        for (i in 0 until n.childCount) collectRewards(n.getChild(i), out)
    }

    // La récompense est le montant juste sous le libellé RÉCOMPENSE
    private fun findReward(root: AccessibilityNodeInfo): Double {
        return try {
            val anchors = mutableListOf<AccessibilityNodeInfo>()
            findAll(root, "récompense", anchors)
            val a = anchors.firstOrNull() ?: return 0.0
            val ar = Rect()
            a.getBoundsInScreen(ar)
            val l = mutableListOf<Pair<Int, Double>>()
            collectRewards(root, l)
            l.filter { it.first >= ar.top }.minByOrNull { it.first }?.second ?: 0.0
        } catch (e: Exception) { 0.0 }
    }

    // ---------- Détection de ton suivi et retour ----------

    private val followedLabels = setOf(
        "abonné(e)", "abonné", "abonnée", "following", "suivi(e)", "demandé", "demandé(e)", "requested"
    )

    private fun hasFollowedButton(n: AccessibilityNodeInfo?): Boolean {
        if (n == null) return false
        val t = norm(n.text?.toString()).trim()
        val d = norm(n.contentDescription?.toString()).trim()
        if (t in followedLabels || d in followedLabels) return true
        for (i in 0 until n.childCount) if (hasFollowedButton(n.getChild(i))) return true
        return false
    }

    // Retour Android d'abord (ramène sur l'onglet PR.Social), relance de Chrome seulement en secours
    private fun returnToPlatform() {
        val now = System.currentTimeMillis()
        if (now - lastReturnAttempt < 1200) return
        lastReturnAttempt = now
        returnAttempts++
        if (returnAttempts % 4 != 0) {
            performGlobalAction(GLOBAL_ACTION_BACK)
        } else {
            try {
                val i = packageManager.getLaunchIntentForPackage(sheetPkg)
                if (i != null) {
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(i)
                }
            } catch (e: Exception) { }
        }
    }

    // ---------- Liste : choix des abonnements et actualisation ----------

    private fun onList(root: AccessibilityNodeInfo): Boolean =
        has(root, "mieux payées") || has(root, "tâches sur") || has(root, "tâches ·")

    private fun openNextSubscription(root: AccessibilityNodeInfo): Boolean {
        val l = mutableListOf<AccessibilityNodeInfo>()
        try { findAll(root, "Abonnement sur Instagram", l) } catch (e: Exception) { return false }
        for (n in l) {
            val txt = norm(rowText(rowOf(n)))
            if (BotState.isSkipped(txt)) continue
            if (clickNode(n)) return true
        }
        return false
    }

    private fun countText(n: AccessibilityNodeInfo?, t: String): Int {
        if (n == null) return 0
        var c = if (norm(n.text?.toString()).contains(t) ||
            norm(n.contentDescription?.toString()).contains(t)) 1 else 0
        for (i in 0 until n.childCount) c += countText(n.getChild(i), t)
        return c
    }

    // Remonte jusqu'au conteneur qui ne contient que cette ligne de tâche
    private fun rowOf(n: AccessibilityNodeInfo): AccessibilityNodeInfo {
        var cur = n
        for (k in 0 until 4) {
            val p = cur.parent ?: return cur
            if (countText(p, "abonnement sur instagram") > 1) return cur
            cur = p
        }
        return cur
    }

    private fun rowText(n: AccessibilityNodeInfo?): String {
        if (n == null) return ""
        val sb = StringBuilder()
        n.text?.let { sb.append(it).append(' ') }
        n.contentDescription?.let { sb.append(it).append(' ') }
        for (i in 0 until n.childCount) sb.append(rowText(n.getChild(i)))
        return sb.toString()
    }

    private fun refreshList() {
        val now = System.currentTimeMillis()
        if (now - lastRefresh < refreshGap) return
        lastRefresh = now
        val cfgMs = (config?.refreshMs ?: 6000L).let { if (it < 3000L) 6000L else it.coerceAtMost(60000L) }
        refreshGap = cfgMs + Random.nextLong(0, 2000)
        val d = resources.displayMetrics
        val x = d.widthPixels / 2f
        val path = Path().apply {
            moveTo(x, d.heightPixels * 0.35f)
            lineTo(x, d.heightPixels * 0.80f)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 350))
            .build()
        dispatchGesture(gesture, null, null)
    }

    // ---------- Fenêtres : mémoriser et fermer ----------

    private fun collectHandles(n: AccessibilityNodeInfo?, out: MutableList<Pair<Int, String>>) {
        if (n == null) return
        val t = n.text?.toString()?.trim() ?: ""
        if (t.startsWith("@") && t.length > 1 && !t.contains(' ')) {
            val r = Rect()
            n.getBoundsInScreen(r)
            if (r.width() > 0) out.add(Pair(r.top, t))
        }
        for (i in 0 until n.childCount) collectHandles(n.getChild(i), out)
    }

    // Le @compte de la tâche est juste au-dessus du libellé RÉCOMPENSE
    private fun rememberHandle(root: AccessibilityNodeInfo) {
        val anchors = mutableListOf<AccessibilityNodeInfo>()
        findAll(root, "récompense", anchors)
        val a = anchors.firstOrNull() ?: return
        val ar = Rect()
        a.getBoundsInScreen(ar)
        val hs = mutableListOf<Pair<Int, String>>()
        collectHandles(root, hs)
        val h = hs.filter { it.first < ar.top }.maxByOrNull { it.first } ?: return
        BotState.skip(h.second, this)
    }

    // La croix est ~155 px (écran 1080 px) au-dessus du libellé RÉCOMPENSE, à droite
    private fun closeSheet(root: AccessibilityNodeInfo) {
        val now = System.currentTimeMillis()
        if (now - lastClose < 1500) return
        val anchors = mutableListOf<AccessibilityNodeInfo>()
        findAll(root, "récompense", anchors)
        val a = anchors.firstOrNull() ?: return
        lastClose = now
        val r = Rect()
        a.getBoundsInScreen(r)
        val w = resources.displayMetrics.widthPixels
        val k = w / 1080f
        tap(w * 0.905f, r.exactCenterY() - 155f * k)
    }
// ---------- Type de tâche (titre de la fenêtre) ----------

private val titleRegex = Regex("^(abonnement|j'aime|commentaire|vue|vues|partage|like|follow)\\w* sur .+")

private fun collectTitles(n: AccessibilityNodeInfo?, out: MutableList<Pair<Int, String>>) {
    if (n == null) return
    val t = n.text?.toString()?.trim() ?: ""
    if (t.isNotEmpty() && titleRegex.matches(norm(t))) {
        val r = Rect()
        n.getBoundsInScreen(r)
        out.add(Pair(r.top, t))
    }
    for (i in 0 until n.childCount) collectTitles(n.getChild(i), out)
}

// Le titre de la fenêtre est le texte « ... sur ... » le plus proche au-dessus de RÉCOMPENSE
private fun sheetTitle(root: AccessibilityNodeInfo): String? {
    return try {
        val anchors = mutableListOf<AccessibilityNodeInfo>()
        findAll(root, "récompense", anchors)
        val a = anchors.firstOrNull() ?: return null
        val ar = Rect()
        a.getBoundsInScreen(ar)
        val l = mutableListOf<Pair<Int, String>>()
        collectTitles(root, l)
        l.filter { it.first < ar.top }.maxByOrNull { it.first }?.second
    } catch (e: Exception) { null }
}
    // ---------- Message d'erreur ----------

    private var lastDebug = 0L
    private fun debug(msg: String) {
        val now = System.currentTimeMillis()
        if (now - lastDebug < 3000) return
        lastDebug = now
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }

    // ---------- Lecture et clic par texte (parcours manuel de l'arbre) ----------

    private fun norm(s: String?): String =
        (s ?: "").lowercase().replace('\u2019', '\'').replace('\u2018', '\'')

    private fun findAll(n: AccessibilityNodeInfo?, text: String, out: MutableList<AccessibilityNodeInfo>) {
        if (n == null) return
        val t = norm(text)
        if (norm(n.text?.toString()).contains(t) ||
            norm(n.contentDescription?.toString()).contains(t)) out.add(n)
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
        private const val IDLE_MS = 20 * 60_000L
        var instance: BotAccessibilityService? = null
            private set
    }
}
