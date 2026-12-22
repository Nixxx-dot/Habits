package com.nikita.habits.jarvis

enum class JarvisState {
    DISABLED,
    WAITING,
    LISTENING,
    RECOGNIZING,
    THINKING,
    SPEAKING,
    PAUSED,
    ERROR
}

enum class JarvisAudioRoute {
    DEVICE,
    BLUETOOTH,
    WIRED,
    UNKNOWN
}

data class JarvisEnvironment(
    val screenOn: Boolean = true,
    val bluetoothConnected: Boolean = false,
    val audioRoute: JarvisAudioRoute = JarvisAudioRoute.UNKNOWN,
    val microphoneGranted: Boolean = false,
    val callInProgress: Boolean = false,
    val microphoneMuted: Boolean = false
)

data class JarvisOptions(
    val enabled: Boolean = false,
    val wakeWordEnabled: Boolean = true,
    val continuousDialogue: Boolean = true,
    val bluetoothScreenOff: Boolean = true,
    val overlayEnabled: Boolean = true,
    val interruptionEnabled: Boolean = true,
    val dialogueTimeoutMs: Long = 20_000L
)

object JarvisPolicy {

    fun canListen(
        options: JarvisOptions,
        environment: JarvisEnvironment
    ): Boolean {

        if (!options.enabled) return false
        if (!environment.microphoneGranted) return false
        if (environment.microphoneMuted) return false
        if (environment.callInProgress) return false

        if (environment.screenOn) return true

        return options.bluetoothScreenOff &&
            environment.bluetoothConnected &&
            environment.audioRoute == JarvisAudioRoute.BLUETOOTH
    }

    fun canShowOverlay(
        options: JarvisOptions,
        environment: JarvisEnvironment
    ): Boolean {
        return options.enabled &&
            options.overlayEnabled &&
            environment.screenOn
    }
}