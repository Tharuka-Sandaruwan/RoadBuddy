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
import java.util.ArrayDeque
import java.util.ArrayList
import java.util.Optional
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

import com.google.mediapipe.tasks.components.containers.NormalizedLandmark

data class FaceDetectionResult(
    val landmarks: List<NormalizedLandmark>,
    val leftEyeBlinkScore: Float,
    val rightEyeBlinkScore: Float,
    val jawOpenScore: Float,
    val headPitch: Float,
    val headYaw: Float,
    val ear: Float,
    val mar: Float,
    val imageWidth: Int,
    val imageHeight: Int
)

enum class DriverState {
    AWAKE, DROWSY, SLEEPING, DISTRACTED
}

enum class CalibrationState {
    NOT_CALIBRATED, CALIBRATING, CALIBRATED
}

data class CalibrationData(
    val restingEar: Float = 0.3f,
    val restingMar: Float = 0.02f,
    val restingPitch: Float = 0f,
    val restingYaw: Float = 0f
)

class DrowsinessDetector(val context: Context) {

    private var faceLandmarker: FaceLandmarker? = null
    private val _driverState = MutableStateFlow(DriverState.AWAKE)
    val driverState: StateFlow<DriverState> = _driverState.asStateFlow()

    private val _detectionResult = MutableStateFlow<FaceDetectionResult?>(null)
    val detectionResult: StateFlow<FaceDetectionResult?> = _detectionResult.asStateFlow()

    private val _calibrationState = MutableStateFlow(CalibrationState.NOT_CALIBRATED)
    val calibrationState: StateFlow<CalibrationState> = _calibrationState.asStateFlow()

    private val _calibrationProgress = MutableStateFlow(0f)
    val calibrationProgress: StateFlow<Float> = _calibrationProgress.asStateFlow()

    // Calibration
    private var calibrationData = CalibrationData()
    private var calibrationStartTime: Long = 0
    private val CALIBRATION_DURATION_MS = 5000L
    private val calibrationEarSamples = ArrayList<Float>()
    private val calibrationMarSamples = ArrayList<Float>()
    private val calibrationPitchSamples = ArrayList<Float>()
    private val calibrationYawSamples = ArrayList<Float>()

    // Smoothing
    private val earHistory = ArrayDeque<Float>()
    private val marHistory = ArrayDeque<Float>()
    private val pitchHistory = ArrayDeque<Float>()
    private val yawHistory = ArrayDeque<Float>()
    private val SMOOTHING_WINDOW = 5

    // Temporal Logic Counters (Frames)
    private var sleepFrames = 0
    private var yawnFrames = 0
    private var distractionFrames = 0
    private var nodFrames = 0

    // Thresholds (Will be adjusted by calibration)
    private var THRESH_EAR_SLEEP = 0.20f
    private var THRESH_MAR_YAWN = 0.50f
    private var THRESH_PITCH_NOD = 15f
    private var THRESH_YAW_DISTRACT = 20f

    // Constants
    companion object {
        private const val TAG = "DrowsinessDetector"
        private const val PREFS_NAME = "RoadBuddyPrefs"
        private const val KEY_CALIBRATION = "calibration_data"
        
        // Frame thresholds (assuming ~30fps)
        private const val FRAMES_SLEEP = 25      // ~1s
        private const val FRAMES_YAWN = 20       // ~0.7s
        private const val FRAMES_DISTRACT = 45   // ~1.5s
        private const val FRAMES_NOD = 25        // ~1s
    }

    init {
        setupFaceLandmarker()
        loadCalibration()
    }

    private fun loadCalibration() {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.contains("restingEar")) {
            calibrationData = CalibrationData(
                restingEar = prefs.getFloat("restingEar", 0.3f),
                restingMar = prefs.getFloat("restingMar", 0.02f),
                restingPitch = prefs.getFloat("restingPitch", 0f),
                restingYaw = prefs.getFloat("restingYaw", 0f)
            )
            updateThresholds()
            _calibrationState.value = CalibrationState.CALIBRATED
        }
    }

    private fun saveCalibration() {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().apply {
            putFloat("restingEar", calibrationData.restingEar)
            putFloat("restingMar", calibrationData.restingMar)
            putFloat("restingPitch", calibrationData.restingPitch)
            putFloat("restingYaw", calibrationData.restingYaw)
            apply()
        }
        updateThresholds()
    }

    private fun updateThresholds() {
        // Logic: 
        // Sleep if EAR < 70% of resting EAR (eyes closing)
        THRESH_EAR_SLEEP = calibrationData.restingEar * 0.7f
        
        // Yawn if MAR > resting MAR + 0.3 (mouth opening wide)
        // Or just a fixed high threshold, but relative is better if some people have open mouths
        THRESH_MAR_YAWN = calibrationData.restingMar + 0.4f 
        if (THRESH_MAR_YAWN > 0.6f) THRESH_MAR_YAWN = 0.6f // Cap it

        // Distraction is relative to resting head pose
        // We check deviation from resting
    }

    fun startCalibration() {
        _calibrationState.value = CalibrationState.CALIBRATING
        calibrationStartTime = System.currentTimeMillis()
        calibrationEarSamples.clear()
        calibrationMarSamples.clear()
        calibrationPitchSamples.clear()
        calibrationYawSamples.clear()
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
            Log.w(TAG, "FaceLandmarker is null, skipping detection")
            imageProxy.close()
            return
        }

        val frameTime = SystemClock.uptimeMillis()
        
        // Get rotation from the ImageProxy
        val rotation = imageProxy.imageInfo.rotationDegrees
        var bitmap = imageProxy.toBitmap()

        // Manual rotation fix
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

        try {
            faceLandmarker?.detectAsync(mpImage, frameTime)
        } catch (e: Exception) {
            Log.e(TAG, "Error in detectAsync", e)
        }
        
        imageProxy.close()
    }

    private fun processResult(result: FaceLandmarkerResult, inputImage: MPImage) {
        val landmarksList = result.faceLandmarks()
        
        if (landmarksList.isNotEmpty()) {
            val landmarks = landmarksList[0] // First face

            // 1. Calculate Metrics
            val leftEar = calculateEAR(landmarks, 33, 133, 160, 144, 158, 153)
            val rightEar = calculateEAR(landmarks, 362, 263, 385, 380, 387, 373)
            val avgEar = (leftEar + rightEar) / 2.0f
            
            val mar = calculateMAR(landmarks)
            val (pitch, yaw) = calculateHeadPose(landmarks)

            // 2. Smooth Metrics
            val smoothedEar = smoothValue(avgEar, earHistory)
            val smoothedMar = smoothValue(mar, marHistory)
            val smoothedPitch = smoothValue(pitch, pitchHistory)
            val smoothedYaw = smoothValue(yaw, yawHistory)

            // 4. Emit Result for UI (Emit BEFORE calibration check so UI updates)
            _detectionResult.value = FaceDetectionResult(
                landmarks = landmarks,
                leftEyeBlinkScore = leftEar,
                rightEyeBlinkScore = rightEar,
                jawOpenScore = mar,
                headPitch = smoothedPitch,
                headYaw = smoothedYaw,
                ear = smoothedEar,
                mar = smoothedMar,
                imageWidth = inputImage.width,
                imageHeight = inputImage.height
            )

            // 3. Handle Calibration
            if (_calibrationState.value == CalibrationState.CALIBRATING) {
                processCalibration(smoothedEar, smoothedMar, smoothedPitch, smoothedYaw)
                // Don't run detection logic while calibrating
                return
            }

            // 5. Temporal Logic & State Machine
            detectDriverState(smoothedEar, smoothedMar, smoothedPitch, smoothedYaw)

        } else {
            // No face detected
            _detectionResult.value = null
        }
    }

    private fun processCalibration(ear: Float, mar: Float, pitch: Float, yaw: Float) {
        val elapsed = System.currentTimeMillis() - calibrationStartTime
        val progress = elapsed.toFloat() / CALIBRATION_DURATION_MS
        _calibrationProgress.value = progress.coerceIn(0f, 1f)

        if (elapsed < CALIBRATION_DURATION_MS) {
            calibrationEarSamples.add(ear)
            calibrationMarSamples.add(mar)
            calibrationPitchSamples.add(pitch)
            calibrationYawSamples.add(yaw)
        } else {
            // Finish Calibration
            val avgEar = calibrationEarSamples.average().toFloat()
            val avgMar = calibrationMarSamples.average().toFloat()
            val avgPitch = calibrationPitchSamples.average().toFloat()
            val avgYaw = calibrationYawSamples.average().toFloat()

            calibrationData = CalibrationData(avgEar, avgMar, avgPitch, avgYaw)
            saveCalibration()
            _calibrationState.value = CalibrationState.CALIBRATED
        }
    }

    private fun detectDriverState(ear: Float, mar: Float, pitch: Float, yaw: Float) {
        var newState = DriverState.AWAKE

        // A. Check Sleep (EAR)
        if (ear < THRESH_EAR_SLEEP) {
            sleepFrames++
        } else {
            sleepFrames = 0
        }

        if (sleepFrames >= FRAMES_SLEEP) {
            newState = DriverState.SLEEPING
        }

        // B. Check Yawn (MAR)
        if (mar > THRESH_MAR_YAWN) {
            yawnFrames++
        } else {
            yawnFrames = 0
        }

        if (yawnFrames >= FRAMES_YAWN && newState != DriverState.SLEEPING) {
            newState = DriverState.DROWSY
        }

        // C. Check Distraction (Head Pose)
        // Deviation from resting pose
        val pitchDiff = pitch - calibrationData.restingPitch
        val yawDiff = kotlin.math.abs(yaw - calibrationData.restingYaw)

        // Nodding (Pitch increases/decreases depending on coord system. MediaPipe Y is down. So looking down increases Y.)
        // If pitchDiff > Threshold (Looking down)
        if (pitchDiff > THRESH_PITCH_NOD) {
            nodFrames++
        } else {
            nodFrames = 0
        }

        if (nodFrames >= FRAMES_NOD && newState != DriverState.SLEEPING) {
            newState = DriverState.SLEEPING // Nodding off is sleeping
        }

        // Looking Away
        if (yawDiff > THRESH_YAW_DISTRACT) {
            distractionFrames++
        } else {
            distractionFrames = 0
        }

        if (distractionFrames >= FRAMES_DISTRACT && newState == DriverState.AWAKE) {
            newState = DriverState.DISTRACTED
        }

        _driverState.value = newState
    }

    // --- Helper Functions ---

    private fun calculateEAR(landmarks: List<NormalizedLandmark>, 
                             p1: Int, p4: Int, 
                             p2: Int, p6: Int, 
                             p3: Int, p5: Int): Float {
        val distVertical1 = distance(landmarks[p2], landmarks[p6])
        val distVertical2 = distance(landmarks[p3], landmarks[p5])
        val distHorizontal = distance(landmarks[p1], landmarks[p4])
        
        if (distHorizontal == 0f) return 0f
        return (distVertical1 + distVertical2) / (2.0f * distHorizontal)
    }

    private fun calculateMAR(landmarks: List<NormalizedLandmark>): Float {
        // Top: 13, Bot: 14, Left: 78, Right: 308
        val distVertical = distance(landmarks[13], landmarks[14])
        val distHorizontal = distance(landmarks[78], landmarks[308])
        
        if (distHorizontal == 0f) return 0f
        return distVertical / distHorizontal
    }

    private fun calculateHeadPose(landmarks: List<NormalizedLandmark>): Pair<Float, Float> {
        // Simplified estimation using 2D projection of 3D landmarks
        // Pitch: Relative position of Nose (1) vs Ear Center Y
        // Yaw: Relative position of Nose (1) vs Ear Center X
        
        val nose = landmarks[1]
        val leftEar = landmarks[234]
        val rightEar = landmarks[454]

        // Yaw: 0 is center. Negative left, Positive right (or vice versa)
        // We compare nose X to the midpoint of ears X
        val earMidX = (leftEar.x() + rightEar.x()) / 2.0f
        // Scale by face width to be invariant to distance
        val faceWidth = kotlin.math.abs(rightEar.x() - leftEar.x())
        val yaw = (nose.x() - earMidX) / faceWidth * 100f // Scale to roughly degrees (heuristic)

        // Pitch: 
        val earMidY = (leftEar.y() + rightEar.y()) / 2.0f
        val faceHeight = distance(landmarks[10], landmarks[152]) // Top head to chin
        val pitch = (nose.y() - earMidY) / faceHeight * 100f // Heuristic

        return Pair(pitch, yaw)
    }

    private fun distance(p1: NormalizedLandmark, p2: NormalizedLandmark): Float {
        val dx = p1.x() - p2.x()
        val dy = p1.y() - p2.y()
        // We ignore Z for 2D aspect ratios usually, but MediaPipe landmarks are 3D.
        // For EAR/MAR, 2D projection is standard.
        return kotlin.math.sqrt(dx * dx + dy * dy)
    }

    private fun smoothValue(newValue: Float, history: ArrayDeque<Float>): Float {
        if (history.size >= SMOOTHING_WINDOW) {
            history.removeFirst()
        }
        history.addLast(newValue)
        return history.average().toFloat()
    }
    
    fun close() {
        faceLandmarker?.close()
    }
}
