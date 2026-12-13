package com.prbot

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Button
import android.widget.CheckBox
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var tvAccess: TextView
    private lateinit var tvBot: TextView
    private lateinit var tvStats: TextView
    private lateinit var tvLog: TextView
    private lateinit var tvSpeed: TextView
    private lateinit var tvRefresh: TextView
    private lateinit var tvEvery: TextView
    private lateinit var tvPause: TextView
    private lateinit var sbSpeed: SeekBar
    private lateinit var sbRefresh: SeekBar
    private lateinit var sbEvery: SeekBar
    private lateinit var sbPause: SeekBar
    private lateinit var cbVibrate: CheckBox
    private lateinit var btnStart: Button
    private lateinit var btnClearSkipped: Button

    private var loading = true
    private val uiHandler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            updateStatus()
            uiHandler.postDelayed(this, 1000)
        }
    }
    if (Build.VERSION.SDK_INT >= 33) {
    requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1001)
}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        BotState.load(this)

        tvAccess = findViewById(R.id.tvAccess)
        tvBot = findViewById(R.id.tvBot)
        tvStats = findViewById(R.id.tvStats)
        tvLog = findViewById(R.id.tvLog)
        tvSpeed = findViewById(R.id.tvSpeed)
        tvRefresh = findViewById(R.id.tvRefresh)
        tvEvery = findViewById(R.id.tvEvery)
        tvPause = findViewById(R.id.tvPause)
        sbSpeed = findViewById(R.id.sbSpeed)
        sbRefresh = findViewById(R.id.sbRefresh)
        sbEvery = findViewById(R.id.sbEvery)
        sbPause = findViewById(R.id.sbPause)
        cbVibrate = findViewById(R.id.cbVibrate)
        btnStart = findViewById(R.id.btnStart)
        btnClearSkipped = findViewById(R.id.btnClearSkipped)
        val btnOpen = findViewById<Button>(R.id.btnAccess)
        val btnStop = findViewById<Button>(R.id.btnStop)
        val btnClearLog = findViewById<Button>(R.id.btnClearLog)

        sbSpeed.max = 2600      // 400 à 3000 ms
        sbRefresh.max = 27      // 3 à 30 s
        sbEvery.max = 50        // 0 à 50 tâches
        sbPause.max = 14        // 1 à 15 min

        val cfg = BotConfigStore.load(this)
        sbSpeed.progress = (cfg.pauseBetweenTasksMs.coerceIn(400L, 3000L) - 400L).toInt()
        sbRefresh.progress = ((cfg.refreshMs / 1000L).coerceIn(3L, 30L) - 3L).toInt()
        sbEvery.progress = cfg.pauseEveryTasks.coerceIn(0, 50)
        sbPause.progress = cfg.pauseMinutes.coerceIn(1, 15) - 1
        cbVibrate.isChecked = cfg.vibrate
        updateLabels()
        loading = false

        val listener = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                updateLabels()
                if (!loading) saveConfig()
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        }
        sbSpeed.setOnSeekBarChangeListener(listener)
        sbRefresh.setOnSeekBarChangeListener(listener)
        sbEvery.setOnSeekBarChangeListener(listener)
        sbPause.setOnSeekBarChangeListener(listener)
        cbVibrate.setOnCheckedChangeListener { _, _ -> if (!loading) saveConfig() }

        btnOpen.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        btnStart.setOnClickListener {
            saveConfig()
            val s = BotAccessibilityService.instance
            if (s == null) Toast.makeText(this, "Service non connecté", Toast.LENGTH_SHORT).show()
            else s.startBot()
            updateStatus()
        }

        btnStop.setOnClickListener {
            BotAccessibilityService.instance?.stopBot()
            updateStatus()
        }

        btnClearSkipped.setOnClickListener {
            BotState.clearSkipped(this)
            Toast.makeText(this, "Liste vidée", Toast.LENGTH_SHORT).show()
            updateStatus()
        }

        btnClearLog.setOnClickListener {
            BotState.clearLog()
            updateStatus()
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

    private fun saveConfig() {
        val old = BotConfigStore.load(this)
        val cfg = old.copy(
            pauseBetweenTasksMs = 400L + sbSpeed.progress,
            refreshMs = (3L + sbRefresh.progress) * 1000L,
            pauseEveryTasks = sbEvery.progress,
            pauseMinutes = 1 + sbPause.progress,
            vibrate = cbVibrate.isChecked
        )
        BotConfigStore.save(this, cfg)
    }

    private fun updateLabels() {
        tvSpeed.text = "Vitesse de lecture : " + (400 + sbSpeed.progress) + " ms (bas = rapide)"
        tvRefresh.text = "Actualisation de la liste : toutes les " + (3 + sbRefresh.progress) + " s"
        tvEvery.text = if (sbEvery.progress == 0) "Pause de sécurité : désactivée"
        else "Pause de sécurité : toutes les " + sbEvery.progress + " tâches"
        tvPause.text = "Durée de la pause : " + (1 + sbPause.progress) + " min"
    }

    private fun updateStatus() {
        val s = BotAccessibilityService.instance
        val now = System.currentTimeMillis()
        if (s != null && s.isRunning) {
            if (s.pausedUntilMs > now) {
                val hm = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(s.pausedUntilMs))
                tvBot.text = "⏸ Pause de sécurité jusqu'à $hm"
                tvBot.setTextColor(0xFF64B5F6.toInt())
            } else {
                tvBot.text = "▶ En cours"
                tvBot.setTextColor(0xFFFF6A1A.toInt())
            }
        } else {
            tvBot.text = "■ " + BotState.status
            tvBot.setTextColor(0xFFAAAAAA.toInt())
        }

        val sec = BotState.elapsedMs() / 1000
        val dur = String.format("%02d:%02d:%02d", sec / 3600, (sec % 3600) / 60, sec % 60)
        tvStats.text = "Vérifiées : " + BotState.verified +
            "\nGains estimés : \$" + String.format(Locale.US, "%.4f", BotState.earned) +
            "\nDurée : " + dur +
            "\nTâches ignorées : " + BotState.skippedCount()

        val log = BotState.logText(40)
        tvLog.text = if (log.isEmpty()) "(vide)" else log
    }

    private fun isAccessibilityOn(): Boolean {
        val enabled = Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabled.contains("$packageName/${BotAccessibilityService::class.java.name}")
    }
}
