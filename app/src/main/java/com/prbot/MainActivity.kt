package com.prbot

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val ll = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 80, 40, 40)
        }

        val status = TextView(this).apply { text = "Statut : ${BotState.status}" }

        val btnStart = Button(this).apply {
            text = "▶ Démarrer le bot"
            setOnClickListener {
                val i = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                startActivity(i)
            }
        }

        val btnStop = Button(this).apply {
            text = "■ Arrêter"
            setOnClickListener { BotAccessibilityService.instance?.stopBot("Arrêté manuellement") }
        }

        val btnChrome1 = Button(this).apply {
            text = "Ouvrir Chrome — Compte 1"
            setOnClickListener { openChromeAccount(1) }
        }
        val btnChrome2 = Button(this).apply {
            text = "Ouvrir Chrome — Compte 2"
            setOnClickListener { openChromeAccount(2) }
        }
        val btnChrome3 = Button(this).apply {
            text = "Ouvrir Chrome — Compte 3"
            setOnClickListener { openChromeAccount(3) }
        }

        ll.addView(status)
        ll.addView(btnChrome1)
        ll.addView(btnChrome2)
        ll.addView(btnChrome3)
        ll.addView(btnStart)
        ll.addView(btnStop)
        setContentView(ll)
    }

    private fun openChromeAccount(n: Int) {
        val intent = Intent(Intent.ACTION_VIEW)
        intent.setPackage("com.android.chrome")
        intent.data = android.net.Uri.parse("https://pr.social")
        intent.addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
        )
        try {
            startActivity(intent)
        } catch (_: Exception) {}
        BotState.setAccount(n - 1)
    }
}
