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

import com.google.mediapipe.tasks.components.containers.NormalizedLandmark

data class FaceDetectionResult(
    val landmarks: List<NormalizedLandmark>,
    val leftEyeBlinkScore: Float,
    val rightEyeBlinkScore: Float,
    val jawOpenScore: Float,
    val imageWidth: Int,
    val imageHeight: Int
)

enum class DriverState {
    AWAKE, DROWSY, SLEEPING
}

class DrowsinessDetector(val context: Context) {

    private var faceLandmarker: FaceLandmarker? = null
    private val _driverState = MutableStateFlow(DriverState.AWAKE)
    val driverState: StateFlow<DriverState> = _driverState.asStateFlow()

    private val _detectionResult = MutableStateFlow<FaceDetectionResult?>(null)
    val detectionResult: StateFlow<FaceDetectionResult?> = _detectionResult.asStateFlow()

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
        
        // Get rotation from the ImageProxy
        val rotation = imageProxy.imageInfo.rotationDegrees
        var bitmap = imageProxy.toBitmap()

        // Manual rotation fix:
        // Sometimes toBitmap() does not apply the rotation correctly or we need to ensure
        // the bitmap is upright for MediaPipe.
        // If rotation is 90 or 270, the dimensions should be swapped.
        // If they match the original proxy dimensions, it means rotation wasn't applied.
        if (rotation != 0 && bitmap.width == imageProxy.width && bitmap.height == imageProxy.height) {
            val matrix = android.graphics.Matrix()
            matrix.postRotate(rotation.toFloat())
            try {
                val rotatedBitmap = android.graphics.Bitmap.createBitmap(
                    bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true
                )
                bitmap = rotatedBitmap
            } catch (e: Exception) {
                Log.e(TAG, "Error rotating bitmap", e)
            }
        }

        val mpImage = BitmapImageBuilder(bitmap).build()

        faceLandmarker?.detectAsync(mpImage, frameTime)
        
        // Close the imageProxy after converting to Bitmap
        imageProxy.close()
    }

    private fun processResult(result: FaceLandmarkerResult, inputImage: MPImage) {
        val faceBlendshapes = result.faceBlendshapes()
        if (faceBlendshapes.isPresent && faceBlendshapes.get().isNotEmpty()) {
            val blendshapes = faceBlendshapes.get()[0] // First face
            
            // Helper to get score by name
            fun getScore(name: String): Float {
                return blendshapes.find { it.categoryName() == name }?.score() ?: 0f
            }

            // Check Blink
            val leftEyeBlink = getScore("eyeBlinkLeft")
            val rightEyeBlink = getScore("eyeBlinkRight")
            
            // Check Yawn
            val jawOpen = getScore("jawOpen")

            // Emit detection result for UI
            val landmarks = result.faceLandmarks()
            if (landmarks.isNotEmpty()) {
                _detectionResult.value = FaceDetectionResult(
                    landmarks = landmarks[0],
                    leftEyeBlinkScore = leftEyeBlink,
                    rightEyeBlinkScore = rightEyeBlink,
                    jawOpenScore = jawOpen,
                    imageWidth = inputImage.width,
                    imageHeight = inputImage.height
                )
            }

            val eyesClosed = leftEyeBlink > BLINK_THRESHOLD && rightEyeBlink > BLINK_THRESHOLD
            
            if (eyesClosed) {
                if (!isEyesClosed) {
                    isEyesClosed = true
                    eyesClosedStartTime = System.currentTimeMillis()
                } else {
                    val duration = System.currentTimeMillis() - eyesClosedStartTime
                    if (duration > MICROSLEEP_THRESHOLD_MS) {
                        _driverState.value = DriverState.SLEEPING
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
            // val jawOpen = getScore("jawOpen") // Already calculated above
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
                if (_driverState.value == DriverState.DROWSY && !isEyesClosed) {
                    _driverState.value = DriverState.AWAKE
                }
            }
        } else {
            // No face detected
        }
    }
    
    fun close() {
        faceLandmarker?.close()
    }
}
