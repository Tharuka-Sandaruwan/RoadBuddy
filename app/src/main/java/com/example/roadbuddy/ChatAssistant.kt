package com.example.roadbuddy

import android.content.Context
import android.util.Log
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

class ChatAssistant(val context: Context) {

    private var llmInference: LlmInference? = null
    private val _isBusy = AtomicBoolean(false)
    val isBusy: Boolean
        get() = _isBusy.get()

    companion object {
        private const val TAG = "ChatAssistant"
        private const val MODEL_PATH = "/data/local/tmp/gemma3-1b-it-int4.litertlm"
        private const val MAX_TOKENS = 1024
        private const val TEMPERATURE = 0.5f
        private const val TOP_K = 40
    }

    init {
        // Do not initialize in init block to avoid crashing the app on startup if model is bad
        // initializeLlm() 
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
            Log.d(TAG, "LlmInference initialized successfully")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize LLM Inference", e)
        } catch (e: Error) {
             Log.e(TAG, "Critical Native Error initializing LLM Inference", e)
        }
    }

    suspend fun generateResponse(userMessage: String, driverName: String): String = withContext(Dispatchers.IO) {
        if (_isBusy.getAndSet(true)) {
            return@withContext "I'm thinking, please wait."
        }

        try {
            if (llmInference == null) {
                Log.d(TAG, "LLM Inference is null, attempting to initialize...")
                initializeLlm()
                if (llmInference == null) {
                    val modelFile = File(MODEL_PATH)
                    val errorMsg = if (modelFile.exists()) {
                        "Error: AI Brain initialization failed. Model file exists (${modelFile.length()} bytes) but could not be loaded. Check logcat for 'MediaPipeException'."
                    } else {
                        "Error: AI Brain not found. File does not exist at $MODEL_PATH."
                    }
                    return@withContext errorMsg
                }
            }

            // Custom Instruction Set for Gemma 3
            val systemPrompt = """
                <start_of_turn>user
                You are Road Buddy, an advanced AI driving assistant. You are speaking to $driverName.
                
                Instructions:
                1. Keep answers extremely short (max 2 sentences).
                2. Do not use markdown, emojis, or special characters (output is for Text-to-Speech).
                3. Prioritize driving safety above all else.
                4. If asked about navigation, simulate checking GPS and give a realistic brief response.
                5. Be conversational but efficient.
                
                User Message: $userMessage<end_of_turn>
                <start_of_turn>model
            """.trimIndent()

            // Note: The generateResponse method might be blocking, so we run it in Dispatchers.IO
            val response = llmInference?.generateResponse(systemPrompt) ?: "I couldn't think of a response."
            return@withContext response

        } catch (e: Exception) {
            Log.e(TAG, "Error generating response", e)
            return@withContext "Sorry, I had a brain freeze."
        } finally {
            _isBusy.set(false)
        }
    }
    
    fun close() {
        // LlmInference doesn't seem to have a close method in some versions, 
        // but if it does, we should call it. 
        // Checking documentation... usually it's good practice to null it out.
        llmInference = null
    }
}
