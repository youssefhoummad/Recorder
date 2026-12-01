package app.recorder

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.ContextCompat
import app.recorder.audio.Phase
import app.recorder.audio.RecorderControl
import app.recorder.audio.RecorderStateHolder
import app.recorder.ui.nav.AppRoot
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var holder: RecorderStateHolder

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        // Phones stay portrait-only as requested (landscape height was too
        // cramped); tablets (smallest width 600dp+) get both orientations so
        // the adaptive layout can use the whole screen.
        requestedOrientation = if (resources.configuration.smallestScreenWidthDp >= 600)
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        super.onCreate(savedInstanceState)
        setContent { AppRoot() }
        if (savedInstanceState == null) handleQuickRecord(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleQuickRecord(intent)
    }

    /** Widget, tile and shortcut land here. Start only if the mic permission is already granted; otherwise the user just sees the app. */
    private fun handleQuickRecord(i: Intent?) {
        if (i?.action != ACTION_QUICK_RECORD) return
        i.action = null
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (granted && holder.state.value.phase == Phase.IDLE) RecorderControl.send(this, RecorderControl.ACTION_START)
    }
}
