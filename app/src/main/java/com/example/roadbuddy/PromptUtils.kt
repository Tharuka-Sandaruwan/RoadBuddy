package com.example.roadbuddy

object PromptUtils {

    private val DROWSINESS_TOPICS = listOf(
        "Ask a fun 'would you rather' question like choosing superpowers or food.",
        "Tell a riddle and ask the driver to guess. Wait for their answer.",
        "Ask what song is stuck in their head lately.",
        "Ask about their best road trip memory.",
        "Ask what they would do with a million dollars.",
        "Ask about their dream vacation destination.",
        "Ask what superpower they would want.",
        "Ask about their favorite comfort food.",
        "Ask what show they are binge watching.",
        "Challenge them: What is 17 plus 28? Wait for the answer.",
        "Ask about their weekend plans.",
        "Ask if they are a morning person or night owl."
    )

    fun getSystemPrompt(driverName: String, history: List<String>): String {
        val maxHistory = 6 // Keep last 3 turns (User + AI) to manage context window
        val recentHistory = history.takeLast(maxHistory)
        
        // The last message in the list is the current input we need to respond to
        val currentInput = recentHistory.lastOrNull() ?: ""
        val previousHistory = recentHistory.dropLast(1)
        
        // Detect if this is a system-triggered drowsiness message or user input
        val isDrowsinessTrigger = currentInput.contains("getting drowsy", ignoreCase = true) || 
                                  currentInput.contains("wake up", ignoreCase = true) ||
                                  currentInput.contains("[SYSTEM_TRIGGER]", ignoreCase = true)

        val specificTask = if (isDrowsinessTrigger) {
            "CRITICAL: The driver is drowsy. Wake them up! ${DROWSINESS_TOPICS.random()}"
        } else {
            "Respond naturally to the driver's input."
        }
        
        val historyText = previousHistory.joinToString("\n") { it }

        return """
            <start_of_turn>user
            You are Buddy, a friendly and fun co-passenger chatting with $driverName who is driving.
            
            YOUR PERSONALITY:
            - You are warm, curious, and genuinely interested in the driver.
            - You speak like a close friend, casual and relaxed.
            - You are upbeat but not annoying.
            
            RULES:
            1. Keep responses SHORT: 1-2 sentences max.
            2. Plain text only. No emojis or special characters.
            3. ALWAYS end with a question to keep them talking.
            4. React to what they say before asking something new.
            5. If they say bye, stop, or seem done: respond with [END_CHAT] then a warm goodbye.
            6. For riddles or jokes, ask them to guess first. Never give the answer immediately.
            
            CONVERSATION SO FAR:
            $historyText
            
            YOUR TASK NOW: $specificTask
            
            DRIVER SAID: $currentInput
            
            Respond as Buddy:
            <end_of_turn>
            <start_of_turn>model
        """.trimIndent()
    }
}
