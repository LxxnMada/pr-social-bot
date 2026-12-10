package com.prbot

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.gson.Gson

class MainActivity : AppCompatActivity() {

    private lateinit var tvAccess: TextView
    private lateinit var tvBot: TextView
    private lateinit var btnStart: Button

    private val uiHandler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            updateBotStatus()
            uiHandler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val edit = findViewById<EditText>(R.id.configEdit)
        val btnSave = findViewById<Button>(R.id.btnSave)
        val btnOpen = findViewById<Button>(R.id.btnAccess)
        btnStart = findViewById(R.id.btnStart)
        val btnStop = findViewById<Button>(R.id.btnStop)
        tvAccess = findViewById(R.id.tvAccess)
        tvBot = findViewById(R.id.tvBot)

        edit.setText(Gson().toJson(BotConfigStore.load(this)))

        btnSave.setOnClickListener {
            val error = validate(edit.text.toString())
            if (error == null) {
                val cfg = Gson().fromJson(edit.text.toString(), BotConfig::class.java)
                BotConfigStore.save(this, cfg)
                edit.error = null
                Toast.makeText(this, "Config sauvegardée", Toast.LENGTH_SHORT).show()
            } else {
                edit.error = error
                Toast.makeText(this, error, Toast.LENGTH_LONG).show()
            }
        }

        btnOpen.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        btnStart.setOnClickListener {
            val s = BotAccessibilityService.instance
            if (s == null) Toast.makeText(this, "Service non connecté", Toast.LENGTH_SHORT).show()
            else s.startBot()
            updateBotStatus()
        }

        btnStop.setOnClickListener {
            BotAccessibilityService.instance?.stopBot()
            updateBotStatus()
        }
    }

    override fun onResume() {
        super.onResume()
        val on = isAccessibilityOn()
        tvAccess.text = if (on) "● Accessibilité : active" else "○ Accessibilité : inactive"
        tvAccess.setTextColor(if (on) 0xFF4CAF50.toInt() else 0xFFFF5252.toInt())
        btnStart.isEnabled = on
        btnStart.alpha = if (on) 1f else 0.4f
        uiHandler.post(ticker)
    }

    override fun onPause() {
        super.onPause()
        uiHandler.removeCallbacks(ticker)
    }

    private fun updateBotStatus() {
        val s = BotAccessibilityService.instance
        if (s != null && s.isRunning) {
            val max = if (s.maxCycles > 0) "/${s.maxCycles}" else " (infini)"
            tvBot.text = "▶ En cours : cycle ${s.cycles + 1}$max · tâche ${s.taskIndex + 1}/${s.taskTotal}"
            tvBot.setTextColor(0xFFFF6A1A.toInt())
        } else {
            val done = if (s != null && s.cycles > 0) " (${s.cycles} cycle(s) terminé(s))" else ""
            tvBot.text = "■ Arrêté$done"
            tvBot.setTextColor(0xFFAAAAAA.toInt())
        }
    }

    private fun isAccessibilityOn(): Boolean {
        val enabled = Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabled.contains("$packageName/${BotAccessibilityService::class.java.name}")
    }

    // Retourne null si tout est valide, sinon un message d'erreur clair
    private fun validate(json: String): String? {
        val cfg = try {
            Gson().fromJson(json, BotConfig::class.java)
        } catch (e: Exception) {
            return "JSON invalide : ${e.message?.take(80)}"
        } ?: return "Le champ est vide"

        @Suppress("SENSELESS_COMPARISON")
        if (cfg.tasks == null) return "Il manque le champ \"tasks\""
        if (cfg.tasks.isEmpty()) return "\"tasks\" est vide : aucun tap à faire"
        if (cfg.jitterPercent !in 0..100) return "jitterPercent doit être entre 0 et 100"
        if (cfg.maxCycles < 0) return "maxCycles ne peut pas être négatif"
        cfg.tasks.forEachIndexed { i, task ->
            if (task.isEmpty()) return "La tâche ${i + 1} est vide"
            task.forEachIndexed { j, p ->
                if (p.x < 0 || p.y < 0) return "Tâche ${i + 1}, point ${j + 1} : coordonnées négatives"
                if (p.delayMs < 0) return "Tâche ${i + 1}, point ${j + 1} : délai négatif"
            }
        }
        return null
    }
}
