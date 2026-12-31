package com.example.collagemaker

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import com.example.collagemaker.media.SharedIntentParser
import com.example.collagemaker.ui.navigation.CollageNavHost
import com.example.collagemaker.ui.theme.CollageMakerTheme

class MainActivity : ComponentActivity() {

    private val onStopFlushAction = mutableStateOf<(() -> Unit)?>(null)
    private val pendingSharedHandoffId = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)

        if (savedInstanceState == null) {
            handleShareIntent(intent)
        }

        val app = application as CollageApplication
        setContent {
            CollageMakerTheme {
                CollageNavHost(
                    app = app,
                    pendingSharedHandoffId = pendingSharedHandoffId.value,
                    onSharedHandoffConsumed = {
                        pendingSharedHandoffId.value = null
                    },
                    onRegisterStopFlush = { action ->
                        onStopFlushAction.value = action
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    override fun onStop() {
        onStopFlushAction.value?.invoke()
        super.onStop()
    }

    private fun handleShareIntent(incomingIntent: Intent?) {
        val uris = SharedIntentParser.extractImageUris(incomingIntent, contentResolver)
        if (uris.isEmpty()) return

        onStopFlushAction.value?.invoke()
        val app = application as CollageApplication
        val handoffId = app.photoPickHandoffStore.stash(uris)
        pendingSharedHandoffId.value = handoffId

        // Clear the handled share intent so configuration changes never re-import it.
        setIntent(Intent(Intent.ACTION_MAIN))
    }
}
