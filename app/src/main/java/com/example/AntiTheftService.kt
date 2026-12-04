package com.example

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import kotlin.math.sin
import kotlin.math.sqrt

object GuardState {
    private val _isArmed = MutableStateFlow(false)
    val isArmed: StateFlow<Boolean> = _isArmed

    private val _isTriggered = MutableStateFlow(false)
    val isTriggered: StateFlow<Boolean> = _isTriggered

    private val _sensitivity = MutableStateFlow("MEDIUM") // LOW, MEDIUM, HIGH
    val sensitivity: StateFlow<String> = _sensitivity

    private val _alertMode = MutableStateFlow("SIREN_VIBRATION") // SIREN_VIBRATION, SIREN_ONLY, VIBRATION_ONLY
    val alertMode: StateFlow<String> = _alertMode

    private val _selectedSirenPath = MutableStateFlow("BUILT_IN")
    val selectedSirenPath: StateFlow<String> = _selectedSirenPath

    fun setArmed(armed: Boolean) { _isArmed.value = armed }
    fun setTriggered(triggered: Boolean) { _isTriggered.value = triggered }
    fun setSensitivity(sens: String) { _sensitivity.value = sens }
    fun setAlertMode(mode: String) { _alertMode.value = mode }
    fun setSelectedSirenPath(path: String) { _selectedSirenPath.value = path }
}

class AntiTheftService : Service(), SensorEventListener {

    private lateinit var sensorManager: SensorManager
    private var accelerometer: Sensor? = null
    private var gyroscope: Sensor? = null

    private var vibrator: Vibrator? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var audioManager: AudioManager? = null

    private var mediaPlayer: MediaPlayer? = null
    private var audioTrack: AudioTrack? = null
    private var serviceJob = SupervisorJob()
    private var serviceScope = CoroutineScope(Dispatchers.Default + serviceJob)

    private var lastAccelX = 0f
    private var lastAccelY = 0f
    private var lastAccelZ = 0f
    private var isInitialized = false

    private val NOTIFICATION_ID = 1002
    private val CHANNEL_ID = "suraksha_guard_secure_channel"

    companion object {
        const val ACTION_START = "ACTION_START"
        const val ACTION_STOP = "ACTION_STOP"
        const val ACTION_TRIGGER = "ACTION_TRIGGER"
    }

    override fun onCreate() {
        super.onCreate()
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        gyroscope = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vibratorManager = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            vibratorManager.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }

        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SurakshaGuard::SecureWakeLock")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                startForegroundServiceWithNotification()
                registerSensors()
                wakeLock?.acquire(10 * 60 * 60 * 1000L) // 10 hours max
                GuardState.setArmed(true)
                GuardState.setTriggered(false)
            }
            ACTION_STOP -> {
                stopAlarmAndVibration()
                unregisterSensors()
                if (wakeLock?.isHeld == true) {
                    wakeLock?.release()
                }
                GuardState.setArmed(false)
                GuardState.setTriggered(false)
                stopForeground(true)
                stopSelf()
            }
            ACTION_TRIGGER -> {
                triggerAlarm()
            }
        }
        return START_STICKY
    }

    private fun startForegroundServiceWithNotification() {
        val channelName = "Suraksha Guard Active Cyber Protection"
        val channel = NotificationChannel(CHANNEL_ID, channelName, NotificationManager.IMPORTANCE_LOW).apply {
            description = "Keeps Suraksha Guard active and secure in background"
        }
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.createNotificationChannel(channel)

        val notificationIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, notificationIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Suraksha Guard (सुरक्षा गार्ड)")
            .setContentText("Anti-theft cyber guard is armed & watching...")
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()

        startForeground(NOTIFICATION_ID, notification)
    }

    private fun registerSensors() {
        accelerometer?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
        gyroscope?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
    }

    private fun unregisterSensors() {
        sensorManager.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null) return
        if (!GuardState.isArmed.value || GuardState.isTriggered.value) return

        val sens = GuardState.sensitivity.value
        val threshold = when (sens) {
            "LOW" -> 3.2f
            "HIGH" -> 0.5f
            else -> 1.5f // MEDIUM
        }

        if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
            val x = event.values[0]
            val y = event.values[1]
            val z = event.values[2]

            if (!isInitialized) {
                lastAccelX = x
                lastAccelY = y
                lastAccelZ = z
                isInitialized = true
                return
            }

            val deltaX = kotlin.math.abs(lastAccelX - x)
            val deltaY = kotlin.math.abs(lastAccelY - y)
            val deltaZ = kotlin.math.abs(lastAccelZ - z)

            lastAccelX = x
            lastAccelY = y
            lastAccelZ = z

            val totalMovement = sqrt((deltaX * deltaX + deltaY * deltaY + deltaZ * deltaZ).toDouble()).toFloat()
            if (totalMovement > threshold) {
                triggerFaceCheckOrAlarm()
            }
        } else if (event.sensor.type == Sensor.TYPE_GYROSCOPE) {
            val rotX = kotlin.math.abs(event.values[0])
            val rotY = kotlin.math.abs(event.values[1])
            val rotZ = kotlin.math.abs(event.values[2])
            val gyroThreshold = when (sens) {
                "LOW" -> 2.2f
                "HIGH" -> 0.3f
                else -> 0.8f
            }
            if (rotX > gyroThreshold || rotY > gyroThreshold || rotZ > gyroThreshold) {
                triggerFaceCheckOrAlarm()
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun triggerFaceCheckOrAlarm() {
        if (GuardState.isTriggered.value) return
        try {
            val intent = Intent(this, FaceCheckActivity::class.java).apply {
                putExtra("mode", "CHECK")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            startActivity(intent)
        } catch (e: Exception) {
            e.printStackTrace()
            triggerAlarm()
        }
    }

    private fun triggerAlarm() {
        if (GuardState.isTriggered.value) return
        GuardState.setTriggered(true)

        val mode = GuardState.alertMode.value
        val sirenPath = GuardState.selectedSirenPath.value

        // 1. Play Siren if enabled
        if (mode == "SIREN_VIBRATION" || mode == "SIREN_ONLY") {
            playSirenSound(sirenPath)
        }

        // 2. Play Vibration if enabled
        if (mode == "SIREN_VIBRATION" || mode == "VIBRATION_ONLY") {
            startContinuousVibration()
        }

        // 3. Maximum Volume Lock Loop (forces max STREAM_ALARM volume every 200ms)
        serviceScope.launch {
            while (GuardState.isTriggered.value) {
                try {
                    audioManager?.let { am ->
                        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
                        am.setStreamVolume(AudioManager.STREAM_ALARM, maxVol, 0)
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }
                delay(200L)
            }
        }
    }

    private fun playSirenSound(path: String) {
        try {
            audioManager?.setStreamVolume(
                AudioManager.STREAM_ALARM,
                audioManager?.getStreamMaxVolume(AudioManager.STREAM_ALARM) ?: 15,
                0
            )

            if (path == "BUILT_IN") {
                playBuiltInPoliceSiren()
            } else {
                val file = File(path)
                if (file.exists()) {
                    mediaPlayer = MediaPlayer().apply {
                        setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ALARM)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build()
                        )
                        setDataSource(file.absolutePath)
                        isLooping = true
                        prepare()
                        start()
                    }
                } else {
                    playBuiltInPoliceSiren()
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
            playBuiltInPoliceSiren()
        }
    }

    private fun playBuiltInPoliceSiren() {
        serviceScope.launch(Dispatchers.IO) {
            try {
                val sampleRate = 16000
                val bufSize = AudioTrack.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                )
                audioTrack = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(bufSize * 2)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()

                audioTrack?.play()

                val buffer = ShortArray(sampleRate) // 1 second loop
                var angle = 0.0
                while (GuardState.isTriggered.value && audioTrack != null) {
                    // Generate wailing police siren frequency sweep 500Hz to 1200Hz
                    for (i in buffer.indices) {
                        val progress = (i.toDouble() / sampleRate) * 2.0 * Math.PI
                        val currentFreq = 600.0 + 600.0 * sin(progress * 2.0) // oscillating freq
                        angle += 2.0 * Math.PI * currentFreq / sampleRate
                        buffer[i] = (sin(angle) * Short.MAX_VALUE).toInt().toShort()
                    }
                    audioTrack?.write(buffer, 0, buffer.size)
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    private fun startContinuousVibration() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val effect = VibrationEffect.createWaveform(
                    longArrayOf(0, 400, 150, 400, 150, 600),
                    0
                )
                vibrator?.vibrate(effect)
            } else {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(longArrayOf(0, 400, 150, 400), 0)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun stopAlarmAndVibration() {
        try {
            vibrator?.cancel()
        } catch (e: Exception) {
            e.printStackTrace()
        }

        try {
            mediaPlayer?.stop()
            mediaPlayer?.release()
            mediaPlayer = null
        } catch (e: Exception) {
            e.printStackTrace()
        }

        try {
            audioTrack?.stop()
            audioTrack?.release()
            audioTrack = null
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        serviceJob.cancel()
        stopAlarmAndVibration()
        unregisterSensors()
        if (wakeLock?.isHeld == true) {
            wakeLock?.release()
        }
        GuardState.setArmed(false)
        GuardState.setTriggered(false)
    }
}
