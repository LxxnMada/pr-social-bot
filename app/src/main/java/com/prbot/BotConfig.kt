package com.prbot

import android.content.Context
import com.google.gson.Gson

data class ClickPoint(val x: Float, val y: Float, val delayMs: Long = 1000)

data class BotConfig(
    // Tâches : liste de séquences de clics. Chaque séquence = une tâche.
    val tasks: List<List<ClickPoint>>,
    // Pause entre les tâches
    val pauseBetweenTasksMs: Long = 5000,
    // Randomisation ±% sur les délais
    val jitterPercent: Int = 30,
    // Nombre de cycles avant arrêt (0 = infini)
    val maxCycles: Int = 0,
    // Scroll simulé entre les tâches (humain)
    val simulateScroll: Boolean = true
)

object BotConfigStore {
    private const val PREFS = "bot_config"
    private const val KEY = "config_json"

    fun load(context: Context): BotConfig {
        val json = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null)
        return try {
            if (json != null) Gson().fromJson(json, BotConfig::class.java)
            else BotConfig(tasks = emptyList())
        } catch (e: Exception) {
            BotConfig(tasks = emptyList())
        }
    }

    fun save(context: Context, cfg: BotConfig) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, Gson().toJson(cfg))
            .apply()
    }
}
