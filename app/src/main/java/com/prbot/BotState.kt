package com.prbot

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object BotState {
    private const val PREFS = "bot_state"
    private const val KEY_SKIP = "skipped"

    @Volatile var verified = 0
    @Volatile var earned = 0.0
    @Volatile var startTime = 0L
    @Volatile var endTime = 0L
    @Volatile var status = "Arrêté"

    private val lines = mutableListOf<String>()
    private val skippedSet = mutableSetOf<String>()
    private var loaded = false
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    fun resetSession() {
        verified = 0
        earned = 0.0
        startTime = System.currentTimeMillis()
        endTime = 0L
    }

    fun elapsedMs(): Long {
        if (startTime == 0L) return 0L
        val end = if (endTime > 0L) endTime else System.currentTimeMillis()
        return end - startTime
    }

    // ----- Journal -----
    fun log(msg: String) {
        synchronized(lines) {
            lines.add(fmt.format(Date()) + "  " + msg)
            while (lines.size > 80) lines.removeAt(0)
        }
    }

    fun logText(n: Int = 40): String = synchronized(lines) {
        lines.takeLast(n).reversed().joinToString("\n")
    }

    fun clearLog() = synchronized(lines) { lines.clear() }

    // ----- Tâches ignorées (mémorisées après redémarrage) -----
    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val saved = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(KEY_SKIP, emptySet()) ?: emptySet()
        synchronized(skippedSet) { skippedSet.addAll(saved) }
    }

    private fun save(ctx: Context) {
        val copy = synchronized(skippedSet) { HashSet(skippedSet) }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putStringSet(KEY_SKIP, copy).apply()
    }

    fun skip(handle: String, ctx: Context) {
        synchronized(skippedSet) { skippedSet.add(handle) }
        save(ctx)
        log("Tâche ignorée : $handle")
    }

    fun isSkipped(rowTextLower: String): Boolean = synchronized(skippedSet) {
        skippedSet.any { rowTextLower.contains(it.lowercase()) }
    }

    fun skippedCount(): Int = synchronized(skippedSet) { skippedSet.size }

    fun clearSkipped(ctx: Context) {
        synchronized(skippedSet) { skippedSet.clear() }
        save(ctx)
        log("Liste des tâches ignorées vidée")
    }
}
