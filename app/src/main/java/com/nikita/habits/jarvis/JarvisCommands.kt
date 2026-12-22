package com.nikita.habits.jarvis

import java.util.Locale

enum class JarvisCommand {
    STOP_DIALOGUE,
    STOP_SPEAKING,
    VOLUME_UP,
    VOLUME_DOWN,
    MUSIC_PLAY,
    MUSIC_PAUSE,
    MUSIC_NEXT,
    MUSIC_PREVIOUS,
    OPEN_SETTINGS,
    OPEN_WIFI,
    OPEN_BLUETOOTH,
    OPEN_CAMERA,
    OPEN_ALARMS,
    BATTERY_LEVEL,
    UNKNOWN
}

object JarvisCommands {

    fun normalize(text: String): String {
        return text
            .lowercase(Locale.ROOT)
            .replace('ё', 'е')
            .replace(Regex("[^а-яa-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .removePrefix("джарвис ")
            .trim()
    }

    fun parse(text: String): JarvisCommand {

        return when (normalize(text)) {

            "хватит",
            "закончи диалог",
            "заверши диалог",
            "на этом все",
            "можешь отдыхать",
            "отбой" ->
                JarvisCommand.STOP_DIALOGUE

            "замолчи",
            "хватит говорить",
            "останови озвучку" ->
                JarvisCommand.STOP_SPEAKING

            "громче",
            "прибавь громкость",
            "увеличь громкость" ->
                JarvisCommand.VOLUME_UP

            "тише",
            "убавь громкость",
            "уменьши громкость" ->
                JarvisCommand.VOLUME_DOWN

            "включи музыку",
            "продолжи музыку",
            "возобнови музыку" ->
                JarvisCommand.MUSIC_PLAY

            "пауза",
            "поставь музыку на паузу",
            "останови музыку" ->
                JarvisCommand.MUSIC_PAUSE

            "следующий трек",
            "следующая песня",
            "переключи музыку" ->
                JarvisCommand.MUSIC_NEXT

            "предыдущий трек",
            "предыдущая песня" ->
                JarvisCommand.MUSIC_PREVIOUS

            "открой настройки" ->
                JarvisCommand.OPEN_SETTINGS

            "открой настройки вай фай",
            "открой вай фай",
            "открой wifi" ->
                JarvisCommand.OPEN_WIFI

            "открой блютуз",
            "открой bluetooth" ->
                JarvisCommand.OPEN_BLUETOOTH

            "открой камеру",
            "запусти камеру" ->
                JarvisCommand.OPEN_CAMERA

            "открой будильник",
            "открой будильники" ->
                JarvisCommand.OPEN_ALARMS

            "сколько зарядки",
            "сколько осталось зарядки",
            "какой заряд батареи",
            "заряд телефона" ->
                JarvisCommand.BATTERY_LEVEL

            else -> JarvisCommand.UNKNOWN
        }
    }
}