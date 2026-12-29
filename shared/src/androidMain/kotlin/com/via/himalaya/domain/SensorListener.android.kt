package com.via.himalaya.domain

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.util.Log
import com.via.himalaya.domain.model.SensorData

class AndroidSensorListener(
    private val context: Context
) : SensorListener, SensorEventListener {

    companion object {
        private const val TAG = "SensorListener"
    }

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager

    // Sensors
    private val accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyroscope = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val magnetometer = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
    private val pressureSensor = sensorManager.getDefaultSensor(Sensor.TYPE_PRESSURE)

    private var currentAccelerometer: FloatArray? = null
    private var currentGyroscope: FloatArray? = null
    private var currentMagnetometer: FloatArray? = null
    private var currentPressure: Float? = null

    private var isListening = false

    override fun getSensorData(): SensorData {
        val barAltitude = currentPressure?.let { pressure ->
            SensorManager.getAltitude(SensorManager.PRESSURE_STANDARD_ATMOSPHERE, pressure)
        }
        val batteryLevel = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return SensorData(
            accelerometer = currentAccelerometer,
            gyroscope = currentGyroscope,
            magnetometer = currentMagnetometer,
            pressure = currentPressure,
            altBaro = barAltitude,
            battery = batteryLevel
        )
    }


    override fun onSensorChanged(event: SensorEvent?) {
        when (event?.sensor?.type) {
            Sensor.TYPE_ACCELEROMETER -> {
                currentAccelerometer = event.values.clone()
            }
            Sensor.TYPE_GYROSCOPE -> {
                currentGyroscope = event.values.clone()
            }
            Sensor.TYPE_MAGNETIC_FIELD -> {
                currentMagnetometer = event.values.clone()
            }
            Sensor.TYPE_PRESSURE -> {
                currentPressure = event.values[0]
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        val accuracyText = when (accuracy) {
            SensorManager.SENSOR_STATUS_ACCURACY_HIGH -> "HIGH"
            SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM -> "MEDIUM"
            SensorManager.SENSOR_STATUS_ACCURACY_LOW -> "LOW"
            SensorManager.SENSOR_STATUS_UNRELIABLE -> "UNRELIABLE"
            else -> "UNKNOWN"
        }
        Log.d(TAG, "📊 ${sensor?.name} accuracy changed to: $accuracyText")
    }

    override fun startListening() {
        if(isListening) return
        // Only the latest value is read, once per GPS fix (5-10 s apart at best),
        // so one sample a second is plenty, and batching lets the sensor hub hold
        // them for up to 10 s instead of waking the CPU for each. It was
        // SENSOR_DELAY_NORMAL: about five samples a second from each of four sensors.
        listOf(accelerometer, gyroscope, magnetometer, pressureSensor).forEach { sensor ->
            sensor?.let { sensorManager.registerListener(this, it, SAMPLING_US, MAX_LATENCY_US) }
        }
        isListening = true
    }

    override fun startPressureOnly() {
        if (isListening) return
        // The trail recorder: height from the barometer, no motion sensors.
        // Cleared first, so values left from an earlier hike are not reused.
        currentAccelerometer = null
        currentGyroscope = null
        currentMagnetometer = null
        pressureSensor?.let { sensorManager.registerListener(this, it, SAMPLING_US, MAX_LATENCY_US) }
        isListening = true
    }

    override fun stopListening() {
        if(!isListening) return
        sensorManager.unregisterListener(this)
        // It was never reset, so a second hike in the same run got no sensors.
        isListening = false
    }

}

private const val SAMPLING_US = 1_000_000
private const val MAX_LATENCY_US = 10_000_000
