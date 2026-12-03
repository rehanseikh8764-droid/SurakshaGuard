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
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.sqrt

object GuardState {
    private val _isArmed = MutableStateFlow(false)
    val isArmed: StateFlow<Boolean> = _isArmed

    private val _isTriggered = MutableStateFlow(false)
    val isTriggered: StateFlow<Boolean> = _isTriggered

    private val _sensitivity = MutableStateFlow("MEDIUM") // LOW, MEDIUM, HIGH
    val sensitivity: StateFlow<String> = _sensitivity

    fun setArmed(armed: Boolean) {
        _isArmed.value = armed
    }

    fun setTriggered(triggered: Boolean) {
        _isTriggered.value = triggered
    }

    fun setSensitivity(sens: String) {
        _sensitivity.value = sens
    }
}

class AntiTheftService : Service(), SensorEventListener {

    private lateinit var sensorManager: SensorManager
    private var accelerometer: Sensor? = null
    private var gyroscope: Sensor? = null

    private var vibrator: Vibrator? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private var lastAccelX = 0f
    private var lastAccelY = 0f
    private var lastAccelZ = 0f
    private var isInitialized = false

    private val NOTIFICATION_ID = 1001
    private val CHANNEL_ID = "suraksha_guard_channel"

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

        vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vibratorManager = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            vibratorManager.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }

        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SurakshaGuard::AntiTheftWakeLock")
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
                stopVibration()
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
        val channelName = "Suraksha Guard Active Protection"
        val channel = NotificationChannel(CHANNEL_ID, channelName, NotificationManager.IMPORTANCE_LOW).apply {
            description = "Keeps Suraksha Guard active in the background"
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
            .setContentText("Anti-theft protection is active & watching...")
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
            "LOW" -> 3.5f
            "HIGH" -> 0.6f
            else -> 1.8f // MEDIUM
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
                triggerAlarm()
            }
        } else if (event.sensor.type == Sensor.TYPE_GYROSCOPE) {
            val rotX = kotlin.math.abs(event.values[0])
            val rotY = kotlin.math.abs(event.values[1])
            val rotZ = kotlin.math.abs(event.values[2])
            val gyroThreshold = when (sens) {
                "LOW" -> 2.5f
                "HIGH" -> 0.35f
                else -> 1.0f
            }
            if (rotX > gyroThreshold || rotY > gyroThreshold || rotZ > gyroThreshold) {
                triggerAlarm()
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun triggerAlarm() {
        if (GuardState.isTriggered.value) return
        GuardState.setTriggered(true)

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val effect = VibrationEffect.createWaveform(
                    longArrayOf(0, 500, 200, 500, 200, 800),
                    0
                )
                vibrator?.vibrate(effect)
            } else {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(longArrayOf(0, 500, 200, 500), 0)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun stopVibration() {
        try {
            vibrator?.cancel()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        stopVibration()
        unregisterSensors()
        if (wakeLock?.isHeld == true) {
            wakeLock?.release()
        }
        GuardState.setArmed(false)
        GuardState.setTriggered(false)
    }
}
