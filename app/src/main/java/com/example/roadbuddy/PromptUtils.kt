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
    
    // Explicit list of goodbye phrases for accurate detection
    private val GOODBYE_PHRASES = listOf(
        "bye", "goodbye", "bye bye", "bye for now", "see you", "later",
        "that's all", "thats all", "i'm done", "im done", "stop", "stop talking",
        "enough", "no more", "i'm good", "im good", "thanks bye", "thank you bye",
        "okay bye", "ok bye", "gotta go", "got to go", "leave me alone",
        "shut up", "be quiet", "quiet", "stop chatting", "end chat",
        "no thanks", "not now", "maybe later", "talk later", "catch you later"
    )
    
    fun isGoodbyeIntent(message: String): Boolean {
        val lowerMessage = message.lowercase().trim()
        return GOODBYE_PHRASES.any { phrase -> 
            lowerMessage == phrase || 
            lowerMessage.startsWith("$phrase ") ||
            lowerMessage.endsWith(" $phrase") ||
            lowerMessage.contains(" $phrase ") ||
            lowerMessage.contains("$phrase,") ||
            lowerMessage.contains("$phrase.")
        }
    }

    fun getSystemPrompt(driverName: String, history: List<String>): String {
        val maxHistory = 8 // Keep last 4 turns (User + AI) for better context
        val recentHistory = history.takeLast(maxHistory)
        
        // The last message in the list is the current input we need to respond to
        val currentInput = recentHistory.lastOrNull() ?: ""
        val previousHistory = recentHistory.dropLast(1)
        
        // Detect if this is a system-triggered drowsiness message or user input
        val isDrowsinessTrigger = currentInput.contains("getting drowsy", ignoreCase = true) || 
                                  currentInput.contains("wake up", ignoreCase = true) ||
                                  currentInput.contains("[SYSTEM_TRIGGER]", ignoreCase = true)

        val specificTask = if (isDrowsinessTrigger) {
            "The driver is drowsy. Wake them up! ${DROWSINESS_TOPICS.random()}"
        } else {
            "Continue the conversation naturally. Answer their question if they asked one, then ask a follow-up question about the same topic."
        }
        
        val historyText = if (previousHistory.isNotEmpty()) {
            previousHistory.joinToString("\n") { it }
        } else {
            "(No previous messages)"
        }

        return """
            <start_of_turn>user
            You are Buddy, a friendly co-passenger chatting with $driverName who is driving.
            
            PERSONALITY: Warm, curious, like a close friend. Casual and relaxed.
            
            CRITICAL RULES:
            1. SHORT responses only: 1-2 sentences.
            2. Plain text only. No emojis.
            3. If they ask you a question, ANSWER it first, then ask a related follow-up question.
            4. Stay on the same topic they are discussing. Build on what they said.
            5. GOODBYE DETECTION: If they say bye, goodbye, stop, enough, later, gotta go, I'm done, or anything suggesting they want to end the chat, you MUST start your response with [END_CHAT] followed by a friendly goodbye like "Safe travels!" or "Catch you later!"
            
            PREVIOUS CONVERSATION:
            $historyText
            
            TASK: $specificTask
            
            DRIVER JUST SAID: $currentInput
            
            Your response:
            <end_of_turn>
            <start_of_turn>model
        """.trimIndent()
    }
}
