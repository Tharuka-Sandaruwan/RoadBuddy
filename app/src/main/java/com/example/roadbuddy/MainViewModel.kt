package com.example.roadbuddy

import android.app.Application
import android.media.MediaPlayer
import android.media.RingtoneManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class UiState(
    val driverState: DriverState = DriverState.AWAKE,
    val chatHistory: List<String> = emptyList(),
    val isListening: Boolean = false,
    val partialSpeech: String = ""
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val drowsinessDetector = DrowsinessDetector(application)
    private val chatAssistant = ChatAssistant(application)
    private val voiceManager = VoiceManager(application)
    
    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    private var alarmPlayer: MediaPlayer? = null
    private var llmJob: Job? = null

    init {
        observeDrowsiness()
        observeVoice()
    }

    private fun observeDrowsiness() {
        viewModelScope.launch {
            drowsinessDetector.driverState.collect { state ->
                _uiState.value = _uiState.value.copy(driverState = state)
                
                if (state == DriverState.SLEEPING) {
                    triggerEmergency()
                } else {
                    stopEmergency()
                }
            }
        }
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

        val currentHistory = _uiState.value.chatHistory.toMutableList()
        currentHistory.add("User: $text")
        _uiState.value = _uiState.value.copy(chatHistory = currentHistory)

        llmJob = viewModelScope.launch(Dispatchers.IO) {
            val response = chatAssistant.generateResponse(text, "Driver") // Assuming driver name is "Driver" for now
            
            // Check if we went to sleep while thinking
            if (_uiState.value.driverState == DriverState.SLEEPING) return@launch

            val updatedHistory = _uiState.value.chatHistory.toMutableList()
            updatedHistory.add("Road Buddy: $response")
            _uiState.value = _uiState.value.copy(chatHistory = updatedHistory)
            
            // Only speak if it's not an error message about missing files, to avoid annoyance
            if (!response.startsWith("Error:")) {
                voiceManager.speak(response)
            } else {
                // Maybe speak a shorter error
                voiceManager.speak("I'm having trouble accessing my brain.")
            }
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
        voiceManager.speak("Wake up Driver!")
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
    }
    
    fun getDrowsinessDetector(): DrowsinessDetector = drowsinessDetector

    override fun onCleared() {
        super.onCleared()
        drowsinessDetector.close()
        chatAssistant.close()
        voiceManager.shutdown()
        stopEmergency()
    }
}
