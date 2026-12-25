package io.github.falconts50.urn.mobile.ui

import androidx.compose.ui.window.ComposeUIViewController
import platform.UIKit.UIViewController

fun MainViewController(sensors: PhoneSensors, ble: AdapterTransport, mfi: AdapterTransport): UIViewController {
    var host: UIViewController? = null
    val platform = IosAppPlatform(sensors, ble, mfi) { host }
    val controller = ComposeUIViewController { UrnApp(platform) }
    host = controller
    return controller
}
