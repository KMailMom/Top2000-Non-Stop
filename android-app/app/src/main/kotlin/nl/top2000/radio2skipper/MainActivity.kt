package nl.top2000.radio2skipper

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import nl.top2000.radio2skipper.model.OutputMode
import nl.top2000.radio2skipper.service.Radio2Engine
import nl.top2000.radio2skipper.ui.DashboardScreen
import nl.top2000.radio2skipper.ui.SetupWizardScreen
import nl.top2000.radio2skipper.ui.theme.Radio2SkipperTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val engine = Radio2Engine.getInstance(this)
        handleSpotifyRedirectIfPresent(intent, engine)

        setContent {
            Radio2SkipperTheme {
                val uiState by engine.uiState.collectAsState()
                var showSetup by remember(uiState.settings.setupCompleted) {
                    mutableStateOf(!uiState.settings.setupCompleted)
                }

                Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                    if (showSetup) {
                        SetupWizardScreen(
                            uiState = uiState,
                            engine = engine,
                            onFinish = { showSetup = false },
                        )
                    } else {
                        DashboardScreen(
                            uiState = uiState,
                            engine = engine,
                            onOpenSetup = { showSetup = true },
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        Radio2Engine.getInstance(this).onAppResumed(this)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            val engine = Radio2Engine.getInstance(this)
            val st = engine.uiState.value
            if (st.isRunning && st.settings.outputMode != OutputMode.PHONE_BLUETOOTH) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_VOLUME_UP -> {
                        if (engine.adjustActiveSpeakerVolume(+5)) return true
                    }
                    KeyEvent.KEYCODE_VOLUME_DOWN -> {
                        if (engine.adjustActiveSpeakerVolume(-5)) return true
                    }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleSpotifyRedirectIfPresent(intent, Radio2Engine.getInstance(this))
    }

    private fun handleSpotifyRedirectIfPresent(intent: Intent?, engine: Radio2Engine) {
        val data = intent?.data ?: return
        if (data.scheme == "top2000nonstop" && data.host == "callback") {
            engine.handleSpotifyAuthCallback(data) { result ->
                runOnUiThread {
                    val msg = result.fold(
                        onSuccess = { "Spotify gekoppeld als $it!" },
                        onFailure = { "Spotify inloggen mislukt: ${it.message}" },
                    )
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                }
            }
        }
    }
}
