package com.example

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.fragment.app.FragmentActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.delay
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SirenItem(val name: String, val path: String)

class MainActivity : FragmentActivity() {

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        setContent {
            MyApplicationTheme {
                SurakshaGuardApp(
                    onAuthenticateBiometric = { onSuccess, onError ->
                        showBiometricPrompt(onSuccess, onError)
                    }
                )
            }
        }
    }

    private fun showBiometricPrompt(onSuccess: () -> Unit, onError: (String) -> Unit) {
        try {
            val executor = ContextCompat.getMainExecutor(this)
            val biometricPrompt = BiometricPrompt(this, executor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        super.onAuthenticationSucceeded(result)
                        onSuccess()
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        super.onAuthenticationError(errorCode, errString)
                        onError(errString.toString())
                    }

                    override fun onAuthenticationFailed() {
                        super.onAuthenticationFailed()
                        onError("Fingerprint not recognized. Try again.")
                    }
                })

            val promptInfo = BiometricPrompt.PromptInfo.Builder()
                .setTitle("Suraksha Guard Biometric Unlock")
                .setSubtitle("Touch fingerprint sensor to stop alarm & disarm")
                .setNegativeButtonText("Use PIN")
                .build()

            biometricPrompt.authenticate(promptInfo)
        } catch (e: Exception) {
            e.printStackTrace()
            onError(e.localizedMessage ?: "Biometric error")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SurakshaGuardApp(onAuthenticateBiometric: (onSuccess: () -> Unit, onError: (String) -> Unit) -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("suraksha_cyber_prefs", Context.MODE_PRIVATE) }

    var storedPin by remember { mutableStateOf(prefs.getString("user_pin", "1234") ?: "1234") }
    var currentSensitivity by remember { mutableStateOf(prefs.getString("sensitivity", "MEDIUM") ?: "MEDIUM") }
    var currentAlertMode by remember { mutableStateOf(prefs.getString("alert_mode", "SIREN_VIBRATION") ?: "SIREN_VIBRATION") }
    var selectedSiren by remember { mutableStateOf(prefs.getString("selected_siren", "BUILT_IN") ?: "BUILT_IN") }
    var biometricEnabled by remember { mutableStateOf(prefs.getBoolean("biometric_enabled", true)) }

    val isArmed by GuardState.isArmed.collectAsState()
    val isTriggered by GuardState.isTriggered.collectAsState()

    var countdownSeconds by remember { mutableStateOf(0) }
    var showPinDialog by remember { mutableStateOf(false) }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var showIntruderGallery by remember { mutableStateOf(false) }
    var pinInput by remember { mutableStateOf("") }
    var pinError by remember { mutableStateOf(false) }
    var actionToPerformAfterPin by remember { mutableStateOf<(() -> Unit)?>(null) }

    // Saved custom sirens list management
    var customSirens by remember {
        mutableStateOf(loadCustomSirens(prefs))
    }

    // Preview media player
    var previewPlayer by remember { mutableStateOf<MediaPlayer?>(null) }

    // Update GuardState
    LaunchedEffect(currentSensitivity) {
        GuardState.setSensitivity(currentSensitivity)
        prefs.edit().putString("sensitivity", currentSensitivity).apply()
    }
    LaunchedEffect(currentAlertMode) {
        GuardState.setAlertMode(currentAlertMode)
        prefs.edit().putString("alert_mode", currentAlertMode).apply()
    }
    LaunchedEffect(selectedSiren) {
        GuardState.setSelectedSirenPath(selectedSiren)
        prefs.edit().putString("selected_siren", selectedSiren).apply()
    }
    LaunchedEffect(biometricEnabled) {
        prefs.edit().putBoolean("biometric_enabled", biometricEnabled).apply()
    }

    // Safe File picker for custom siren using OpenDocument
    val audioPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        try {
            if (uri != null) {
                try {
                    context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (e: Exception) {
                    // Ignore if not supported/persistable
                }

                val savedPath = copyAudioUriToPrivateStorageSafe(context, uri)
                if (savedPath != null) {
                    val fileName = File(savedPath).name
                    val updated = customSirens + SirenItem(fileName, savedPath)
                    customSirens = updated
                    saveCustomSirens(prefs, updated)
                    selectedSiren = savedPath
                    Toast.makeText(context, "Siren added successfully!", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "Failed to load audio file.", Toast.LENGTH_SHORT).show()
                }
            } else {
                Toast.makeText(context, "No audio file selected.", Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            e.printStackTrace()
            Toast.makeText(context, "Error selecting audio: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
        }
    }

    // Countdown effect
    LaunchedEffect(countdownSeconds) {
        if (countdownSeconds > 0) {
            delay(1000L)
            countdownSeconds--
            if (countdownSeconds == 0) {
                val intent = Intent(context, AntiTheftService::class.java).apply {
                    action = AntiTheftService.ACTION_START
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }
    }

    val gradientBg = Brush.verticalGradient(
        colors = listOf(Color(0xFF0B132B), Color(0xFF1C2541), Color(0xFF0B132B))
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .background(Color(0xFF00F5D4).copy(alpha = 0.2f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Security,
                                contentDescription = null,
                                tint = Color(0xFF00F5D4),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text("Suraksha Guard", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Color.White)
                            Text("सुरक्षा गार्ड • Cyber Anti-Theft", fontSize = 11.sp, color = Color(0xFF94A3B8))
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { showSettingsDialog = true }) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings", tint = Color.White)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color(0xFF0B132B).copy(alpha = 0.85f)
                )
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(gradientBg)
                .padding(innerPadding)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                // Central Shield / Activation Button with Pulse & Countdown Ring
                Spacer(modifier = Modifier.height(10.dp))
                CentralShieldButton(
                    isArmed = isArmed,
                    isTriggered = isTriggered,
                    countdown = countdownSeconds,
                    onClick = {
                        if (countdownSeconds > 0) {
                            countdownSeconds = 0
                        } else if (isArmed) {
                            actionToPerformAfterPin = {
                                val intent = Intent(context, AntiTheftService::class.java).apply {
                                    action = AntiTheftService.ACTION_STOP
                                }
                                context.startService(intent)
                            }
                            pinInput = ""
                            pinError = false

                            // Safe Biometric check & prompt
                            val biometricManager = BiometricManager.from(context)
                            val canAuth = try {
                                biometricManager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.BIOMETRIC_WEAK)
                            } catch (e: Exception) {
                                BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE
                            }

                            if (biometricEnabled && canAuth == BiometricManager.BIOMETRIC_SUCCESS) {
                                try {
                                    onAuthenticateBiometric({
                                        actionToPerformAfterPin?.invoke()
                                    }, { _ ->
                                        showPinDialog = true
                                    })
                                } catch (e: Exception) {
                                    e.printStackTrace()
                                    showPinDialog = true
                                }
                            } else {
                                showPinDialog = true
                            }
                        } else {
                            countdownSeconds = 5
                        }
                    }
                )

                // Sensitivity Selection Pills
                CyberCard(title = "Motion Sensitivity (संवेदनशीलता)") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SensitivityPill(
                            title = "Low\nकम",
                            selected = currentSensitivity == "LOW",
                            modifier = Modifier.weight(1f)
                        ) { currentSensitivity = "LOW" }

                        SensitivityPill(
                            title = "Medium\nमध्यम",
                            selected = currentSensitivity == "MEDIUM",
                            modifier = Modifier.weight(1f)
                        ) { currentSensitivity = "MEDIUM" }

                        SensitivityPill(
                            title = "High\nउच्च",
                            selected = currentSensitivity == "HIGH",
                            modifier = Modifier.weight(1f)
                        ) { currentSensitivity = "HIGH" }
                    }
                }

                // Alert Mode Selection (Siren + Vibration, Siren Only, Vibration Only)
                CyberCard(title = "Alert Response Mode (अलर्ट मोड)") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AlertModeRow(
                            title = "Siren + Vibration (सायरन + कंपन)",
                            selected = currentAlertMode == "SIREN_VIBRATION"
                        ) { currentAlertMode = "SIREN_VIBRATION" }

                        AlertModeRow(
                            title = "Siren Only (केवल सायरन)",
                            selected = currentAlertMode == "SIREN_ONLY"
                        ) { currentAlertMode = "SIREN_ONLY" }

                        AlertModeRow(
                            title = "Vibration Only (केवल कंपन)",
                            selected = currentAlertMode == "VIBRATION_ONLY"
                        ) { currentAlertMode = "VIBRATION_ONLY" }
                    }
                }

                // Siren Sound Manager Section
                CyberCard(title = "Siren Sound Settings (सायरन आवाज़ चुनें)") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        // Built-in siren option
                        SirenOptionRow(
                            title = "Built-in Police Siren (डिफ़ॉल्ट पुलिस सायरन)",
                            selected = selectedSiren == "BUILT_IN",
                            onSelect = { selectedSiren = "BUILT_IN" },
                            onPreview = {
                                previewPlayer?.stop()
                                previewPlayer?.release()
                            },
                            showDelete = false
                        )

                        // Custom sirens list
                        customSirens.forEach { siren ->
                            SirenOptionRow(
                                title = siren.name,
                                selected = selectedSiren == siren.path,
                                onSelect = { selectedSiren = siren.path },
                                onPreview = {
                                    try {
                                        previewPlayer?.stop()
                                        previewPlayer?.release()
                                        previewPlayer = MediaPlayer().apply {
                                            setDataSource(siren.path)
                                            prepare()
                                            start()
                                        }
                                    } catch (e: Exception) {
                                        e.printStackTrace()
                                        Toast.makeText(context, "Cannot play audio preview", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                showDelete = true,
                                onDelete = {
                                    if (selectedSiren == siren.path) {
                                        selectedSiren = "BUILT_IN"
                                    }
                                    try { File(siren.path).delete() } catch(e: Exception) {}
                                    val updated = customSirens.filter { it.path != siren.path }
                                    customSirens = updated
                                    saveCustomSirens(prefs, updated)
                                }
                            )
                        }

                        Spacer(modifier = Modifier.height(4.dp))

                        Button(
                            onClick = {
                                try {
                                    audioPickerLauncher.launch(arrayOf("audio/*"))
                                } catch (e: Exception) {
                                    e.printStackTrace()
                                    Toast.makeText(context, "Cannot open file picker: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00F5D4).copy(alpha = 0.2f))
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, tint = Color(0xFF00F5D4))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("+ Add Custom Siren from Phone (सायरन जोड़ें)", color = Color(0xFF00F5D4), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }
                }

                // Smart Face & Intruder Protection Card
                CyberCard(title = "Smart Face Verification & Intruder Protection (फेस गार्ड)") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = {
                                val intent = Intent(context, FaceCheckActivity::class.java).apply {
                                    putExtra("mode", "REGISTER")
                                }
                                context.startActivity(intent)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3A86FF).copy(alpha = 0.2f))
                        ) {
                            Icon(Icons.Default.Face, contentDescription = null, tint = Color(0xFF3A86FF))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("मेरा चेहरा रजिस्टर करें (Register Owner Face)", color = Color(0xFF3A86FF), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }

                        Button(
                            onClick = {
                                showIntruderGallery = true
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF0054).copy(alpha = 0.2f))
                        ) {
                            Icon(Icons.Default.PhotoLibrary, contentDescription = null, tint = Color(0xFFFF0054))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("चोर की फोटो गैलरी (Intruder Photos)", color = Color(0xFFFF0054), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))
            }

            if (showIntruderGallery) {
                IntruderGalleryDialog(onDismiss = { showIntruderGallery = false })
            }

            // 100% Solid Opaque Dark-Red Alarm Triggered Full-Screen Overlay
            if (isTriggered) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF1A0000))
                        .border(4.dp, Color.Red)
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(20.dp)
                    ) {
                        val infiniteTransition = rememberInfiniteTransition(label = "pulse_alarm")
                        val scale by infiniteTransition.animateFloat(
                            initialValue = 1f,
                            targetValue = 1.2f,
                            animationSpec = infiniteRepeatable(
                                animation = tween(500),
                                repeatMode = RepeatMode.Reverse
                            ),
                            label = "alarm_scale"
                        )

                        Box(
                            modifier = Modifier
                                .size(130.dp)
                                .scale(scale)
                                .background(Color.Red, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.Warning,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(72.dp)
                            )
                        }

                        Text(
                            text = "ALARM TRIGGERED!\n🚨 खतरा! अनधिकृत हरकत! 🚨",
                            color = Color.Red,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )

                        Text(
                            text = "Siren & Maximum Volume Locked.\nVolume buttons are disabled. Touch fingerprint or enter PIN to stop:",
                            color = Color.White,
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center
                        )

                        // Fingerprint Quick Unlock Button with safe check
                        if (biometricEnabled) {
                            Button(
                                onClick = {
                                    val biometricManager = BiometricManager.from(context)
                                    val canAuth = try {
                                        biometricManager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.BIOMETRIC_WEAK)
                                    } catch (e: Exception) {
                                        BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE
                                    }

                                    if (canAuth == BiometricManager.BIOMETRIC_SUCCESS) {
                                        try {
                                            onAuthenticateBiometric({
                                                val intent = Intent(context, AntiTheftService::class.java).apply {
                                                    action = AntiTheftService.ACTION_STOP
                                                }
                                                context.startService(intent)
                                            }, { _ ->
                                                pinError = true
                                            })
                                        } catch (e: Exception) {
                                            e.printStackTrace()
                                            pinError = true
                                        }
                                    } else {
                                        Toast.makeText(context, "Biometric sensor unavailable or not configured", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                modifier = Modifier
                                    .width(260.dp)
                                    .height(54.dp),
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00F5D4))
                            ) {
                                Icon(Icons.Default.Fingerprint, contentDescription = null, tint = Color.Black)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Touch Fingerprint (फिंगरप्रिंट)", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            }

                            Text("OR ENTER PIN / या पिन दर्ज करें", color = Color.Gray, fontSize = 12.sp)
                        }

                        OutlinedTextField(
                            value = pinInput,
                            onValueChange = { if (it.length <= 4) pinInput = it },
                            label = { Text("4-Digit PIN") },
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                            singleLine = true,
                            isError = pinError,
                            modifier = Modifier.width(220.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = Color.Red,
                                unfocusedBorderColor = Color.Gray,
                                focusedLabelColor = Color.Red,
                                cursorColor = Color.Red,
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White
                            )
                        )

                        if (pinError) {
                            Text("Incorrect PIN! गलत पिन!", color = Color.Red, fontSize = 12.sp)
                        }

                        Button(
                            onClick = {
                                if (pinInput == storedPin) {
                                    val intent = Intent(context, AntiTheftService::class.java).apply {
                                        action = AntiTheftService.ACTION_STOP
                                    }
                                    context.startService(intent)
                                    pinInput = ""
                                    pinError = false
                                } else {
                                    pinError = true
                                }
                            },
                            modifier = Modifier
                                .width(220.dp)
                                .height(50.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color.Red)
                        ) {
                            Text("Unlock & Stop (अनलॉक)", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        }
                    }
                }
            }
        }
    }

    // PIN Verification Dialog for Deactivation from Main Screen
    if (showPinDialog) {
        AlertDialog(
            onDismissRequest = { showPinDialog = false },
            containerColor = Color(0xFF1C2541),
            title = { Text("Enter PIN (पिन दर्ज करें)", color = Color.White) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Enter your 4-digit PIN to deactivate protection:", color = Color(0xFF94A3B8), fontSize = 13.sp)
                    OutlinedTextField(
                        value = pinInput,
                        onValueChange = { if (it.length <= 4) pinInput = it },
                        label = { Text("4-Digit PIN") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        singleLine = true,
                        isError = pinError,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        )
                    )
                    if (pinError) {
                        Text("Incorrect PIN!", color = Color.Red, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (pinInput == storedPin) {
                            showPinDialog = false
                            pinError = false
                            pinInput = ""
                            actionToPerformAfterPin?.invoke()
                        } else {
                            pinError = true
                        }
                    }
                ) {
                    Text("Verify")
                }
            },
            dismissButton = {
                TextButton(onClick = { showPinDialog = false }) {
                    Text("Cancel", color = Color(0xFF00F5D4))
                }
            }
        )
    }

    // Settings / PIN & Biometric Dialog
    if (showSettingsDialog) {
        var newPinInput by remember { mutableStateOf("") }
        var successMsg by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showSettingsDialog = false },
            containerColor = Color(0xFF1C2541),
            title = { Text("Security Settings (सुरक्षा सेटिंग्स)", color = Color.White) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("Set New 4-Digit PIN (नया पिन सेट करें):", color = Color(0xFF94A3B8), fontSize = 13.sp)
                    OutlinedTextField(
                        value = newPinInput,
                        onValueChange = { if (it.length <= 4) newPinInput = it },
                        label = { Text("New 4-Digit PIN") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        )
                    )

                    Button(
                        onClick = {
                            if (newPinInput.length == 4) {
                                storedPin = newPinInput
                                prefs.edit().putString("user_pin", newPinInput).apply()
                                successMsg = true
                                newPinInput = ""
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Save New PIN")
                    }

                    if (successMsg) {
                        Text("PIN successfully updated!", color = Color(0xFF00F5D4), fontSize = 12.sp)
                    }

                    Divider(color = Color.Gray.copy(alpha = 0.3f))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text("Fingerprint Unlock", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text("Unlock using fingerprint sensor", color = Color(0xFF94A3B8), fontSize = 11.sp)
                        }
                        Switch(
                            checked = biometricEnabled,
                            onCheckedChange = { biometricEnabled = it }
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSettingsDialog = false }) {
                    Text("Close", color = Color(0xFF00F5D4))
                }
            }
        )
    }
}

@Composable
fun CentralShieldButton(isArmed: Boolean, isTriggered: Boolean, countdown: Int, onClick: () -> Unit) {
    val infiniteTransition = rememberInfiniteTransition(label = "shield_pulse")
    val scale by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(1000),
            repeatMode = RepeatMode.Reverse
        ),
        label = "shield_scale"
    )

    val glowColor = when {
        isTriggered -> Color.Red
        countdown > 0 -> Color(0xFFFFB703)
        isArmed -> Color(0xFF00F5D4)
        else -> Color(0xFF3A86FF)
    }

    Box(
        modifier = Modifier
            .size(200.dp)
            .scale(if (isArmed || countdown > 0) scale else 1f)
            .clip(CircleShape)
            .background(
                Brush.radialGradient(
                    colors = listOf(glowColor.copy(alpha = 0.3f), Color.Transparent)
                )
            )
            .border(3.dp, glowColor, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = when {
                    isTriggered -> Icons.Default.Warning
                    countdown > 0 -> Icons.Default.HourglassTop
                    isArmed -> Icons.Default.Lock
                    else -> Icons.Default.Security
                },
                contentDescription = null,
                tint = glowColor,
                modifier = Modifier.size(56.dp)
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = when {
                    isTriggered -> "STOP ALARM"
                    countdown > 0 -> "CANCEL ($countdown)"
                    isArmed -> "ARMED (TAP TO STOP)"
                    else -> "TAP TO ARM"
                },
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                textAlign = TextAlign.Center
            )
            Text(
                text = when {
                    isTriggered -> "खतरा!"
                    countdown > 0 -> "रुकें..."
                    isArmed -> "सुरक्षा सक्रिय"
                    else -> "सुरक्षा शुरू करें"
                },
                color = glowColor,
                fontSize = 11.sp,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
fun CyberCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1C2541).copy(alpha = 0.6f)),
        border = BorderStroke(1.dp, Color(0xFF3A86FF).copy(alpha = 0.3f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = title,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                fontSize = 14.sp
            )
            content()
        }
    }
}

@Composable
fun SensitivityPill(title: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val borderColor = if (selected) Color(0xFF00F5D4) else Color.Transparent
    val bg = if (selected) Color(0xFF00F5D4).copy(alpha = 0.2f) else Color(0xFF0B132B).copy(alpha = 0.5f)

    OutlinedButton(
        onClick = onClick,
        modifier = modifier.height(60.dp),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.5.dp, borderColor),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = bg)
    ) {
        Text(
            text = title,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = if (selected) Color(0xFF00F5D4) else Color(0xFF94A3B8),
            textAlign = TextAlign.Center
        )
    }
}

@Composable
fun AlertModeRow(title: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) Color(0xFF3A86FF).copy(alpha = 0.2f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(title, color = if (selected) Color(0xFF00F5D4) else Color.White, fontSize = 13.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
        RadioButton(
            selected = selected,
            onClick = onClick,
            colors = RadioButtonDefaults.colors(selectedColor = Color(0xFF00F5D4))
        )
    }
}

@Composable
fun SirenOptionRow(
    title: String,
    selected: Boolean,
    onSelect: () -> Unit,
    onPreview: () -> Unit,
    showDelete: Boolean,
    onDelete: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) Color(0xFF00F5D4).copy(alpha = 0.15f) else Color.Transparent)
            .clickable(onClick = onSelect)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
            RadioButton(
                selected = selected,
                onClick = onSelect,
                colors = RadioButtonDefaults.colors(selectedColor = Color(0xFF00F5D4))
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                title,
                color = if (selected) Color(0xFF00F5D4) else Color.White,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onPreview, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.PlayArrow, contentDescription = "Preview", tint = Color(0xFF3A86FF))
            }
            if (showDelete && onDelete != null) {
                IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete", tint = Color.Red)
                }
            }
        }
    }
}

// Safe methods for storing and loading custom sirens in SharedPreferences
fun copyAudioUriToPrivateStorageSafe(context: Context, uri: Uri): String? {
    try {
        var displayName = "siren_${System.currentTimeMillis()}.mp3"
        try {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIndex != -1) {
                        val name = cursor.getString(nameIndex)
                        if (!name.isNullOrBlank()) {
                            displayName = name
                        }
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }

        val sirensDir = File(context.filesDir, "sirens")
        if (!sirensDir.exists()) sirensDir.mkdirs()

        val safeName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val destFile = File(sirensDir, "custom_${System.currentTimeMillis()}_$safeName")

        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(destFile).use { output ->
                input.copyTo(output)
            }
        }
        return destFile.absolutePath
    } catch (e: Exception) {
        e.printStackTrace()
        return null
    }
}

fun loadCustomSirens(prefs: android.content.SharedPreferences): List<SirenItem> {
    val raw = prefs.getString("custom_sirens_list", "") ?: ""
    if (raw.isEmpty()) return emptyList()
    return raw.split("|||").mapNotNull { entry ->
        val parts = entry.split(":::")
        if (parts.size == 2 && File(parts[1]).exists()) {
            SirenItem(parts[0], parts[1])
        } else null
    }
}

fun saveCustomSirens(prefs: android.content.SharedPreferences, list: List<SirenItem>) {
    val raw = list.joinToString("|||") { "${it.name}:::${it.path}" }
    prefs.edit().putString("custom_sirens_list", raw).apply()
}

data class IntruderItem(val file: File, val timestamp: String)

@Composable
fun IntruderGalleryDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var intruderPhotos by remember { mutableStateOf(loadIntruderPhotos(context)) }
    var previewFile by remember { mutableStateOf<File?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF1C2541),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text("Intruder Gallery (चोर गैलरी)", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                if (intruderPhotos.isNotEmpty()) {
                    TextButton(onClick = {
                        intruderPhotos.forEach { it.file.delete() }
                        intruderPhotos = emptyList()
                    }) {
                        Text("Delete All", color = Color.Red, fontSize = 12.sp)
                    }
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(350.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (intruderPhotos.isEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth().height(250.dp), contentAlignment = Alignment.Center) {
                        Text("No intruder photos captured yet.\nसुरक्षित है!", color = Color(0xFF94A3B8), textAlign = TextAlign.Center)
                    }
                } else {
                    intruderPhotos.forEach { item ->
                        Card(
                            modifier = Modifier.fillMaxWidth().clickable { previewFile = item.file },
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF0B132B))
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp).fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    androidx.compose.foundation.Image(
                                        painter = coil.compose.rememberAsyncImagePainter(item.file),
                                        contentDescription = null,
                                        modifier = Modifier.size(50.dp).clip(RoundedCornerShape(8.dp))
                                    )
                                    Column {
                                        Text("Intruder Selfie", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                        Text(item.timestamp, color = Color(0xFF94A3B8), fontSize = 11.sp)
                                    }
                                }
                                IconButton(onClick = {
                                    item.file.delete()
                                    intruderPhotos = loadIntruderPhotos(context)
                                }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete", tint = Color.Red)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text("Close")
            }
        }
    )

    previewFile?.let { file ->
        AlertDialog(
            onDismissRequest = { previewFile = null },
            containerColor = Color.Black,
            title = { Text("Intruder Preview", color = Color.White) },
            text = {
                Box(modifier = Modifier.fillMaxWidth().height(400.dp), contentAlignment = Alignment.Center) {
                    androidx.compose.foundation.Image(
                        painter = coil.compose.rememberAsyncImagePainter(file),
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            },
            confirmButton = {
                Button(onClick = { previewFile = null }) {
                    Text("Close")
                }
            }
        )
    }
}

fun loadIntruderPhotos(context: Context): List<IntruderItem> {
    val dir = File(context.filesDir, "intruders")
    if (!dir.exists()) return emptyList()
    val files = dir.listFiles { file -> file.extension.lowercase() == "jpg" } ?: return emptyList()
    val sdf = SimpleDateFormat("dd MMM yyyy, HH:mm:ss", Locale.getDefault())
    return files.sortedByDescending { it.lastModified() }.map { file ->
        IntruderItem(file, sdf.format(Date(file.lastModified())))
    }
}

