package com.fninfohouse.rede.walk

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Navegação por passos (PDR): conta passos pelo acelerômetro e usa a bússola/giroscópio
 * para saber a direção. Celular em pé, câmera traseira apontando para frente.
 */
class PdrTracker(ctx: Context, private val stepLen: () -> Float, private val onStep: (x: Float, y: Float, heading: Float) -> Unit) :
    SensorEventListener {

    private val sm = ctx.getSystemService(SensorManager::class.java)
    private val rot = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) ?: sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
    private val acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    var x = 0f; private set
    var y = 0f; private set
    var heading = 0f; private set   // radianos, 0 = norte
    var steps = 0; private set
    var paused = false

    private val rMat = FloatArray(9)
    private val rRemap = FloatArray(9)
    private val orient = FloatArray(3)

    // detecção de pico
    private var smooth = 0f
    private var lastPeak = 0L
    private var rising = false
    private var prev = 0f

    val hasCompass get() = rot != null

    fun start() {
        rot?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        acc?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }

    fun stop() = sm.unregisterListener(this)

    fun reset() { x = 0f; y = 0f; steps = 0 }

    override fun onSensorChanged(e: SensorEvent) {
        when (e.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR, Sensor.TYPE_GAME_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rMat, e.values)
                // celular em pé (retrato), câmera para frente
                SensorManager.remapCoordinateSystem(rMat, SensorManager.AXIS_X, SensorManager.AXIS_Z, rRemap)
                SensorManager.getOrientation(rRemap, orient)
                heading = orient[0]
            }
            Sensor.TYPE_ACCELEROMETER -> {
                val m = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]) - SensorManager.GRAVITY_EARTH
                smooth = smooth * 0.8f + m * 0.2f
                val now = System.currentTimeMillis()
                if (smooth > prev) rising = true
                else if (rising && prev > 1.1f && now - lastPeak > 320) {
                    rising = false
                    lastPeak = now
                    if (!paused) step()
                } else if (smooth < prev) rising = false
                prev = smooth
            }
        }
    }

    fun step() {
        val l = stepLen()
        x += l * sin(heading)
        y -= l * cos(heading)
        steps++
        onStep(x, y, heading)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
