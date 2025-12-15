package com.example.roadbuddy

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.example.roadbuddy.ui.theme.RoadBuddyTheme
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        // Keep screen on while app is running
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        
        setContent {
            RoadBuddyTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    RoadBuddyApp(viewModel)
                }
            }
        }
        
        // Enable immersive fullscreen mode after setContent
        enableImmersiveMode()
    }
    
    override fun onResume() {
        super.onResume()
        enableImmersiveMode()
    }
    
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            enableImmersiveMode()
        }
    }
    
    private fun enableImmersiveMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            window.decorView.post {
                window.insetsController?.let {
                    it.hide(android.view.WindowInsets.Type.statusBars() or android.view.WindowInsets.Type.navigationBars())
                    it.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or android.view.View.SYSTEM_UI_FLAG_FULLSCREEN
            )
        }
    }
}

@Composable
fun RoadBuddyApp(viewModel: MainViewModel) {
    val context = LocalContext.current
    var hasPermissions by remember {
        mutableStateOf(checkPermissions(context))
    }

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
        onResult = { _ ->
            hasPermissions = checkPermissions(context)
        }
    )
    
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasPermissions = checkPermissions(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(key1 = true) {
        if (!hasPermissions) {
            val permissionsToRequest = mutableListOf(
                Manifest.permission.CAMERA,
                Manifest.permission.RECORD_AUDIO
            )
            // On Android 10 and below, we need READ_EXTERNAL_STORAGE
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                permissionsToRequest.add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
            
            launcher.launch(permissionsToRequest.toTypedArray())
            
            // For Android 11+ (R), we need MANAGE_EXTERNAL_STORAGE for arbitrary file access
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                if (!Environment.isExternalStorageManager()) {
                    try {
                        val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
                        intent.addCategory("android.intent.category.DEFAULT")
                        intent.data = Uri.parse(String.format("package:%s", context.packageName))
                        context.startActivity(intent)
                    } catch (e: Exception) {
                        val intent = Intent()
                        intent.action = Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION
                        context.startActivity(intent)
                    }
                }
            }
        }
    }

    if (hasPermissions) {
        MainScreen(viewModel)
    } else {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Permissions required: Camera, Mic, and Storage Access")
        }
    }
}

fun checkPermissions(context: android.content.Context): Boolean {
    val camera = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    val audio = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    
    val storage = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }
    
    return camera && audio && storage
}

@Composable
fun NameSetupDialog(
    onSaveName: (String) -> Unit,
    onTestName: (String) -> Unit
) {
    var name by remember { mutableStateOf("") }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.9f)),
        contentAlignment = Alignment.Center
    ) {
        Card(
            modifier = Modifier.padding(32.dp),
            colors = CardDefaults.cardColors(containerColor = Color.DarkGray)
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "Welcome to Road Buddy",
                    style = MaterialTheme.typography.headlineSmall,
                    color = Color.White
                )
                Spacer(modifier = Modifier.padding(8.dp))
                Text(
                    text = "What should I call you?",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.LightGray
                )
                Spacer(modifier = Modifier.padding(16.dp))
                
                androidx.compose.material3.OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Driver Name") },
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(color = Color.White)
                )
                
                Spacer(modifier = Modifier.padding(16.dp))
                
                androidx.compose.foundation.layout.Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    androidx.compose.material3.Button(
                        onClick = { onTestName(name) },
                        enabled = name.isNotEmpty()
                    ) {
                        Text("Hear It")
                    }
                    
                    androidx.compose.material3.Button(
                        onClick = { onSaveName(name) },
                        enabled = name.isNotEmpty()
                    ) {
                        Text("Save & Continue")
                    }
                }
            }
        }
    }
}

@Composable
fun MainScreen(viewModel: MainViewModel) {
    val uiState by viewModel.uiState.collectAsState()
    val isSleeping = uiState.driverState == DriverState.SLEEPING
    val detectionResult by viewModel.getDrowsinessDetector().detectionResult.collectAsState(initial = null)
    val calibrationState by viewModel.getDrowsinessDetector().calibrationState.collectAsState()
    val calibrationProgress by viewModel.getDrowsinessDetector().calibrationProgress.collectAsState()
    
    var showNameDialog by remember { mutableStateOf(false) }

    // Show name dialog if name is empty or explicitly requested
    if (uiState.driverName.isEmpty() || showNameDialog) {
        NameSetupDialog(
            onSaveName = { name -> 
                viewModel.saveDriverName(name)
                showNameDialog = false
            },
            onTestName = { name -> viewModel.speakNameSample(name) }
        )
        return
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Layer 1: Camera Preview (Always visible)
        CameraPreview(
            drowsinessDetector = viewModel.getDrowsinessDetector(),
            modifier = Modifier.fillMaxSize()
        )

        // Face Overlay (Landmarks) (Always visible)
        FaceOverlay(
            detectionResult = detectionResult,
            modifier = Modifier.fillMaxSize()
        )

        if (calibrationState == CalibrationState.NOT_CALIBRATED || calibrationState == CalibrationState.CALIBRATING) {
            CalibrationScreen(
                calibrationState = calibrationState,
                progress = calibrationProgress,
                isFaceDetected = detectionResult != null,
                onStartCalibration = { viewModel.getDrowsinessDetector().startCalibration() }
            )
        } else {
            // Dark Overlay
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.3f))
            )

            // Top Right: Status
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(16.dp),
                horizontalAlignment = Alignment.End
            ) {
                StatusBadge(driverState = uiState.driverState)
                androidx.compose.material3.Button(
                    onClick = { viewModel.getDrowsinessDetector().startCalibration() },
                    modifier = Modifier.padding(top = 8.dp)
                ) {
                    Text("Recalibrate")
                }
                androidx.compose.material3.Button(
                    onClick = { showNameDialog = true },
                    modifier = Modifier.padding(top = 8.dp)
                ) {
                    Text("Change Name")
                }
            }

            // Bottom Center: Chat
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 80.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                ChatOverlay(
                    chatHistory = uiState.chatHistory,
                    partialSpeech = uiState.partialSpeech,
                    isListening = uiState.isListening
                )
                
                // Listening Indicator
                if (uiState.isListening) {
                    ListeningIndicator(
                        partialSpeech = uiState.partialSpeech
                    )
                }
            }
            
            // Mic Button
            FloatingActionButton(
                onClick = { viewModel.startListening() },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp)
            ) {
                Icon(Icons.Filled.Mic, contentDescription = "Speak")
            }

            // Visual Alert
            if (isSleeping || uiState.driverState == DriverState.DISTRACTED) {
                FlashingRedAlert()
            }
        }
    }
}

@Composable
fun CalibrationScreen(
    calibrationState: CalibrationState,
    progress: Float,
    isFaceDetected: Boolean,
    onStartCalibration: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.6f)),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(32.dp)
        ) {
            Text(
                text = "Calibration Required",
                style = MaterialTheme.typography.headlineMedium,
                color = Color.White
            )
            androidx.compose.foundation.layout.Spacer(modifier = Modifier.padding(16.dp))
            Text(
                text = "Please hold the phone in a driving position and look straight ahead at the 'road'. Keep a neutral expression.",
                style = MaterialTheme.typography.bodyLarge,
                color = Color.Gray,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            androidx.compose.foundation.layout.Spacer(modifier = Modifier.padding(32.dp))
            
            if (!isFaceDetected) {
                Text(
                    text = "Searching for face...",
                    color = Color.Red,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(bottom = 16.dp)
                )
            }

            if (calibrationState == CalibrationState.CALIBRATING) {
                androidx.compose.material3.CircularProgressIndicator(
                    progress = progress,
                    color = Color.Green,
                    modifier = Modifier.size(64.dp)
                )
                Text(
                    text = "Calibrating... ${(progress * 100).toInt()}%",
                    color = Color.Green,
                    modifier = Modifier.padding(top = 16.dp)
                )
            } else {
                androidx.compose.material3.Button(
                    onClick = onStartCalibration,
                    enabled = isFaceDetected,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Start Calibration")
                }
            }
        }
    }
}


@Composable
fun CameraPreview(
    drowsinessDetector: DrowsinessDetector,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val cameraExecutor = remember { Executors.newSingleThreadExecutor() }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            val previewView = PreviewView(ctx)
            val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)

            cameraProviderFuture.addListener({
                val cameraProvider = cameraProviderFuture.get()
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }

                val imageAnalysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setTargetRotation(previewView.display?.rotation ?: android.view.Surface.ROTATION_0)
                    .build()
                    .also {
                        it.setAnalyzer(cameraExecutor) { imageProxy ->
                            drowsinessDetector.detect(imageProxy)
                        }
                    }

                val cameraSelector = CameraSelector.DEFAULT_FRONT_CAMERA

                try {
                    cameraProvider.unbindAll()
                    cameraProvider.bindToLifecycle(
                        lifecycleOwner,
                        cameraSelector,
                        preview,
                        imageAnalysis
                    )
                } catch (exc: Exception) {
                    Log.e("CameraPreview", "Use case binding failed", exc)
                }
            }, ContextCompat.getMainExecutor(ctx))

            previewView
        }
    )
}

@Composable
fun StatusBadge(driverState: DriverState) {
    val (color, text) = when (driverState) {
        DriverState.AWAKE -> Color.Green to "Monitoring: Awake"
        DriverState.DROWSY -> Color.Yellow to "Warning: Drowsy"
        DriverState.SLEEPING -> Color.Red to "DANGER: SLEEPING"
        DriverState.DISTRACTED -> Color.Magenta to "FOCUS ON ROAD"
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = color),
        shape = RoundedCornerShape(8.dp)
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(8.dp),
            color = Color.Black,
            style = MaterialTheme.typography.labelLarge
        )
    }
}

@Composable
fun ChatOverlay(
    chatHistory: List<String>,
    partialSpeech: String,
    isListening: Boolean
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Black.copy(alpha = 0.6f))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                reverseLayout = true
            ) {
                // Show partial speech if listening
                if (isListening && partialSpeech.isNotEmpty()) {
                    item {
                        Text(
                            text = "\"$partialSpeech...\"",
                            color = Color.Cyan,
                            style = MaterialTheme.typography.bodyLarge,
                            fontStyle = FontStyle.Italic
                        )
                    }
                }
                
                items(chatHistory.reversed().take(3)) { message ->
                    Text(
                        text = message,
                        color = Color.White,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun ListeningIndicator(
    partialSpeech: String
) {
    val infiniteTransition = rememberInfiniteTransition(label = "listening")
    
    // Pulsing animation for the mic icon
    val scale by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = 1.2f,
        animationSpec = infiniteRepeatable(
            animation = tween(600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseScale"
    )
    
    // Animated dots for "Listening..."
    val dotCount by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 4f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "dots"
    )
    
    val dotsText = ".".repeat(dotCount.toInt().coerceIn(0, 3))
    
    Card(
        modifier = Modifier
            .padding(bottom = 80.dp) // Space for FAB
            .wrapContentSize(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E88E5).copy(alpha = 0.9f)),
        shape = RoundedCornerShape(24.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = Icons.Default.Mic,
                contentDescription = "Listening",
                tint = Color.White,
                modifier = Modifier
                    .size(24.dp)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }
            )
            
            Spacer(modifier = Modifier.width(8.dp))
            
            Text(
                text = if (partialSpeech.isEmpty()) "Listening$dotsText" else "Listening$dotsText",
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
fun FlashingRedAlert() {
    val infiniteTransition = rememberInfiniteTransition(label = "flash")
    val alpha by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 0.8f,
        animationSpec = infiniteRepeatable(
            animation = tween(500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "flashAlpha"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .border(20.dp, Color.Red.copy(alpha = alpha))
            .background(Color.Red.copy(alpha = alpha * 0.3f))
    )
}

@Composable
fun FaceOverlay(
    detectionResult: FaceDetectionResult?,
    modifier: Modifier = Modifier
) {
    if (detectionResult == null) return

    androidx.compose.foundation.Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        
        // Calculate scale and offset for FILL_CENTER (CenterCrop)
        val imgW = detectionResult.imageWidth.toFloat()
        val imgH = detectionResult.imageHeight.toFloat()
        
        // Avoid division by zero
        if (imgW == 0f || imgH == 0f) return@Canvas

        val scale = kotlin.math.max(w / imgW, h / imgH)
        val scaledW = imgW * scale
        val scaledH = imgH * scale
        val offsetX = (w - scaledW) / 2
        val offsetY = (h - scaledH) / 2
        
        // Draw Landmarks
        val paint = androidx.compose.ui.graphics.Paint().asFrameworkPaint().apply {
            color = android.graphics.Color.GREEN
            strokeWidth = 4f
            style = android.graphics.Paint.Style.STROKE
        }
        
        val pointPaint = androidx.compose.ui.graphics.Paint().asFrameworkPaint().apply {
            color = android.graphics.Color.YELLOW
            strokeWidth = 8f
            style = android.graphics.Paint.Style.FILL
        }

        detectionResult.landmarks.forEach { landmark ->
            // Mirror x for front camera
            val x = (1 - landmark.x()) * scaledW + offsetX
            val y = landmark.y() * scaledH + offsetY
            drawContext.canvas.nativeCanvas.drawPoint(x, y, pointPaint)
        }

        // Draw Scores
        val textPaint = androidx.compose.ui.graphics.Paint().asFrameworkPaint().apply {
            color = android.graphics.Color.WHITE
            textSize = 40f
        }

        val earText = "EAR: %.2f".format(detectionResult.ear)
        val marText = "MAR: %.2f".format(detectionResult.mar)
        val pitchText = "Pitch: %.1f".format(detectionResult.headPitch)
        val yawText = "Yaw: %.1f".format(detectionResult.headYaw)

        drawContext.canvas.nativeCanvas.drawText(earText, 20f, 100f, textPaint)
        drawContext.canvas.nativeCanvas.drawText(marText, 20f, 150f, textPaint)
        drawContext.canvas.nativeCanvas.drawText(pitchText, 20f, 200f, textPaint)
        drawContext.canvas.nativeCanvas.drawText(yawText, 20f, 250f, textPaint)
    }
}
