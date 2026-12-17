package io.github.falconts50.urn.mobile.ui

import androidx.compose.ui.window.ComposeUIViewController
import platform.UIKit.UIViewController

fun MainViewController(): UIViewController {
    var host: UIViewController? = null
    val platform = IosAppPlatform { host }
    val controller = ComposeUIViewController { UrnApp(platform) }
    host = controller
    return controller
}
