package io.github.falconts50.urn.mobile.ui

import androidx.compose.ui.window.ComposeUIViewController
import platform.UIKit.UIViewController

fun MainViewController(sensors: PhoneSensors, ble: BleTransport): UIViewController {
    var host: UIViewController? = null
    val platform = IosAppPlatform(sensors, ble) { host }
    val controller = ComposeUIViewController { UrnApp(platform) }
    host = controller
    return controller
}
