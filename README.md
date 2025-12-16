# Road Buddy (Offline AI Driver Assistant)

## Overview
Road Buddy is an offline AI driver assistant designed for the Google Pixel 8 (Tensor G3). It uses MediaPipe for face landmark detection (drowsiness monitoring) and on-device LLM (Gemma 3 1B) for conversational assistance.

## Key Features
*   **Drowsiness Detection**: Real-time monitoring of driver fatigue using face landmarks (blinks, yawns).
*   **Offline Conversational AI**: Powered by Gemma 3 1B for low-latency, private interactions.
*   **Smart Context Management**: 
    *   **Background Summarization**: Automatically summarizes conversations during pauses to maintain context without exceeding token limits.
    *   **Proactive Engagement**: When the conversation history fills up, the assistant summarizes the chat, resets the memory, and proactively starts a new topic (Riddle, Joke, or Personal Question) to keep the driver alert.
*   **Voice Interaction**: Hands-free operation with Speech-to-Text and Text-to-Speech.

## Setup Instructions

### 1. Download Models
You need to download the following models manually.

*   **Gemma 3 1B (Int4) Model**:
    *   Download `gemma3-1b-it-int4.litertlm` from Hugging Face or Google AI Studio.
    *   **Important**: Push this file to `/data/local/tmp/` to avoid Scoped Storage issues.

*   **Face Landmarker Task**:
    *   Download `face_landmarker.task` from [MediaPipe Solutions](https://developers.google.com/mediapipe/solutions/vision/face_landmarker/index#models).
    *   Place this file in `app/src/main/assets/`.

### 2. Push Model to Device
Use ADB to push the model to the temporary directory which is accessible by the app without special permissions:

```bash
adb push path/to/your/gemma3-1b-it-int4.litertlm /data/local/tmp/
```

### 3. Build and Run
1.  Open the project in Android Studio.
2.  Sync Gradle with the project.
3.  Select your connected Google Pixel 8 device.
4.  Build and Run the application.

### 4. Permissions
On the first launch, grant the following permissions:
*   **Camera**: Required for drowsiness detection.
*   **Microphone**: Required for voice interaction.

## Architecture
*   **Module A (Eyes)**: `DrowsinessDetector.kt` - Uses MediaPipe Face Landmarker to detect blinks and yawns.
*   **Module B (Brain)**: `ChatAssistant.kt` - Uses MediaPipe LLM Inference API with Gemma 3 1B. Handles response generation and conversation summarization.
*   **Module C (Ears & Voice)**: `VoiceManager.kt` - Handles Speech-to-Text and Text-to-Speech.
*   **Traffic Cop**: `MainViewModel.kt` - Orchestrates modules, manages application state, and implements the "Reset and Engage" strategy for continuous conversation.
*   **UI**: Jetpack Compose with CameraX preview and HUD.

## Requirements
*   **Device**: Google Pixel 8 (or device with powerful GPU/NPU).
*   **Android Version**: Android 8.0 (API 26) minimum, Android 14 (API 34) target.
*   **RAM**: 8GB+ recommended for LLM inference.
