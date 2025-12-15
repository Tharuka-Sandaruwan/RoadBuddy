package com.example.roadbuddy

import android.app.Application
import android.media.MediaPlayer
import android.media.RingtoneManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class UiState(
    val driverState: DriverState = DriverState.AWAKE,
    val chatHistory: List<String> = emptyList(),
    val chatSummary: String = "",
    val lastSummarizedIndex: Int = 0,
    val isListening: Boolean = false,
    val partialSpeech: String = "",
    val driverName: String = "",
    val isModelLoading: Boolean = true,
    val isChatActive: Boolean = false // True when AI is speaking/processing - pauses drowsiness detection
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val drowsinessDetector = DrowsinessDetector(application)
    private val chatAssistant = ChatAssistant(application)
    private val voiceManager = VoiceManager(application)
    
    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    private var alarmPlayer: MediaPlayer? = null
    private var llmJob: Job? = null
    private var summarizationJob: Job? = null
    private var historyExpirationJob: Job? = null
    private var lastChatTimestamp: Long = 0L
    
    companion object {
        private const val CHAT_HISTORY_EXPIRATION_MS = 5 * 60 * 1000L // 5 minutes
        private const val MAX_HISTORY_ITEMS = 10 // Limit context window
    }
    
    private val PREFS_NAME = "RoadBuddyPrefs"
    private val KEY_DRIVER_NAME = "driver_name"

    init {
        loadDriverName()
        preloadLlmModel()
        observeDrowsiness()
        observeVoice()
    }
    
    private fun preloadLlmModel() {
        viewModelScope.launch(Dispatchers.IO) {
            chatAssistant.preloadModel()
            _uiState.value = _uiState.value.copy(isModelLoading = false)
        }
    }

    private fun loadDriverName() {
        val prefs = getApplication<Application>().getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)
        val name = prefs.getString(KEY_DRIVER_NAME, "") ?: ""
        _uiState.value = _uiState.value.copy(driverName = name)
    }

    fun saveDriverName(name: String) {
        val prefs = getApplication<Application>().getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_DRIVER_NAME, name).apply()
        _uiState.value = _uiState.value.copy(driverName = name)
    }
    
    fun speakNameSample(name: String) {
        voiceManager.speak("Hello $name, I am Road Buddy.")
    }

    private fun observeDrowsiness() {
        viewModelScope.launch {
            drowsinessDetector.driverState.collect { state ->
                // Skip drowsiness detection if chat is active (AI is speaking/processing)
                if (_uiState.value.isChatActive) {
                    return@collect
                }
                
                val oldState = _uiState.value.driverState
                _uiState.value = _uiState.value.copy(driverState = state)
                
                if (state == DriverState.SLEEPING) {
                    triggerEmergency()
                } else {
                    stopEmergency()
                    
                    // If transitioning to DROWSY, start chat
                    if (state == DriverState.DROWSY && oldState != DriverState.DROWSY) {
                        startDrowsinessChat()
                    }
                }
            }
        }
    }

    private fun startDrowsinessChat() {
        val name = _uiState.value.driverName.ifEmpty { "Driver" }
        val prompt = "The driver $name is getting drowsy. Start a conversation to keep them awake. Ask about the road, destination, or tell a joke. Be energetic."
        
        processLLMRequest(prompt, isSystemPrompt = true)
    }

    private fun observeVoice() {
        viewModelScope.launch {
            voiceManager.isListening.collect { listening ->
                _uiState.value = _uiState.value.copy(isListening = listening)
            }
        }
        
        viewModelScope.launch {
            voiceManager.speechResult.collect { text ->
                _uiState.value = _uiState.value.copy(partialSpeech = text)
            }
        }

        voiceManager.onFinalResult = { text ->
            processUserRequest(text)
        }
    }

    private fun processUserRequest(text: String) {
        if (_uiState.value.driverState == DriverState.SLEEPING) return

        // Check if chat history has expired (5 minutes of inactivity)
        val currentTime = System.currentTimeMillis()
        if (lastChatTimestamp > 0 && (currentTime - lastChatTimestamp) > CHAT_HISTORY_EXPIRATION_MS) {
            // Clear old history and summary
            _uiState.value = _uiState.value.copy(
                chatHistory = emptyList(),
                chatSummary = "",
                lastSummarizedIndex = 0
            )
        }
        lastChatTimestamp = currentTime
        
        // Schedule history expiration check
        scheduleHistoryExpiration()

        // Keep chat active while processing user input
        _uiState.value = _uiState.value.copy(isChatActive = true)
        
        // Check for goodbye intent using PromptUtils
        val isGoodbye = PromptUtils.isGoodbyeIntent(text)
        
        val currentHistory = _uiState.value.chatHistory.toMutableList()
        currentHistory.add("User: $text")
        _uiState.value = _uiState.value.copy(chatHistory = currentHistory)

        if (isGoodbye) {
            // Force end chat with a goodbye response
            handleGoodbye()
        } else {
            processLLMRequest(text, isSystemPrompt = false)
        }
    }
    
    private fun scheduleHistoryExpiration() {
        historyExpirationJob?.cancel()
        historyExpirationJob = viewModelScope.launch {
            delay(CHAT_HISTORY_EXPIRATION_MS)
            // Clear history after 5 minutes of inactivity
            if (!_uiState.value.isChatActive) {
                _uiState.value = _uiState.value.copy(
                    chatHistory = emptyList(),
                    chatSummary = "",
                    lastSummarizedIndex = 0
                )
                lastChatTimestamp = 0L
            }
        }
    }
    
    private fun handleGoodbye() {
        val goodbyeMessages = listOf(
            "Safe travels! Catch you later.",
            "Alright, drive safe! Talk soon.",
            "Okay, enjoy the ride! Bye for now.",
            "Got it! Have a great drive.",
            "No problem! Stay safe out there."
        )
        val goodbyeMessage = goodbyeMessages.random()
        
        val updatedHistory = _uiState.value.chatHistory.toMutableList()
        updatedHistory.add("Buddy: $goodbyeMessage")
        _uiState.value = _uiState.value.copy(chatHistory = updatedHistory)
        
        voiceManager.speak(goodbyeMessage, onDone = {
            // Chat ended, resume drowsiness detection
            _uiState.value = _uiState.value.copy(isChatActive = false)
        })
    }
    
    private fun processLLMRequest(input: String, isSystemPrompt: Boolean) {
        // Mark chat as active to pause drowsiness detection
        _uiState.value = _uiState.value.copy(isChatActive = true)
        lastChatTimestamp = System.currentTimeMillis()
        
        // Cancel any ongoing summarization to free up the LLM
        summarizationJob?.cancel()
        
        llmJob = viewModelScope.launch(Dispatchers.IO) {
            val name = _uiState.value.driverName.ifEmpty { "Driver" }
            val currentState = _uiState.value
            val currentHistory = currentState.chatHistory
            val currentSummary = currentState.chatSummary
            val lastIndex = currentState.lastSummarizedIndex
            
            // Only pass history that hasn't been summarized yet (plus the new input)
            // Ensure we don't crash if indices are weird
            val safeIndex = lastIndex.coerceIn(0, currentHistory.size)
            val unsummarizedHistory = currentHistory.subList(safeIndex, currentHistory.size)
            
            // If it's a system prompt (drowsiness trigger), it's not in the history yet.
            // We add it temporarily for the LLM context so it knows what to do.
            val effectiveHistory = if (isSystemPrompt) {
                unsummarizedHistory + "User: [SYSTEM_TRIGGER] $input"
            } else {
                unsummarizedHistory
            }
            
            val chatResponse = chatAssistant.generateResponse(effectiveHistory, name, currentSummary)
            val responseText = chatResponse.message
            
            // Check if we went to sleep while thinking
            if (_uiState.value.driverState == DriverState.SLEEPING) {
                _uiState.value = _uiState.value.copy(isChatActive = false)
                return@launch
            }

            val updatedHistory = _uiState.value.chatHistory.toMutableList()
            updatedHistory.add("Road Buddy: $responseText")
            _uiState.value = _uiState.value.copy(chatHistory = updatedHistory)
            
            if (!responseText.startsWith("Error:")) {
                // Continuous conversation: Listen after speaking
                voiceManager.speak(responseText, onDone = {
                    if (!chatResponse.shouldEndConversation) {
                        // Check if we reached the context limit
                        if (_uiState.value.chatHistory.size >= MAX_HISTORY_ITEMS) {
                            resetAndEngage()
                        } else {
                            startListening()
                        }
                    } else {
                        // Chat ended, resume drowsiness detection
                        _uiState.value = _uiState.value.copy(isChatActive = false)
                    }
                })
            } else {
                voiceManager.speak("I'm having trouble accessing my brain.")
                _uiState.value = _uiState.value.copy(isChatActive = false)
            }
        }
    }

    private fun resetAndEngage() {
        viewModelScope.launch(Dispatchers.IO) {
            val currentState = _uiState.value
            val fullHistory = currentState.chatHistory
            val currentSummary = currentState.chatSummary
            val name = currentState.driverName.ifEmpty { "Driver" }
            
            // 1. Summarize everything
            val finalSummary = chatAssistant.summarize(fullHistory, currentSummary)
            
            // 2. Clear history and update summary
            _uiState.value = _uiState.value.copy(
                chatHistory = emptyList(),
                chatSummary = finalSummary,
                lastSummarizedIndex = 0
            )
            
            // 3. Generate Engagement (Riddle, Question, or Joke)
            val engagementMsg = chatAssistant.generateEngagement(finalSummary, name)
            
            // 4. Add to history (start of new session)
            val newHistory = listOf("Road Buddy: $engagementMsg")
            _uiState.value = _uiState.value.copy(chatHistory = newHistory)
            
            // 5. Speak and Listen
            voiceManager.speak(engagementMsg, onDone = {
                startListening()
            })
        }
    }

    private fun triggerEmergency() {
        // Cancel LLM
        llmJob?.cancel()
        
        // Stop TTS
        voiceManager.stopSpeaking()
        
        // Play Alarm
        if (alarmPlayer == null) {
            val alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            alarmPlayer = MediaPlayer.create(getApplication(), alarmUri)
            alarmPlayer?.isLooping = true
        }
        if (alarmPlayer?.isPlaying == false) {
            alarmPlayer?.start()
        }
        
        // Shout
        val name = _uiState.value.driverName.ifEmpty { "Driver" }
        voiceManager.speak("Wake up $name!")
    }

    private fun stopEmergency() {
        if (alarmPlayer?.isPlaying == true) {
            alarmPlayer?.stop()
            alarmPlayer?.release()
            alarmPlayer = null
        }
    }

    fun startListening() {
        voiceManager.startListening()
        triggerBackgroundSummarization()
    }

    private fun triggerBackgroundSummarization() {
        val currentState = _uiState.value
        val historySize = currentState.chatHistory.size
        val lastIndex = currentState.lastSummarizedIndex
        
        // Summarize if we have at least 4 new messages since last summary
        if (historySize - lastIndex >= 4) {
            summarizationJob = viewModelScope.launch(Dispatchers.IO) {
                val newMessages = currentState.chatHistory.subList(lastIndex, historySize)
                val currentSummary = currentState.chatSummary
                
                val newSummary = chatAssistant.summarize(newMessages, currentSummary)
                
                // Update state only if history hasn't been cleared in the meantime
                if (_uiState.value.chatHistory.size >= historySize) {
                    _uiState.value = _uiState.value.copy(
                        chatSummary = newSummary,
                        lastSummarizedIndex = historySize
                    )
                }
            }
        }
    }
    
    fun getDrowsinessDetector(): DrowsinessDetector = drowsinessDetector

    override fun onCleared() {
        super.onCleared()
        historyExpirationJob?.cancel()
        drowsinessDetector.close()
        chatAssistant.close()
        voiceManager.shutdown()
        stopEmergency()
    }
}
