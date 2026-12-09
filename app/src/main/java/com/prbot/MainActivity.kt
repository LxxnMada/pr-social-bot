package com.prbot

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val edit = findViewById<EditText>(R.id.configEdit)
        val btnSave = findViewById<Button>(R.id.btnSave)
        val btnOpen = findViewById<Button>(R.id.btnAccess)
        val btnStart = findViewById<Button>(R.id.btnStart)
        val btnStop = findViewById<Button>(R.id.btnStop)

        edit.setText(BotConfigStore.load(this).let { com.google.gson.Gson().toJson(it) })

        btnSave.setOnClickListener {
            try {
                val cfg = com.google.gson.Gson().fromJson(edit.text.toString(), BotConfig::class.java)
                BotConfigStore.save(this, cfg)
                Toast.makeText(this, "Config sauvegardée", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this, "JSON invalide", Toast.LENGTH_LONG).show()
            }
        }
        btnOpen.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        btnStart.setOnClickListener { BotAccessibilityService.instance?.startBot() }
        btnStop.setOnClickListener { BotAccessibilityService.instance?.stopBot() }
    }
}
