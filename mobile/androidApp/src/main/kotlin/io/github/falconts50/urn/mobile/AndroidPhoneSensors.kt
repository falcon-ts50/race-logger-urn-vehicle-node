package io.github.falconts50.urn.mobile

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import io.github.falconts50.urn.mobile.ui.PhoneSensors
import io.github.falconts50.urn.mobile.ui.PhoneSink

internal class AndroidPhoneSensors(private val context: Context, private val askForLocation: () -> Unit) :
    PhoneSensors, SensorEventListener, LocationListener {
    private val motion = context.getSystemService(SensorManager::class.java)
    private val gps = context.getSystemService(LocationManager::class.java)
    private var sink: PhoneSink? = null
    private var wantsLocation = false

    override fun start(location: Boolean, sink: PhoneSink): Boolean {
        val manager = motion ?: return false
        val acceleration = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return false
        val gyro = manager.getDefaultSensor(Sensor.TYPE_GYROSCOPE) ?: return false
        this.sink = sink
        if (!manager.registerListener(this, acceleration, 50_000) ||
            !manager.registerListener(this, gyro, 50_000)) return false
        wantsLocation = location
        if (location) {
            if (permitted()) onPermissionResult() else askForLocation()
        }
        return true
    }

    private fun permitted() = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun onPermissionResult() {
        val owner = sink ?: return
        if (!wantsLocation) return
        try {
            if (permitted() && gps?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true) {
                gps.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, Looper.getMainLooper())
            } else owner.locationUnavailable()
        } catch (_: SecurityException) {
            owner.locationUnavailable()
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        val t = event.timestamp / 1000L
        val (x, y, z) = event.values
        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> sink?.acceleration(t, x.toDouble(), y.toDouble(), z.toDouble())
            Sensor.TYPE_GYROSCOPE -> sink?.rotation(t, x.toDouble(), y.toDouble(), z.toDouble())
        }
    }
    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    override fun onLocationChanged(location: Location) {
        if (!wantsLocation || !location.hasAccuracy()) return
        sink?.position(location.elapsedRealtimeNanos / 1000L, location.latitude, location.longitude,
            location.accuracy.toDouble(), if (location.hasSpeed()) location.speed.toDouble() else -1.0)
    }
    override fun onProviderDisabled(provider: String) { if (wantsLocation) sink?.locationUnavailable() }
    override fun onProviderEnabled(provider: String) = Unit
    @Deprecated("Required for older Android versions")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

    fun onBackground() { sink?.background() }

    override fun stop() {
        sink = null
        motion?.unregisterListener(this)
        if (wantsLocation) try { gps?.removeUpdates(this) } catch (_: SecurityException) { /* Permission revoked. */ }
        wantsLocation = false
    }
}
