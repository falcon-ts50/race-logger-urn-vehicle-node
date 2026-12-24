package io.github.falconts50.urn.mobile

import android.Manifest
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import io.github.falconts50.urn.mobile.ui.AndroidAppPlatform
import io.github.falconts50.urn.mobile.ui.UrnApp

class MainActivity : ComponentActivity() {
    private lateinit var sensors: AndroidPhoneSensors
    private lateinit var ble: AndroidBleTransport
    private val permission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        sensors.onPermissionResult()
    }

    override fun onStop() {
        ble.onBackground()
        sensors.onBackground()
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sensors = AndroidPhoneSensors(this) {
            permission.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
        }
        ble = AndroidBleTransport(this)
        val platform = AndroidAppPlatform(this, sensors, ble)
        setContent { UrnApp(platform) }
    }
}
