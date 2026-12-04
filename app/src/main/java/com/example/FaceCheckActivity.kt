package com.example

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.example.ui.theme.MyApplicationTheme
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import kotlinx.coroutines.delay
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

class FaceCheckActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        // Work Over Lock Screen configuration
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            )
        }

        val mode = intent.getStringExtra("mode") ?: "CHECK" // "REGISTER" or "CHECK"

        setContent {
            MyApplicationTheme {
                FaceCheckScreen(
                    mode = mode,
                    onCaptureFinished = { success, msg ->
                        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                        finish()
                    },
                    onTriggerAlarmAndIntruder = { bitmap ->
                        saveIntruderPhotoAndTriggerAlarm(bitmap)
                        finish()
                    }
                )
            }
        }
    }

    private fun saveIntruderPhotoAndTriggerAlarm(bitmap: Bitmap?) {
        try {
            val intrudersDir = File(filesDir, "intruders")
            if (!intrudersDir.exists()) intrudersDir.mkdirs()

            val timeStamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
            val photoFile = File(intrudersDir, "intruder_$timeStamp.jpg")

            if (bitmap != null) {
                FileOutputStream(photoFile).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
                }
            }

            // Trigger alarm service
            val intent = Intent(this, AntiTheftService::class.java).apply {
                action = AntiTheftService.ACTION_TRIGGER
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}

@Composable
fun FaceCheckScreen(
    mode: String,
    onCaptureFinished: (Boolean, String) -> Unit,
    onTriggerAlarmAndIntruder: (Bitmap?) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    val previewView = remember { PreviewView(context) }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var statusText by remember { mutableStateOf(if (mode == "REGISTER") "Position your face in front of the camera" else "Scanning face for owner verification (3s)...") }
    var isProcessing by remember { mutableStateOf(false) }

    // Initialize CameraX
    LaunchedEffect(hasCameraPermission) {
        if (hasCameraPermission) {
            val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
            cameraProviderFuture.addListener({
                val provider = cameraProviderFuture.get()
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }
                imageCapture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .setTargetRotation(previewView.display.rotation)
                    .build()

                val cameraSelector = CameraSelector.DEFAULT_FRONT_CAMERA

                try {
                    provider.unbindAll()
                    provider.bindToLifecycle(
                        lifecycleOwner,
                        cameraSelector,
                        preview,
                        imageCapture
                    )
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }, ContextCompat.getMainExecutor(context))
        }
    }

    // If CHECK mode, run 3-second automatic smart check timer
    LaunchedEffect(hasCameraPermission, imageCapture) {
        if (mode == "CHECK" && hasCameraPermission && imageCapture != null && !isProcessing) {
            isProcessing = true
            delay(1200L) // Wait for camera initialization

            val capture = imageCapture
            if (capture != null) {
                capture.takePicture(
                    ContextCompat.getMainExecutor(context),
                    object : ImageCapture.OnImageCapturedCallback() {
                        override fun onCaptureSuccess(image: ImageProxy) {
                            val bitmap = imageProxyToBitmap(image)
                            image.close()

                            if (bitmap != null) {
                                processFaceVerification(context, bitmap, isRegister = false,
                                    onSuccess = {
                                        onCaptureFinished(true, "Owner Face Recognized! Disarmed silently.")
                                    },
                                    onFailure = { bmp ->
                                        onTriggerAlarmAndIntruder(bmp)
                                    }
                                )
                            } else {
                                onTriggerAlarmAndIntruder(null)
                            }
                        }

                        override fun onError(exception: ImageCaptureException) {
                            exception.printStackTrace()
                            onTriggerAlarmAndIntruder(null)
                        }
                    }
                )
            } else {
                delay(1800L)
                onTriggerAlarmAndIntruder(null)
            }
        }
    }

    val gradientBg = Brush.verticalGradient(
        colors = listOf(Color(0xFF0B132B), Color(0xFF1C2541), Color(0xFF0B132B))
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(gradientBg)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(modifier = Modifier.height(20.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Security, contentDescription = null, tint = Color(0xFF00F5D4), modifier = Modifier.size(28.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (mode == "REGISTER") "Register Owner Face (चेहरा रजिस्टर)" else "Smart Face Verification (फेस स्कैन)",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = statusText,
                    color = Color(0xFF94A3B8),
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center
                )
            }

            Box(
                modifier = Modifier
                    .size(280.dp)
                    .clip(CircleShape)
                    .border(4.dp, Color(0xFF00F5D4), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                if (hasCameraPermission) {
                    AndroidView(
                        factory = { previewView },
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Text("Camera permission required", color = Color.White, textAlign = TextAlign.Center)
                }
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (mode == "REGISTER") {
                    Button(
                        onClick = {
                            val capture = imageCapture
                            if (capture != null) {
                                statusText = "Capturing reference face..."
                                capture.takePicture(
                                    ContextCompat.getMainExecutor(context),
                                    object : ImageCapture.OnImageCapturedCallback() {
                                        override fun onCaptureSuccess(image: ImageProxy) {
                                            val bitmap = imageProxyToBitmap(image)
                                            image.close()

                                            if (bitmap != null) {
                                                processFaceVerification(context, bitmap, isRegister = true,
                                                    onSuccess = {
                                                        onCaptureFinished(true, "Owner Face Registered Successfully! ✅")
                                                    },
                                                    onFailure = {
                                                        onCaptureFinished(false, "No face detected clearly. Try again.")
                                                    }
                                                )
                                            } else {
                                                onCaptureFinished(false, "Failed to capture image.")
                                            }
                                        }

                                        override fun onError(exception: ImageCaptureException) {
                                            exception.printStackTrace()
                                            onCaptureFinished(false, "Camera error: ${exception.localizedMessage}")
                                        }
                                    }
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00F5D4))
                    ) {
                        Icon(Icons.Default.CameraAlt, contentDescription = null, tint = Color.Black)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Capture & Save Face (चेहरा सेव करें)", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                } else {
                    Text(
                        text = "🚨 Unauthorized visitors trigger instant alarm & selfie capture",
                        color = Color.Red,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center
                    )
                }

                Spacer(modifier = Modifier.height(20.dp))
            }
        }
    }
}

fun imageProxyToBitmap(image: ImageProxy): Bitmap? {
    val buffer = image.planes[0].buffer
    val bytes = ByteArray(buffer.remaining())
    buffer.get(bytes)
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null

    val rotation = image.imageInfo.rotationDegrees
    if (rotation != 0) {
        val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
        matrix.postScale(-1f, 1f, bitmap.width / 2f, bitmap.height / 2f)
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }
    // Front camera mirror
    val matrix = Matrix().apply { postScale(-1f, 1f, bitmap.width / 2f, bitmap.height / 2f) }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
}

fun processFaceVerification(
    context: Context,
    bitmap: Bitmap,
    isRegister: Boolean,
    onSuccess: () -> Unit,
    onFailure: (Bitmap?) -> Unit
) {
    val image = InputImage.fromBitmap(bitmap, 0)
    val options = FaceDetectorOptions.Builder()
        .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
        .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
        .build()
    val detector = FaceDetection.getClient(options)

    detector.process(image)
        .addOnSuccessListener { faces ->
            if (faces.isNotEmpty()) {
                val face = faces[0]
                val leftEye = face.getLandmark(FaceLandmark.LEFT_EYE)?.position
                val rightEye = face.getLandmark(FaceLandmark.RIGHT_EYE)?.position
                val noseBase = face.getLandmark(FaceLandmark.NOSE_BASE)?.position
                val mouthBottom = face.getLandmark(FaceLandmark.MOUTH_BOTTOM)?.position

                if (leftEye != null && rightEye != null && noseBase != null && mouthBottom != null) {
                    val interOcular = sqrt(((leftEye.x - rightEye.x)*(leftEye.x - rightEye.x) + (leftEye.y - rightEye.y)*(leftEye.y - rightEye.y)).toDouble()).toFloat()
                    val eyeToNose = sqrt((( (leftEye.x+rightEye.x)/2f - noseBase.x )*((leftEye.x+rightEye.x)/2f - noseBase.x) + ( (leftEye.y+rightEye.y)/2f - noseBase.y )*((leftEye.y+rightEye.y)/2f - noseBase.y)).toDouble()).toFloat()
                    val noseToMouth = sqrt(((noseBase.x - mouthBottom.x)*(noseBase.x - mouthBottom.x) + (noseBase.y - mouthBottom.y)*(noseBase.y - mouthBottom.y)).toDouble()).toFloat()

                    val ratio1 = if (eyeToNose > 0f) interOcular / eyeToNose else 1f
                    val ratio2 = if (noseToMouth > 0f) interOcular / noseToMouth else 1f

                    val prefs = context.getSharedPreferences("suraksha_cyber_prefs", Context.MODE_PRIVATE)

                    if (isRegister) {
                        try {
                            val faceFile = File(context.filesDir, "owner_face.jpg")
                            FileOutputStream(faceFile).use { out ->
                                bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
                            }
                        } catch (e: Exception) {
                            e.printStackTrace()
                        }

                        prefs.edit()
                            .putFloat("owner_ratio1", ratio1)
                            .putFloat("owner_ratio2", ratio2)
                            .putBoolean("face_registered", true)
                            .apply()

                        onSuccess()
                    } else {
                        val isFaceRegistered = prefs.getBoolean("face_registered", false)
                        if (!isFaceRegistered) {
                            onFailure(bitmap)
                            return@addOnSuccessListener
                        }

                        val savedRatio1 = prefs.getFloat("owner_ratio1", 0f)
                        val savedRatio2 = prefs.getFloat("owner_ratio2", 0f)

                        val diff1 = abs(ratio1 - savedRatio1)
                        val diff2 = abs(ratio2 - savedRatio2)

                        if (diff1 < 0.5f && diff2 < 0.5f) {
                            onSuccess()
                        } else {
                            onFailure(bitmap)
                        }
                    }
                } else {
                    onFailure(bitmap)
                }
            } else {
                onFailure(bitmap)
            }
        }
        .addOnFailureListener {
            it.printStackTrace()
            onFailure(bitmap)
        }
}
