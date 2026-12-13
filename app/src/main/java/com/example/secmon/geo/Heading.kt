package com.example.secmon.geo

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Device heading from the rotation-vector sensor (magnetometer + gyro fused by Android).
 * Degrees clockwise from magnetic north, or null when the phone has no such sensor.
 * Only runs while the map is open; start/stop are refcounted by the caller pairing them.
 */
object Heading {
    private val _deg = MutableStateFlow<Float?>(null)
    val deg: StateFlow<Float?> = _deg
    private var mgr: SensorManager? = null
    private var users = 0

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val r = FloatArray(9)
            SensorManager.getRotationMatrixFromVector(r, e.values)
            val o = FloatArray(3)
            SensorManager.getOrientation(r, o)
            _deg.value = ((Math.toDegrees(o[0].toDouble()) + 360.0) % 360.0).toFloat()
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    fun start(ctx: Context) {
        synchronized(this) {
            users++
            if (users > 1) return
            val sm = ctx.applicationContext.getSystemService(SensorManager::class.java) ?: return
            val sensor = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) ?: return
            mgr = sm
            sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        }
    }

    fun stop() {
        synchronized(this) {
            if (users > 0) users--
            if (users == 0) {
                mgr?.unregisterListener(listener)
                mgr = null
                _deg.value = null
            }
        }
    }
}
