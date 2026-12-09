package com.prbot

import android.content.Context
import com.google.gson.Gson

object BotConfigStore {
    private const val PREFS = "prbot"
    private const val KEY = "config"
    private val gson = Gson()

    fun load(ctx: Context): BotConfig {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val json = prefs.getString(KEY, null) ?: defaultJson()
        return gson.fromJson(json, BotConfig::class.java)
    }

    fun save(ctx: Context, cfg: BotConfig) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, gson.toJson(cfg)).apply()
    }

    // Exemple : 2 tâches, chacune avec 3 clics (à ajuster selon ton écran)
    fun defaultJson(): String = """
    {
      "tasks": [
        [ {"x":540,"y":1200,"delayMs":1500}, {"x":540,"y":1600,"delayMs":2000}, {"x":900,"y":2000,"delayMs":1000} ],
        [ {"x":540,"y":1200,"delayMs":1500}, {"x":300,"y":1600,"delayMs":2000} ]
      ],
      "pauseBetweenTasksMs": 5000,
      "jitterPercent": 30,
      "maxCycles": 0,
      "simulateScroll": true
    }
    """
}