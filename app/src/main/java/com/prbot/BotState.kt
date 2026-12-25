package com.prbot

import android.content.Context

object BotState {
    var status: String = "Arrêté"
    var verified: Int = 0
    var earned: Double = 0.0
    var endTime: Long = 0L

    private val logs = mutableListOf<String>()
    private val skips = mutableSetOf<String>()
    private var accountIndex = 0
    private val maxAccounts = 3

    fun log(msg: String) {
        logs.add(msg)
        while (logs.size > 200) logs.removeAt(0)
    }

    fun load(ctx: Context) { /* no-op */ }
    fun resetSession() {
        verified = 0
        earned = 0.0
        skips.clear()
        logs.clear()
    }

    fun skip(handle: String, ctx: Context?) {
        skips.add(handle.lowercase().trimStart('@'))
    }

    // --- CORRECTION : Fonctions renommées pour éviter "Conflicting overloads" ---
    
    fun isSkippedText(text: String): Boolean {
        val t = text.lowercase()
        return skips.any { t.contains(it) }
    }

    fun isSkippedHandle(handle: String): Boolean = skips.contains(handle.lowercase().trimStart('@'))
    
    // --------------------------------------------------------------------------

    fun clearSkips() { skips.clear() }

    // ---- gestion multi-comptes Chrome ----
    fun currentAccount(): Int = accountIndex
    fun nextAccount(): Int {
        accountIndex = (accountIndex + 1) % maxAccounts
        return accountIndex
    }
    fun setAccount(idx: Int) { accountIndex = idx.coerceIn(0, maxAccounts - 1) }
    fun accountCount(): Int = maxAccounts
}
