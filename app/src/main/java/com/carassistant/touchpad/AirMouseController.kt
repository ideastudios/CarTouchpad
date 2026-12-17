package com.carassistant.touchpad

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * Gyroscope-based Air Mouse ("飞鼠") controller.
 *
 * Uses gravity-projected world yaw (ω · ĝ) so horizontal left/right pointing works
 * naturally at ANY phone tilt angle (flat in hand, 45° natural hold, or 90° upright),
 * combined with pitch (ωx) for up/down aiming, soft-knee deadzone against car vibration,
 * exponential smoothing, and brief tap-jolt stabilization.
 */
class AirMouseController(
    context: Context,
    private val onMoveDelta: (dx: Float, dy: Float) -> Unit
) : SensorEventListener {

    private val sensorManager = context.applicationContext.getSystemService(SensorManager::class.java)
    private val gyroSensor: Sensor? =
        sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
            ?: sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE_UNCALIBRATED)
    private val gravitySensor: Sensor? =
        sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    val isSupported: Boolean
        get() = gyroSensor != null

    var isRunning: Boolean = false
        private set

    private var carLongEdgePx: Float = 1920f
    private var sensitivityMultiplier: Float = 1.0f

    // Normalized gravity vector in phone coordinates (defaults to 45° natural portrait hold)
    private var gx = 0f
    private var gy = 0.707f
    private var gz = 0.707f

    private var lastTimestampNs: Long = 0L
    private var smoothedYaw = 0f
    private var smoothedPitch = 0f

    // Brief freeze window when user taps the screen so thumb impact doesn't jolt the cursor off target
    @Volatile
    private var stabilizeUntilNs: Long = 0L

    fun setTargetDisplaySize(width: Int, height: Int) {
        if (width > 0 && height > 0) {
            carLongEdgePx = max(width, height).toFloat()
        }
    }

    fun setSensitivityLevel(level: Int) {
        sensitivityMultiplier = when (level) {
            AppPreferences.AIR_MOUSE_LOW -> 0.78f
            AppPreferences.AIR_MOUSE_HIGH -> 1.48f
            else -> 1.08f
        }
    }

    fun suppressBriefJolt(durationMs: Long = 110L) {
        stabilizeUntilNs = System.nanoTime() + durationMs * 1_000_000L
    }

    fun start(): Boolean {
        val sm = sensorManager ?: return false
        val gyro = gyroSensor ?: return false
        if (isRunning) return true

        lastTimestampNs = 0L
        smoothedYaw = 0f
        smoothedPitch = 0f
        stabilizeUntilNs = 0L
        gx = 0f
        gy = 0.707f
        gz = 0.707f
        val registered = sm.registerListener(this, gyro, SensorManager.SENSOR_DELAY_GAME)
        if (!registered) {
            TouchpadLogger.error("陀螺仪飞鼠启动失败 (sensor=${gyro.name})")
            return false
        }
        gravitySensor?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
        isRunning = true
        TouchpadLogger.log("陀螺仪飞鼠已启动 (sensor=${gyro.name})")
        return true
    }

    fun stop() {
        if (!isRunning) return
        sensorManager?.unregisterListener(this)
        isRunning = false
        lastTimestampNs = 0L
        smoothedYaw = 0f
        smoothedPitch = 0f
        TouchpadLogger.log("陀螺仪飞鼠已停止")
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_GRAVITY -> {
                updateGravity(event.values[0], event.values[1], event.values[2], alpha = 0.35f)
            }
            Sensor.TYPE_ACCELEROMETER -> {
                updateGravity(event.values[0], event.values[1], event.values[2], alpha = 0.12f)
            }
            Sensor.TYPE_GYROSCOPE -> {
                handleGyro(event.values[0], event.values[1], event.values[2], event.timestamp)
            }
            Sensor.TYPE_GYROSCOPE_UNCALIBRATED -> {
                val wx = if (event.values.size >= 6) event.values[0] - event.values[3] else event.values[0]
                val wy = if (event.values.size >= 6) event.values[1] - event.values[4] else event.values[1]
                val wz = if (event.values.size >= 6) event.values[2] - event.values[5] else event.values[2]
                handleGyro(wx, wy, wz, event.timestamp)
            }
        }
    }

    private fun updateGravity(x: Float, y: Float, z: Float, alpha: Float) {
        val norm = sqrt(x * x + y * y + z * z)
        if (norm < 1.0f) return
        val nx = x / norm
        val ny = y / norm
        val nz = z / norm
        gx = gx * (1f - alpha) + nx * alpha
        gy = gy * (1f - alpha) + ny * alpha
        gz = gz * (1f - alpha) + nz * alpha
        val gNorm = sqrt(gx * gx + gy * gy + gz * gz)
        if (gNorm > 0.001f) {
            gx /= gNorm
            gy /= gNorm
            gz /= gNorm
        }
    }

    private fun handleGyro(wx: Float, wy: Float, wz: Float, timestampNs: Long) {
        if (lastTimestampNs == 0L) {
            lastTimestampNs = timestampNs
            return
        }
        val dt = (timestampNs - lastTimestampNs) * 1e-9f
        lastTimestampNs = timestampNs
        if (dt <= 0f || dt > 0.1f) return

        // Suppress micro-jolt right as finger taps down on the screen
        if (System.nanoTime() < stabilizeUntilNs) {
            smoothedYaw *= 0.5f
            smoothedPitch *= 0.5f
            return
        }

        // World-vertical yaw rate (rad/s): works at ANY phone holding angle (flat, 45°, or upright)
        val rawYaw = wx * gx + wy * gy + wz * gz
        // Phone pitch rate (rad/s): tilting phone top up/down
        val rawPitch = wx

        // Low-pass filter to remove engine/hand micro-vibration while keeping responsiveness crisp
        val alpha = 0.65f
        smoothedYaw = smoothedYaw * (1f - alpha) + rawYaw * alpha
        smoothedPitch = smoothedPitch * (1f - alpha) + rawPitch * alpha

        val effYaw = applySoftDeadzone(smoothedYaw, DEADZONE_RAD_S)
        val effPitch = applySoftDeadzone(smoothedPitch, DEADZONE_RAD_S)
        if (effYaw == 0f && effPitch == 0f) return

        val angularSpeed = hypot(effYaw, effPitch)
        // Responsive pointer acceleration: nimble across the entire car screen with subtle precision at slow speeds
        val accelGain = (0.92f + 0.72f * angularSpeed.pow(0.6f)).coerceIn(0.92f, 2.85f)
        val pxPerRad = carLongEdgePx * BASE_GAIN_PER_RAD * sensitivityMultiplier * accelGain

        // Turning phone right => negative yaw => positive dx; pitching phone up => positive wx => negative dy
        val dx = -effYaw * dt * pxPerRad
        val dy = -effPitch * dt * pxPerRad

        if (abs(dx) >= 0.15f || abs(dy) >= 0.15f) {
            onMoveDelta(dx, dy)
        }
    }

    private fun applySoftDeadzone(value: Float, deadzone: Float): Float {
        val mag = abs(value)
        if (mag <= deadzone) return 0f
        return sign(value) * (mag - deadzone)
    }

    companion object {
        private const val DEADZONE_RAD_S = 0.022f
        private const val BASE_GAIN_PER_RAD = 1.68f
    }
}
