package com.example.roadbuddy

import android.content.Context
import android.util.Log
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

data class ChatResponse(val message: String, val shouldEndConversation: Boolean)

class ChatAssistant(val context: Context) {

    private var llmInference: LlmInference? = null
    private val _isBusy = AtomicBoolean(false)
    val isBusy: Boolean
        get() = _isBusy.get()
    
    private val _isReady = AtomicBoolean(false)
    val isReady: Boolean
        get() = _isReady.get()

    companion object {
        private const val TAG = "ChatAssistant"
        private const val MODEL_PATH = "/data/local/tmp/gemma3-1b-it-int4.litertlm"
        private const val MAX_TOKENS = 1024 // Increased to accommodate system prompt + output. Controls total context size.
        private const val TEMPERATURE = 0.7f // Increased slightly for more variety
        private const val TOP_K = 40
    }

    init {
        // Pre-load the model on startup for instant responses
    }

    private fun initializeLlm() {
        val modelFile = File(MODEL_PATH)
        if (!modelFile.exists()) {
            Log.e(TAG, "Model file not found at $MODEL_PATH")
            return
        }
        
        Log.d(TAG, "Model file found at $MODEL_PATH. Size: ${modelFile.length()} bytes")

        val options = LlmInference.LlmInferenceOptions.builder()
            .setModelPath(MODEL_PATH)
            .setMaxTokens(MAX_TOKENS)
            .build()

        try {
            Log.d(TAG, "Initializing LlmInference...")
            // Try-catch block specifically for the native crash that might happen
            llmInference = LlmInference.createFromOptions(context, options)
            _isReady.set(true)
            Log.d(TAG, "LlmInference initialized successfully")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize LLM Inference", e)
            _isReady.set(false)
        } catch (e: Error) {
             Log.e(TAG, "Critical Native Error initializing LLM Inference", e)
             _isReady.set(false)
        }
    }
    
    /**
     * Call this at app startup to pre-load the model.
     * This ensures instant responses when chat is needed.
     */
    suspend fun preloadModel() = withContext(Dispatchers.IO) {
        if (llmInference == null) {
            Log.d(TAG, "Pre-loading LLM model...")
            initializeLlm()
        }
    }

    suspend fun summarize(history: List<String>, currentSummary: String): String = withContext(Dispatchers.IO) {
        if (_isBusy.getAndSet(true)) {
            Log.d(TAG, "Skipping summarization, LLM is busy.")
            return@withContext currentSummary
        }

        try {
            if (llmInference == null) {
                initializeLlm()
            }
            
            if (llmInference == null) {
                return@withContext currentSummary
            }

            val prompt = PromptUtils.getSummarizationPrompt(currentSummary, history)
            val response = llmInference?.generateResponse(prompt) ?: currentSummary
            
            Log.d(TAG, "Summarization complete: $response")
            return@withContext response
        } catch (e: Exception) {
            Log.e(TAG, "Summarization failed", e)
            return@withContext currentSummary
        } finally {
            _isBusy.set(false)
        }
    }

    suspend fun generateResponse(chatHistory: List<String>, driverName: String, summary: String = ""): ChatResponse = withContext(Dispatchers.IO) {
        if (_isBusy.getAndSet(true)) {
            return@withContext ChatResponse("One moment.", false)
        }

        try {
            if (llmInference == null) {
                Log.d(TAG, "LLM Inference is null, attempting to initialize...")
                initializeLlm()
                if (llmInference == null) {
                    return@withContext ChatResponse("Error: AI Brain not ready.", false)
                }
            }

            // Use PromptUtils to generate the system prompt with history
            val systemPrompt = PromptUtils.getSystemPrompt(driverName, chatHistory, summary)

            var rawResponse = llmInference?.generateResponse(systemPrompt) ?: "I'm here."
            
            var shouldEnd = false
            if (rawResponse.contains("[END_CHAT]")) {
                shouldEnd = true
                rawResponse = rawResponse.replace("[END_CHAT]", "")
            }
            
            // Post-processing to remove emojis and markdown
            // Remove characters that are not letters, numbers, punctuation, or whitespace
            var response = rawResponse.replace(Regex("[^\\p{L}\\p{N}\\p{P}\\s]"), "")
            response = response.replace("*", "").trim()
            
            return@withContext ChatResponse(response, shouldEnd)

        } catch (e: Exception) {
            Log.e(TAG, "Error generating response", e)
            return@withContext ChatResponse("Sorry, I had a brain freeze.", false)
        } finally {
            _isBusy.set(false)
        }
    }
    
    suspend fun generateEngagement(summary: String, driverName: String): String = withContext(Dispatchers.IO) {
        if (_isBusy.getAndSet(true)) {
            return@withContext ""
        }

        try {
            if (llmInference == null) {
                initializeLlm()
            }
            
            if (llmInference == null) {
                return@withContext "Hey $driverName, tell me about your day."
            }

            val prompt = PromptUtils.getEngagementPrompt(summary, driverName)
            val response = llmInference?.generateResponse(prompt) ?: "What's on your mind?"
            
            Log.d(TAG, "Engagement generated: $response")
            return@withContext response
        } catch (e: Exception) {
            Log.e(TAG, "Engagement generation failed", e)
            return@withContext "Stay alert, $driverName!"
        } finally {
            _isBusy.set(false)
        }
    }

    fun close() {
        Log.d(TAG, "Closing ChatAssistant and releasing LLM resources...")
        try {
            llmInference?.close()
        } catch (e: Exception) {
            Log.e(TAG, "Error closing LlmInference", e)
        } catch (e: Error) {
            Log.e(TAG, "Native error closing LlmInference", e)
        } finally {
            llmInference = null
            _isReady.set(false)
            _isBusy.set(false)
            Log.d(TAG, "ChatAssistant closed")
        }
    }
}


