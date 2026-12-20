package com.fninfohouse.rede.walk

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Navegação por passos (PDR) com mais precisão:
 * - direção pelo giroscópio (GAME_ROTATION_VECTOR), que não sofre com metal/fiação dentro de casa,
 *   alinhada ao norte pela bússola só no início;
 * - direção média durante cada passo (evita "zigue-zague" do balanço do braço);
 * - detecção de passo com limiar adaptativo;
 * - tamanho do passo variável (fórmula de Weinberg) calibrado pelo usuário.
 * Celular em pé, câmera traseira para frente.
 */
class PdrTracker(
    ctx: Context,
    private val kWeinberg: () -> Float,
    private val onStep: (x: Float, y: Float, heading: Float) -> Unit
) : SensorEventListener {

    private val sm = ctx.getSystemService(SensorManager::class.java)
    private val game = sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
    private val rot = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val acc = sm.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION) ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val linear = acc?.type == Sensor.TYPE_LINEAR_ACCELERATION

    var x = 0f; private set
    var y = 0f; private set
    var heading = 0f; private set   // radianos, 0 = norte
    var steps = 0; private set
    var paused = false
    /** amplitude bruta (aMax-aMin)^0.25 de cada passo – usada na calibração */
    val stepFactors = mutableListOf<Float>()

    private val rMat = FloatArray(9); private val rRemap = FloatArray(9); private val orient = FloatArray(3)
    private var gameYaw = 0f; private var magYaw = 0f
    private var offset: Float? = null
    private var magSamples = 0; private var offSin = 0.0; private var offCos = 0.0

    // passo
    private var smooth = 0f; private var prev = 0f; private var rising = false
    private var lastPeak = 0L
    private var aMax = -99f; private var aMin = 99f
    private var avgPeak = 1.6f
    private var hSin = 0.0; private var hCos = 0.0

    val hasCompass get() = game != null || rot != null

    fun start() {
        (game ?: rot)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        if (game != null) rot?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
        acc?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }

    fun stop() = sm.unregisterListener(this)

    private fun yawOf(v: FloatArray): Float {
        SensorManager.getRotationMatrixFromVector(rMat, v)
        SensorManager.remapCoordinateSystem(rMat, SensorManager.AXIS_X, SensorManager.AXIS_Z, rRemap)
        SensorManager.getOrientation(rRemap, orient)
        return orient[0]
    }

    override fun onSensorChanged(e: SensorEvent) {
        when (e.sensor.type) {
            Sensor.TYPE_GAME_ROTATION_VECTOR -> {
                gameYaw = yawOf(e.values)
                heading = gameYaw + (offset ?: 0f)
            }
            Sensor.TYPE_ROTATION_VECTOR -> {
                magYaw = yawOf(e.values)
                if (game == null) heading = magYaw
                else if (magSamples < 40) {
                    // alinha o giroscópio ao norte usando a média dos primeiros segundos da bússola
                    val d = magYaw - gameYaw
                    offSin += sin(d); offCos += cos(d); magSamples++
                    offset = atan2(offSin, offCos).toFloat()
                }
            }
            Sensor.TYPE_LINEAR_ACCELERATION, Sensor.TYPE_ACCELEROMETER -> {
                var m = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2])
                if (!linear) m -= SensorManager.GRAVITY_EARTH
                smooth = smooth * 0.75f + m * 0.25f
                aMax = maxOf(aMax, smooth); aMin = minOf(aMin, smooth)
                // direção média ao longo do passo
                hSin += sin(heading); hCos += cos(heading)
                val now = System.currentTimeMillis()
                val thr = (avgPeak * 0.45f).coerceIn(0.6f, 2.5f)
                if (smooth > prev) rising = true
                else if (rising && prev > thr && now - lastPeak in 280..2000) {
                    rising = false; lastPeak = now
                    avgPeak = avgPeak * 0.8f + prev * 0.2f
                    if (!paused) step()
                    aMax = -99f; aMin = 99f; hSin = 0.0; hCos = 0.0
                } else if (rising && prev > thr && now - lastPeak > 2000) {
                    rising = false; lastPeak = now; aMax = -99f; aMin = 99f; hSin = 0.0; hCos = 0.0 // primeiro passo após parar
                    if (!paused) step()
                } else if (smooth < prev) rising = false
                prev = smooth
            }
        }
    }

    private fun step() {
        val amp = (aMax - aMin).coerceIn(0.3f, 12f)
        val f = amp.toDouble().pow(0.25).toFloat()
        stepFactors += f
        val len = (kWeinberg() * f).coerceIn(0.3f, 1.2f)
        val h = if (hSin != 0.0 || hCos != 0.0) atan2(hSin, hCos).toFloat() else heading
        x += len * sin(h)
        y -= len * cos(h)
        steps++
        onStep(x, y, h)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
