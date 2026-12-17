package io.github.falconts50.urn.mobile

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import io.github.falconts50.urn.mobile.ui.AndroidAppPlatform
import io.github.falconts50.urn.mobile.ui.UrnApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val platform = AndroidAppPlatform(this)
        setContent { UrnApp(platform) }
    }
}
