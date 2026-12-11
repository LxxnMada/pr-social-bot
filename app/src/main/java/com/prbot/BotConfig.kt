package com.prbot

import android.content.Context
import com.google.gson.Gson

data class ClickPoint(val x: Float, val y: Float, val delayMs: Long = 1000)

data class BotConfig(
    val tasks: List<List<ClickPoint>> = emptyList(),
    val pauseBetweenTasksMs: Long = 800,
    val jitterPercent: Int = 10,
    val maxCycles: Int = 0,
    val simulateScroll: Boolean = false,
    val refreshMs: Long = 6000,
    val pauseEveryTasks: Int = 15,
    val pauseMinutes: Int = 3,
    val vibrate: Boolean = true
)

object BotConfigStore {
    private const val PREFS = "bot_config"
    private const val KEY = "config_json"

    fun load(context: Context): BotConfig {
        val json = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null)
        return try {
            if (json != null) Gson().fromJson(json, BotConfig::class.java) ?: BotConfig()
            else BotConfig()
        } catch (e: Exception) {
            BotConfig()
        }
    }

    fun save(context: Context, cfg: BotConfig) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, Gson().toJson(cfg))
            .apply()
    }
}
