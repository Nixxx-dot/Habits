package com.nikita.habits.jarvis

import android.content.Context

class JarvisPreferences(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("jarvis_voice_v2", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean("enabled", false)
        set(value) {
            prefs.edit().putBoolean("enabled", value).apply()
        }

    var wakeWordEnabled: Boolean
        get() = prefs.getBoolean("wake_word", true)
        set(value) {
            prefs.edit().putBoolean("wake_word", value).apply()
        }

    var continuousDialogue: Boolean
        get() = prefs.getBoolean("continuous", true)
        set(value) {
            prefs.edit().putBoolean("continuous", value).apply()
        }

    var bluetoothScreenOff: Boolean
        get() = prefs.getBoolean("bluetooth_screen_off", true)
        set(value) {
            prefs.edit().putBoolean("bluetooth_screen_off", value).apply()
        }

    var overlayEnabled: Boolean
        get() = prefs.getBoolean("overlay", true)
        set(value) {
            prefs.edit().putBoolean("overlay", value).apply()
        }

    var interruptionEnabled: Boolean
        get() = prefs.getBoolean("interruption", true)
        set(value) {
            prefs.edit().putBoolean("interruption", value).apply()
        }

    var dialogueTimeoutSeconds: Int
        get() = prefs.getInt("timeout", 20).coerceIn(5, 120)
        set(value) {
            prefs.edit()
                .putInt("timeout", value.coerceIn(5, 120))
                .apply()
        }

    fun snapshot() = JarvisOptions(
        enabled = enabled,
        wakeWordEnabled = wakeWordEnabled,
        continuousDialogue = continuousDialogue,
        bluetoothScreenOff = bluetoothScreenOff,
        overlayEnabled = overlayEnabled,
        interruptionEnabled = interruptionEnabled,
        dialogueTimeoutMs = dialogueTimeoutSeconds * 1000L
    )
}