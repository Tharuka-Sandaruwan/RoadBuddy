package com.example.roadbuddy

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.ImageProxy
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarkerResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Optional

enum class DriverState {
    AWAKE, DROWSY, SLEEPING
}

class DrowsinessDetector(val context: Context) {

    private var faceLandmarker: FaceLandmarker? = null
    private val _driverState = MutableStateFlow(DriverState.AWAKE)
    val driverState: StateFlow<DriverState> = _driverState.asStateFlow()

    // Tracking variables
    private var eyesClosedStartTime: Long = 0
    private var yawnStartTime: Long = 0
    private var isEyesClosed = false
    private var isYawning = false

    companion object {
        private const val TAG = "DrowsinessDetector"
        private const val BLINK_THRESHOLD = 0.6f
        private const val MICROSLEEP_THRESHOLD_MS = 1500L // 1.5 seconds
        private const val YAWN_THRESHOLD = 0.5f
        private const val YAWN_DURATION_MS = 3000L // 3 seconds
        
        // Blendshape indices
        private const val INDEX_EYE_BLINK_LEFT = 9
        private const val INDEX_EYE_BLINK_RIGHT = 10
        private const val INDEX_JAW_OPEN = 52
    }

    init {
        setupFaceLandmarker()
    }

    private fun setupFaceLandmarker() {
        val baseOptions = BaseOptions.builder()
            .setDelegate(Delegate.GPU)
            .setModelAssetPath("face_landmarker.task")
            .build()

        val options = FaceLandmarker.FaceLandmarkerOptions.builder()
            .setBaseOptions(baseOptions)
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setOutputFaceBlendshapes(true)
            .setResultListener(this::processResult)
            .setErrorListener { error -> Log.e(TAG, "Face Landmarker error: ${error.message}") }
            .build()

        try {
            faceLandmarker = FaceLandmarker.createFromOptions(context, options)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize FaceLandmarker", e)
        }
    }

    fun detect(imageProxy: ImageProxy) {
        if (faceLandmarker == null) {
            imageProxy.close()
            return
        }

        val frameTime = SystemClock.uptimeMillis()
        
        // Convert ImageProxy to MPImage
        // Note: For optimal performance with GPU delegate, we should ideally use MediaPipe's image creation from texture or similar,
        // but Bitmap conversion is the standard fallback. 
        // However, ImageProxy usually gives YUV. MediaPipe supports ByteBuffer or Bitmap.
        // For simplicity in this snippet, we'll convert to Bitmap. 
        // In a production app, we might want to use a more efficient conversion if available.
        val bitmap = imageProxy.toBitmap()
        val mpImage = BitmapImageBuilder(bitmap).build()

        faceLandmarker?.detectAsync(mpImage, frameTime)
        
        // Important: Close the imageProxy after processing is handed off? 
        // Actually detectAsync copies data or processes it. 
        // But we must ensure we don't close it before we convert it.
        // Since we converted to Bitmap, we can close the proxy.
        imageProxy.close()
    }

    private fun processResult(result: FaceLandmarkerResult, inputImage: MPImage) {
        val faceBlendshapes = result.faceBlendshapes()
        if (faceBlendshapes.isPresent && faceBlendshapes.get().isNotEmpty()) {
            val blendshapes = faceBlendshapes.get()[0] // First face
            
            // Check Blink
            val leftEyeBlink = blendshapes[INDEX_EYE_BLINK_LEFT].score()
            val rightEyeBlink = blendshapes[INDEX_EYE_BLINK_RIGHT].score()
            
            val eyesClosed = leftEyeBlink > BLINK_THRESHOLD && rightEyeBlink > BLINK_THRESHOLD
            
            if (eyesClosed) {
                if (!isEyesClosed) {
                    isEyesClosed = true
                    eyesClosedStartTime = System.currentTimeMillis()
                } else {
                    val duration = System.currentTimeMillis() - eyesClosedStartTime
                    if (duration > MICROSLEEP_THRESHOLD_MS) {
                        _driverState.value = DriverState.SLEEPING
                    } else {
                        // Just blinking or starting to sleep
                        if (_driverState.value != DriverState.SLEEPING) {
                             // Could be DROWSY if blinking frequently, but for now let's stick to the spec:
                             // Microsleep > 1.5s -> SLEEPING
                        }
                    }
                }
            } else {
                isEyesClosed = false
                if (_driverState.value == DriverState.SLEEPING) {
                    // Woke up?
                    _driverState.value = DriverState.AWAKE
                }
            }

            // Check Yawn
            val jawOpen = blendshapes[INDEX_JAW_OPEN].score()
            if (jawOpen > YAWN_THRESHOLD) {
                if (!isYawning) {
                    isYawning = true
                    yawnStartTime = System.currentTimeMillis()
                } else {
                    val duration = System.currentTimeMillis() - yawnStartTime
                    if (duration > YAWN_DURATION_MS) {
                        // Yawning for a long time -> Drowsy
                        if (_driverState.value != DriverState.SLEEPING) {
                            _driverState.value = DriverState.DROWSY
                        }
                    }
                }
            } else {
                isYawning = false
                // If we were drowsy from yawning, we might still be drowsy, but let's reset to AWAKE if eyes are open
                // The spec says "Expose a StateFlow... emitting AWAKE, DROWSY, SLEEPING".
                // It doesn't specify latching logic, so I'll reset to AWAKE if conditions clear.
                if (_driverState.value == DriverState.DROWSY && !isEyesClosed) {
                    _driverState.value = DriverState.AWAKE
                }
            }
        } else {
            // No face detected
            // Keep previous state or reset? Let's keep previous state to avoid flickering
        }
    }
    
    fun close() {
        faceLandmarker?.close()
    }
}
