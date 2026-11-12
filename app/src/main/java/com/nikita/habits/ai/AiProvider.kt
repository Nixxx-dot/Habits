package com.nikita.habits.ai

/**
 * Этап 2. Вся работа с нейросетью живёт здесь.
 * Чтобы сменить провайдера (Gemini, Groq, Claude...), правится только этот пакет.
 */
interface AiProvider {
    suspend fun ask(prompt: String): String
}
