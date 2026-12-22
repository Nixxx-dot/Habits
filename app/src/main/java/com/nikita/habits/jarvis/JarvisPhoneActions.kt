package com.nikita.habits.jarvis

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.BatteryManager
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.view.KeyEvent

class JarvisPhoneActions(context: Context) {

    private val app = context.applicationContext

    private val audio =
        app.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val keyguard =
        app.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager

    fun execute(command: JarvisCommand): String? {

        return try {
            when (command) {

                JarvisCommand.VOLUME_UP -> {
                    volume(AudioManager.ADJUST_RAISE)
                    "Громче."
                }

                JarvisCommand.VOLUME_DOWN -> {
                    volume(AudioManager.ADJUST_LOWER)
                    "Тише."
                }

                JarvisCommand.MUSIC_PLAY ->
                    media(KeyEvent.KEYCODE_MEDIA_PLAY)

                JarvisCommand.MUSIC_PAUSE ->
                    media(KeyEvent.KEYCODE_MEDIA_PAUSE)

                JarvisCommand.MUSIC_NEXT ->
                    media(KeyEvent.KEYCODE_MEDIA_NEXT)

                JarvisCommand.MUSIC_PREVIOUS ->
                    media(KeyEvent.KEYCODE_MEDIA_PREVIOUS)

                JarvisCommand.OPEN_SETTINGS ->
                    open(Settings.ACTION_SETTINGS)

                JarvisCommand.OPEN_WIFI ->
                    open(Settings.ACTION_WIFI_SETTINGS)

                JarvisCommand.OPEN_BLUETOOTH ->
                    open(Settings.ACTION_BLUETOOTH_SETTINGS)

                JarvisCommand.OPEN_CAMERA ->
                    open(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)

                JarvisCommand.OPEN_ALARMS ->
                    open(AlarmClock.ACTION_SHOW_ALARMS)

                JarvisCommand.BATTERY_LEVEL ->
                    battery()

                else -> null
            }

        } catch (_: SecurityException) {
            "Система ограничивает это действие."
        } catch (_: Exception) {
            "Не удалось выполнить команду."
        }
    }

    private fun volume(direction: Int) {
        audio.adjustStreamVolume(
            AudioManager.STREAM_MUSIC,
            direction,
            0
        )
    }

    private fun media(code: Int): String {

        audio.dispatchMediaKeyEvent(
            KeyEvent(KeyEvent.ACTION_DOWN, code)
        )

        audio.dispatchMediaKeyEvent(
            KeyEvent(KeyEvent.ACTION_UP, code)
        )

        return "Команда отправлена плееру."
    }

    private fun open(action: String): String {

        if (keyguard.isDeviceLocked) {
            return "Сначала разблокируй телефон."
        }

        val intent = Intent(action).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        app.startActivity(intent)

        return "Запрос на открытие отправлен."
    }

    private fun battery(): String {

        val manager =
            app.getSystemService(Context.BATTERY_SERVICE)
                as BatteryManager

        val level = manager.getIntProperty(
            BatteryManager.BATTERY_PROPERTY_CAPACITY
        )

        return if (level in 0..100) {
            "Уровень заряда — $level процентов."
        } else {
            "Не удалось определить заряд батареи."
        }
    }
}