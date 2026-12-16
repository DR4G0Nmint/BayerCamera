package com.athena.bayerlab

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** One shutter source for the screen button, volume keys and the camera key. */
object ShutterKey {
    var onShutter: (() -> Unit)? = null
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            BayerLabTheme {
                Surface(modifier = Modifier.fillMaxSize()) { BayerLabRoot() }
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
            keyCode == KeyEvent.KEYCODE_VOLUME_DOWN ||
            keyCode == KeyEvent.KEYCODE_CAMERA
        ) {
            val shutter = ShutterKey.onShutter
            if (shutter != null) {
                shutter()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }
}

/** One UI style colors. Dark by day and by night, like the Samsung camera. */
object OneUi {
    val Blue = Color(0xFF4C8DFF)
    val Green = Color(0xFF34C759)
    val Amber = Color(0xFFFFB020)
    val Text = Color(0xFFFFFFFF)
    val Sub = Color(0xFF9A9AA0)
    val Card = Color(0xFF1C1C1E)
    val CardHigh = Color(0xFF28282B)
    val Line = Color(0xFF333336)
    val Screen = Color(0xFF000000)
}

@Composable
fun BayerLabTheme(content: @Composable () -> Unit) {
    val scheme = run {
        darkColorScheme(
            primary = OneUi.Blue,
            onPrimary = Color.White,
            primaryContainer = Color(0xFF10284F),
            onPrimaryContainer = Color(0xFFBBD4FF),
            secondary = OneUi.Green,
            tertiary = OneUi.Amber,
            background = OneUi.Screen,
            onBackground = OneUi.Text,
            surface = OneUi.Screen,
            onSurface = OneUi.Text,
            surfaceContainer = OneUi.Card,
            surfaceContainerHigh = OneUi.Card,
            surfaceContainerHighest = OneUi.CardHigh,
            surfaceVariant = OneUi.CardHigh,
            onSurfaceVariant = OneUi.Sub,
            outline = OneUi.Line,
            error = Color(0xFFFF453A)
        )
    }
    val base = Typography()
    MaterialTheme(
        colorScheme = scheme,
        shapes = Shapes(
            extraSmall = RoundedCornerShape(12.dp),
            small = RoundedCornerShape(18.dp),
            medium = RoundedCornerShape(24.dp),
            large = RoundedCornerShape(30.dp),
            extraLarge = RoundedCornerShape(38.dp)
        ),
        typography = Typography(
            displaySmall = base.displaySmall.copy(fontWeight = FontWeight.Bold),
            headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.Bold, fontSize = base.headlineMedium.fontSize * 0.95f),
            headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.Bold),
            titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
            titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = base.titleMedium.fontSize * 1.05f),
            bodyMedium = base.bodyMedium.copy(fontSize = base.bodyMedium.fontSize * 1.05f)
        ),
        content = content
    )
}

@Composable
fun BayerLabRoot() {
    var screen by remember { mutableStateOf("camera") }
    var flash by remember { mutableStateOf(false) }

    BackHandler(enabled = screen != "camera") {
        screen = when (screen) {
            "diagnostics" -> "settings"
            else -> "camera"
        }
    }

    AnimatedContent(
        targetState = screen,
        transitionSpec = {
            fadeIn(animationSpec = tween(180)) togetherWith fadeOut(animationSpec = tween(120))
        },
        label = "screen"
    ) { target ->
        when (target) {
            "camera" -> CameraScreen(
                onSettings = { screen = "settings" },
                flash = flash,
                onFlash = { flash = it }
            )
            "settings" -> SettingsScreen(
                onBack = { screen = "camera" },
                onDiagnostics = { screen = "diagnostics" },
                flash = flash,
                onFlash = { flash = it }
            )
            "diagnostics" -> DiagnosticsScreen(
                onBack = { screen = "settings" },
                onRawFile = { screen = "rawfile" },
                onCamera2Raw = { screen = "camera2raw" }
            )
            "rawfile" -> RawFileScreen(onBack = { screen = "diagnostics" })
            "camera2raw" -> Camera2RawScreen(onBack = { screen = "diagnostics" })
            else -> CameraScreen(
                onSettings = { screen = "settings" },
                flash = flash,
                onFlash = { flash = it }
            )
        }
    }
}
