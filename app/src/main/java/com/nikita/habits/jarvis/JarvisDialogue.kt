package com.nikita.habits.jarvis

import android.os.SystemClock

class JarvisDialogue(
    private val clock: () -> Long = { SystemClock.elapsedRealtime() }
) {

    var state: JarvisState = JarvisState.DISABLED
        private set

    var sessionId: Long = 0L
        private set

    private var options = JarvisOptions()
    private var environment = JarvisEnvironment()
    private var deadline = Long.MAX_VALUE

    private fun allowed(): Boolean =
        JarvisPolicy.canListen(options, environment)

    private fun invalidate() {
        sessionId++
        deadline = Long.MAX_VALUE
    }

    private fun idle() {
        invalidate()

        state = when {
            !options.enabled -> JarvisState.DISABLED
            !allowed() -> JarvisState.PAUSED
            options.wakeWordEnabled -> JarvisState.WAITING
            else -> JarvisState.PAUSED
        }
    }

    fun update(
        newOptions: JarvisOptions,
        newEnvironment: JarvisEnvironment
    ) {
        val oldOptions = options
        val oldEnvironment = environment

        options = newOptions
        environment = newEnvironment

        if (!allowed()) {
            idle()
            return
        }

        if (
            state == JarvisState.DISABLED ||
            state == JarvisState.PAUSED ||
            oldOptions.wakeWordEnabled != options.wakeWordEnabled ||
            oldEnvironment.audioRoute != environment.audioRoute
        ) {
            idle()
        }
    }

    fun wakeWordDetected(): Boolean {
        if (!allowed()) return false
        if (!options.wakeWordEnabled) return false
        if (state != JarvisState.WAITING) return false

        return beginDialogue()
    }

    fun beginDialogue(): Boolean {
        if (!allowed()) return false

        invalidate()
        listen()

        return true
    }

    private fun listen() {
        state = JarvisState.LISTENING
        deadline = clock() + options.dialogueTimeoutMs
    }

    fun speechStarted(): Boolean {
        if (!allowed()) return false

        if (
            state == JarvisState.SPEAKING &&
            options.interruptionEnabled
        ) {
            invalidate()
            listen()
        }

        if (state != JarvisState.LISTENING) return false

        deadline = Long.MAX_VALUE
        return true
    }

    fun speechFinished(): Long? {
        if (!allowed()) return null
        if (state != JarvisState.LISTENING) return null

        state = JarvisState.RECOGNIZING
        deadline = Long.MAX_VALUE
        return sessionId
    }

    fun recognized(id: Long): Boolean {
        if (!valid(id)) return false
        if (state != JarvisState.RECOGNIZING) return false

        state = JarvisState.THINKING
        return true
    }

    fun responseReady(id: Long): Boolean {
        if (!valid(id)) return false
        if (state != JarvisState.THINKING) return false

        state = JarvisState.SPEAKING
        return true
    }

    fun responseFinished(id: Long) {
        if (!valid(id)) return
        if (state != JarvisState.SPEAKING) return

        if (options.continuousDialogue) {
            listen()
        } else {
            idle()
        }
    }

    fun recognitionFailed(id: Long) {
        if (!valid(id)) return
        if (state != JarvisState.RECOGNIZING) return

        listen()
    }

    fun fail(id: Long) {
        if (!valid(id)) return

        invalidate()
        state = JarvisState.ERROR
    }

    fun retry() {
        idle()
    }

    fun endDialogue() {
        idle()
    }

    fun tick() {
        if (!allowed()) {
            if (
                state != JarvisState.DISABLED &&
                state != JarvisState.PAUSED
            ) {
                idle()
            }
            return
        }

        if (
            state == JarvisState.LISTENING &&
            clock() >= deadline
        ) {
            idle()
        }
    }

    fun valid(id: Long): Boolean {
        return id == sessionId && allowed()
    }
}