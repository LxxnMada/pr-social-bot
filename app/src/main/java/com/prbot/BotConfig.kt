package com.prbot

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
