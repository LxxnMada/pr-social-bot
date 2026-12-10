package com.prbot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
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

    // Retour automatique après ton suivi
    private var lastReturnAttempt = 0L
    private var returnAttempts = 0

    // Tâches déjà prises / avec capture (à ignorer) et actualisation
    private val skipped = mutableSetOf<String>()
    private var lastRefresh = 0L
    private var refreshGap = REFRESH_MS
    private var lastClose = 0L

    // Erreurs de démarrage et annulations
    private var retryCount = 0
    private var lastRetry = 0L
    private var cancelTries = 0
    private var lastCancel = 0L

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
        retryCount = 0
        cancelTries = 0
        skipped.clear()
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
        val root = rootInActiveWindow ?: return

        val pkg = root.packageName?.toString() ?: ""
        if (pkg == packageName) return // on est dans PR Bot

        // Tu es dans Instagram : dès que tu as suivi, on revient sur la plateforme
        if (linkClicked && sheetPkg.isNotEmpty() && pkg != sheetPkg) {
            leftApp = true
            if (hasFollowedButton(root)) returnToPlatform()
            return
        }

        // 1. Tâche déjà prise -> on la mémorise, on ferme la fenêtre
        if (has(root, "déjà pris cette tâche")) {
            rememberHandle(root)
            closeSheet(root)
            return
        }

        // 2. Erreur de démarrage (connexion instable) -> Réessayer
        if (has(root, "Impossible de commencer")) {
            val now = System.currentTimeMillis()
            if (now - lastRetry > 2500) {
                lastRetry = now
                retryCount++
                if (retryCount > 3) {
                    rememberHandle(root)
                    retryCount = 0
                    closeSheet(root)
                } else {
                    clickText(root, "Réessayer")
                }
            }
            return
        }
        retryCount = 0

        // 3. Tâche avec capture d'écran, ou annulée/inactive -> on l'ignore et on passe
        if (has(root, "n'est plus active") || has(root, "Ajoutez une capture")) {
            rememberHandle(root)
            linkClicked = false
            leftApp = false
            val inactive = has(root, "n'est plus active")
            if (!inactive && has(root, "Annuler la tâche") && cancelTries < 2) {
                val now = System.currentTimeMillis()
                if (now - lastCancel > 2000) {
                    lastCancel = now
                    cancelTries++
                    clickText(root, "Annuler la tâche")
                }
            } else {
                cancelTries = 0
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
            linkClicked = false
            leftApp = false
            clickText(root, "Tâche suivante")
            return
        }

        // 6. Une autre tâche est en cours -> on l'ouvre
        if (has(root, "autre tâche en cours")) {
            linkClicked = false
            leftApp = false
            clickText(root, "Ouvrir l'autre tâche")
            return
        }

        // 7. Lien du profil (feuille « En cours »)
        if (!linkClicked && has(root, "Vérifier mon") && has(root, "instagram.com")) {
            if (clickText(root, "instagram.com")) {
                linkClicked = true
                linkClickedAt = System.currentTimeMillis()
                sheetPkg = pkg
                leftApp = false
                returnAttempts = 0
            }
            return
        }

        // 8. Retour sur la plateforme -> Vérifier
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

        // 9. Après vérification -> Tâche suivante
        if (has(root, "Tâche suivante")) {
            clickText(root, "Tâche suivante")
            return
        }

        // 10. Feuille d'une tâche libre -> Commencer
        if (has(root, "Commencer")) {
            clickText(root, "Commencer")
            return
        }

        // 11. Liste avec bandeau « Tâche en cours » -> Continuer
        if (has(root, "Tâche en cours") && has(root, "Continuer")) {
            linkClicked = false
            leftApp = false
            clickText(root, "Continuer")
            return
        }

        // 12. Liste : première tâche Abonnement Instagram non ignorée, sinon actualiser
        if (openNextSubscription(root)) return
        if (onList(root)) refreshList()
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

    // 1er essai : retour Android. 2e essai : relance de Chrome. Ensuite on alterne.
    private fun returnToPlatform() {
        val now = System.currentTimeMillis()
        if (now - lastReturnAttempt < 1500) return
        lastReturnAttempt = now
        returnAttempts++
        if (returnAttempts % 2 == 1) {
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
            if (skipped.any { txt.contains(norm(it)) }) continue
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
        refreshGap = REFRESH_MS + Random.nextLong(0, 2000)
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
        skipped.add(h.second)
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
        private const val REFRESH_MS = 6000L
        var instance: BotAccessibilityService? = null
            private set
    }
}
