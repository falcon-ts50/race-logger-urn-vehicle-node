package io.github.falconts50.urn.mobile.ui

import androidx.compose.ui.window.ComposeUIViewController
import platform.UIKit.UIViewController

fun MainViewController(sensors: PhoneSensors): UIViewController {
    var host: UIViewController? = null
    val platform = IosAppPlatform(sensors) { host }
    val controller = ComposeUIViewController { UrnApp(platform) }
    host = controller
    return controller
}
