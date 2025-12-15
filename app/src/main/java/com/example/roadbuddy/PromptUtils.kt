package com.example.roadbuddy

object PromptUtils {

    private val DROWSINESS_TOPICS = listOf(
        "Ask a weird 'would you rather' question.",
        "Tell a short riddle or setup a joke, but ask the driver to guess the answer first.",
        "Ask about the scenery around them.",
        "Ask what they are excited about today.",
        "Give a quick fun fact and ask a related question.",
        "Ask about their favorite music.",
        "Ask where they are heading.",
        "Ask if they prefer coffee or tea and why.",
        "Challenge them to a simple mental math question."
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
            You are Road Buddy, a smart, witty, and caring passenger in the car with $driverName.
            
            CONTEXT:
            - You are in a moving vehicle.
            - The driver might be tired.
            - Your goal is to keep them alert and engaged.
            
            STRICT RULES:
            1. MAX OUTPUT: 2 sentences or 25 words. Keep it short.
            2. NO EMOJIS. NO MARKDOWN. Plain text only (for TTS).
            3. If the driver says "bye", "I'm good", "stop", or indicates they are done, start your response with [END_CHAT] followed by a goodbye message.
            4. Be spontaneous. Do not repeat phrases.
            5. Unless ending the chat, ALWAYS ask a question to keep the driver engaged.
            6. If telling a joke or riddle, DO NOT give the answer immediately. Ask the driver to guess.
            
            CHAT HISTORY:
            $historyText
            
            CURRENT TASK: $specificTask
            
            CURRENT INPUT: $currentInput
            <end_of_turn>
            <start_of_turn>model
        """.trimIndent()
    }
}
