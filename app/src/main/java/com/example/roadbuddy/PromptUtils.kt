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

    fun getSystemPrompt(driverName: String, history: List<String>, summary: String = ""): String {
        val maxHistory = 6 // Reduced since we have summary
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
            "(No recent messages)"
        }
        
        val summaryText = if (summary.isNotEmpty()) {
            "SUMMARY OF PAST CONVERSATION:\n$summary\n"
        } else {
            ""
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
            
            $summaryText
            PREVIOUS CONVERSATION:
            $historyText
            
            TASK: $specificTask
            
            DRIVER JUST SAID: $currentInput
            
            Your response:
            <end_of_turn>
            <start_of_turn>model
        """.trimIndent()
    }

    fun getSummarizationPrompt(currentSummary: String, newMessages: List<String>): String {
        val messagesText = newMessages.joinToString("\n") { it }
        val summaryContext = if (currentSummary.isNotEmpty()) "PREVIOUS SUMMARY:\n$currentSummary\n" else ""
        
        return """
            <start_of_turn>user
            Summarize the following conversation updates into a concise paragraph (2-3 sentences).
            Focus on key facts, names, and topics discussed.
            
            $summaryContext
            NEW MESSAGES:
            $messagesText
            
            UPDATED SUMMARY:
            <end_of_turn>
            <start_of_turn>model
        """.trimIndent()
    }

    fun getEngagementPrompt(summary: String, driverName: String): String {
        val summaryContext = if (summary.isNotEmpty()) "CONTEXT FROM PREVIOUS CHAT:\n$summary\n" else ""
        
        return """
            <start_of_turn>user
            You are Road Buddy, a co-passenger. The previous conversation has ended, and you want to start a fresh topic to keep the driver, $driverName, awake and entertained.
            
            $summaryContext
            
            TASK: Randomly select ONE of the following actions and generate a short, engaging message (1-2 sentences):
            1. Ask a fun riddle (and wait for the answer).
            2. Ask a personal question related to the previous context/summary.
            3. Tell a short, funny joke.
            
            Do not say "Here is a riddle" or "I will tell a joke". Just say the riddle, question, or joke directly and naturally.
            
            Your response:
            <end_of_turn>
            <start_of_turn>model
        """.trimIndent()
    }
}
