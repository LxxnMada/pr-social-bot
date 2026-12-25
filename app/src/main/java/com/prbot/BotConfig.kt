package com.prbot

data class BotConfig(
    val pauseBetweenTasksMs: Long = 800L,
    val jitterPercent: Int = 10,
    val maxCycles: Int = 0,
    val pauseEveryTasks: Int = 0,
    val pauseMinutes: Int = 3,
    val refreshMs: Long = 6000L,
    val vibrate: Boolean = true,
    val useChromeMultiAccount: Boolean = true,
    val chromeTabSwitchDelayMs: Long = 2500L
)

object BotConfigStore {
    fun load(ctx: android.content.Context): BotConfig = BotConfig()
    fun save(ctx: android.content.Context, cfg: BotConfig) { /* no-op */ }
}
