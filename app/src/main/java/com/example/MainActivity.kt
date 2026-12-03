package com.example

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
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

class MainActivity : ComponentActivity() {

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        // Permission handled
    }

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
                SurakshaGuardApp()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SurakshaGuardApp() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("suraksha_prefs", Context.MODE_PRIVATE) }

    var storedPin by remember { mutableStateOf(prefs.getString("user_pin", "1234") ?: "1234") }
    var currentSensitivity by remember { mutableStateOf(prefs.getString("sensitivity", "MEDIUM") ?: "MEDIUM") }

    val isArmed by GuardState.isArmed.collectAsState()
    val isTriggered by GuardState.isTriggered.collectAsState()

    var countdownSeconds by remember { mutableStateOf(0) }
    var showPinDialog by remember { mutableStateOf(false) }
    var showChangePinDialog by remember { mutableStateOf(false) }
    var pinInput by remember { mutableStateOf("") }
    var pinError by remember { mutableStateOf(false) }
    var actionToPerformAfterPin by remember { mutableStateOf<(() -> Unit)?>(null) }

    // Update GuardState sensitivity
    LaunchedEffect(currentSensitivity) {
        GuardState.setSensitivity(currentSensitivity)
        prefs.edit().putString("sensitivity", currentSensitivity).apply()
    }

    // Countdown effect
    LaunchedEffect(countdownSeconds) {
        if (countdownSeconds > 0) {
            delay(1000L)
            countdownSeconds--
            if (countdownSeconds == 0) {
                // Start AntiTheftService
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

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Security,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text("Suraksha Guard", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Text("सुरक्षा गार्ड • Anti-Theft Guard", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { showChangePinDialog = true }) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings / PIN", tint = MaterialTheme.colorScheme.onSurface)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                )
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(MaterialTheme.colorScheme.background)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                // Status Banner / Shield Card
                StatusShieldCard(
                    isArmed = isArmed,
                    isTriggered = isTriggered,
                    countdown = countdownSeconds
                )

                // Sensitivity Selection
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "Motion Sensitivity (संवेदनशीलता)",
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 15.sp
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "High triggers on the slightest touch or lift.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(12.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SensitivityButton(
                                title = "Low\nकम",
                                selected = currentSensitivity == "LOW",
                                modifier = Modifier.weight(1f)
                            ) { currentSensitivity = "LOW" }

                            SensitivityButton(
                                title = "Medium\nमध्यम",
                                selected = currentSensitivity == "MEDIUM",
                                modifier = Modifier.weight(1f)
                            ) { currentSensitivity = "MEDIUM" }

                            SensitivityButton(
                                title = "High\nउच्च",
                                selected = currentSensitivity == "HIGH",
                                modifier = Modifier.weight(1f)
                            ) { currentSensitivity = "HIGH" }
                        }
                    }
                }

                // Activate / Deactivate Button
                Spacer(modifier = Modifier.height(10.dp))

                if (countdownSeconds > 0) {
                    Button(
                        onClick = { countdownSeconds = 0 },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    ) {
                        Text("Cancel Activation (रद्द करें)", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                } else if (isArmed) {
                    Button(
                        onClick = {
                            // Require PIN to stop
                            actionToPerformAfterPin = {
                                val intent = Intent(context, AntiTheftService::class.java).apply {
                                    action = AntiTheftService.ACTION_STOP
                                }
                                context.startService(intent)
                            }
                            pinInput = ""
                            pinError = false
                            showPinDialog = true
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    ) {
                        Icon(Icons.Default.Lock, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Deactivate Protection (सुरक्षा बंद करें)", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                } else {
                    Button(
                        onClick = {
                            countdownSeconds = 5
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Activate Protection (सुरक्षा शुरू करें)", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                }

                // Instructions & Features info
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.2f))
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("How it works / कैसे काम करता है:", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        InstructionRow("1.", "Press Activate and place your phone flat or secure.")
                        InstructionRow("2.", "5s countdown gives you time to put phone down.")
                        InstructionRow("3.", "If anyone touches, tilts, or lifts phone, continuous vibration alert triggers immediately.")
                        InstructionRow("4.", "Volume buttons CANNOT stop the vibration. Only entering your 4-digit PIN stops it.")
                    }
                }
            }

            // Triggered Alarm Full Screen Overlay
            if (isTriggered) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.95f))
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(20.dp)
                    ) {
                        val infiniteTransition = rememberInfiniteTransition(label = "pulse")
                        val scaleDuration = 600
                        val scale by infiniteTransition.animateFloat(
                            initialValue = 1f,
                            targetValue = 1.15f,
                            animationSpec = infiniteRepeatable(
                                animation = tween(scaleDuration),
                                repeatMode = RepeatMode.Reverse
                            ),
                            label = "scale"
                        )

                        Box(
                            modifier = Modifier
                                .size(120.dp)
                                .scale(scale)
                                .background(Color.Red, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.Vibration,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(64.dp)
                            )
                        }

                        Text(
                            text = "ALARM TRIGGERED!\nखतरा! अनधिकृत हरकत!",
                            color = Color.Red,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )

                        Text(
                            text = "Continuous vibration active. Volume buttons are disabled.\nEnter your 4-digit PIN to stop:",
                            color = Color.White,
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center
                        )

                        OutlinedTextField(
                            value = pinInput,
                            onValueChange = { if (it.length <= 4) pinInput = it },
                            label = { Text("Enter 4-Digit PIN") },
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                            singleLine = true,
                            isError = pinError,
                            modifier = Modifier.width(220.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = Color.Red,
                                unfocusedBorderColor = Color.Gray,
                                focusedLabelColor = Color.Red,
                                cursorColor = Color.Red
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
                            Text("Unlock & Stop (अनलॉक करें)", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        }
                    }
                }
            }
        }
    }

    // PIN Verification Dialog for Deactivation
    if (showPinDialog) {
        AlertDialog(
            onDismissRequest = { showPinDialog = false },
            title = { Text("Enter PIN (पिन दर्ज करें)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Enter your 4-digit PIN to deactivate protection:")
                    OutlinedTextField(
                        value = pinInput,
                        onValueChange = { if (it.length <= 4) pinInput = it },
                        label = { Text("4-Digit PIN") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        singleLine = true,
                        isError = pinError
                    )
                    if (pinError) {
                        Text("Incorrect PIN!", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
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
                    Text("Cancel")
                }
            }
        )
    }

    // Change PIN Dialog
    if (showChangePinDialog) {
        var oldPin by remember { mutableStateOf("") }
        var newPin by remember { mutableStateOf("") }
        var confirmPin by remember { mutableStateOf("") }
        var changeError by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { showChangePinDialog = false },
            title = { Text("Change 4-Digit PIN (पिन बदलें)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = oldPin,
                        onValueChange = { if (it.length <= 4) oldPin = it },
                        label = { Text("Current PIN (Default: 1234)") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = newPin,
                        onValueChange = { if (it.length <= 4) newPin = it },
                        label = { Text("New 4-Digit PIN") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = confirmPin,
                        onValueChange = { if (it.length <= 4) confirmPin = it },
                        label = { Text("Confirm New PIN") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        singleLine = true
                    )
                    if (changeError != null) {
                        Text(changeError!!, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (oldPin != storedPin) {
                            changeError = "Current PIN is incorrect!"
                        } else if (newPin.length != 4) {
                            changeError = "New PIN must be 4 digits!"
                        } else if (newPin != confirmPin) {
                            changeError = "New PINs do not match!"
                        } else {
                            storedPin = newPin
                            prefs.edit().putString("user_pin", newPin).apply()
                            showChangePinDialog = false
                        }
                    }
                ) {
                    Text("Save PIN")
                }
            },
            dismissButton = {
                TextButton(onClick = { showChangePinDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
fun StatusShieldCard(isArmed: Boolean, isTriggered: Boolean, countdown: Int) {
    val backgroundColor = when {
        isTriggered -> MaterialTheme.colorScheme.errorContainer
        countdown > 0 -> MaterialTheme.colorScheme.tertiaryContainer
        isArmed -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }

    val contentColor = when {
        isTriggered -> MaterialTheme.colorScheme.onErrorContainer
        countdown > 0 -> MaterialTheme.colorScheme.onTertiaryContainer
        isArmed -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = backgroundColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = when {
                    isTriggered -> Icons.Default.Vibration
                    countdown > 0 -> Icons.Default.NotificationsActive
                    isArmed -> Icons.Default.Lock
                    else -> Icons.Default.LockOpen
                },
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(56.dp)
            )

            Text(
                text = when {
                    isTriggered -> "ALARM TRIGGERED! (खतरा!)"
                    countdown > 0 -> "GET READY! ($countdown s)"
                    isArmed -> "GUARD ARMED & ACTIVE\nसुरक्षा सक्रिय है"
                    else -> "GUARD INACTIVE\nसुरक्षा बंद है"
                },
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
                color = contentColor,
                textAlign = TextAlign.Center
            )

            Text(
                text = when {
                    isTriggered -> "Motion detected! Vibration active."
                    countdown > 0 -> "Place phone on a secure flat surface."
                    isArmed -> "Watching for any touch, tilt or movement in background..."
                    else -> "Tap Activate Protection below to start guard."
                },
                fontSize = 13.sp,
                color = contentColor.copy(alpha = 0.8f),
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
fun SensitivityButton(title: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val borderColor = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent
    val bg = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.15f) else MaterialTheme.colorScheme.surface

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
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
fun InstructionRow(number: String, text: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(number, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
    }
}
