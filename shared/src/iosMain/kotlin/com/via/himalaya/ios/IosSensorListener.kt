package com.via.himalaya.ios

import com.via.himalaya.domain.SensorListener
import com.via.himalaya.domain.model.SensorData
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import platform.CoreMotion.CMAltimeter
import platform.CoreMotion.CMMotionManager
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIDevice
import kotlin.math.pow

/**
 * Android's AndroidSensorListener on Core Motion: the latest accelerometer,
 * gyroscope, magnetometer and air pressure, read once per GPS fix, plus battery.
 * In Android's units, so the server sees one kind of point: m/s² (iOS gives g),
 * rad/s, µT, hPa (iOS gives kPa). The barometric height is Android's formula
 * (standard atmosphere), not iOS's relative altitude.
 */
@OptIn(ExperimentalForeignApi::class)
internal class IosSensorListener : SensorListener {
    private val motion = CMMotionManager()
    private val altimeter = CMAltimeter()
    private val queue = NSOperationQueue()
    private var listening = false

    @kotlin.concurrent.Volatile private var pressureHpa: Float? = null

    init {
        UIDevice.currentDevice.batteryMonitoringEnabled = true
    }

    override fun getSensorData(): SensorData {
        val acc = motion.accelerometerData?.acceleration?.useContents {
            floatArrayOf((x * G).toFloat(), (y * G).toFloat(), (z * G).toFloat())
        }
        val gyro = motion.gyroData?.rotationRate?.useContents {
            floatArrayOf(x.toFloat(), y.toFloat(), z.toFloat())
        }
        val mag = motion.magnetometerData?.magneticField?.useContents {
            floatArrayOf(x.toFloat(), y.toFloat(), z.toFloat())
        }
        val pressure = pressureHpa
        val level = UIDevice.currentDevice.batteryLevel
        return SensorData(
            accelerometer = acc,
            gyroscope = gyro,
            magnetometer = mag,
            pressure = pressure,
            altBaro = pressure?.let { altitude(it) },
            battery = if (level < 0f) -1 else (level * 100).toInt()
        )
    }

    override fun startListening() {
        if (listening) return
        listening = true
        // One sample a second is plenty: only the latest is read, once per fix.
        motion.accelerometerUpdateInterval = 1.0
        motion.gyroUpdateInterval = 1.0
        motion.magnetometerUpdateInterval = 1.0
        if (motion.accelerometerAvailable) motion.startAccelerometerUpdates()
        if (motion.gyroAvailable) motion.startGyroUpdates()
        if (motion.magnetometerAvailable) motion.startMagnetometerUpdates()
        // Asks "Motion & Fitness" permission the first time (Info.plist
        // NSMotionUsageDescription); refused, the points just have no pressure.
        if (CMAltimeter.isRelativeAltitudeAvailable()) {
            altimeter.startRelativeAltitudeUpdatesToQueue(queue) { data, _ ->
                pressureHpa = data?.pressure?.floatValue?.times(10f)
            }
        }
    }

    override fun stopListening() {
        if (!listening) return
        listening = false
        motion.stopAccelerometerUpdates()
        motion.stopGyroUpdates()
        motion.stopMagnetometerUpdates()
        altimeter.stopRelativeAltitudeUpdates()
        pressureHpa = null
    }

    /** Android's SensorManager.getAltitude with the standard sea-level pressure. */
    private fun altitude(hpa: Float): Float =
        (44330.0 * (1.0 - (hpa / 1013.25).toDouble().pow(1.0 / 5.255))).toFloat()

    private companion object {
        const val G = 9.80665
    }
}
