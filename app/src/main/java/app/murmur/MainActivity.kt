package app.murmur

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.murmur.ui.AppModel
import app.murmur.ui.AppUi
import app.murmur.ui.MurmurTheme

class MainActivity : ComponentActivity() {
    private val model: AppModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        if (savedInstanceState == null) handle(intent)
        setContent {
            val accent by model.settings.accent.flow.collectAsStateWithLifecycle()
            MurmurTheme(accent) { Surface(color = MaterialTheme.colorScheme.background) { AppUi(model) } }
        }
    }

    override fun onStart() {
        super.onStart()
        model.player.connect()
        model.updates.visible = true
    }

    override fun onStop() {
        model.updates.visible = false
        model.player.disconnect()
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent) {
        if (intent.getBooleanExtra(OPEN_PLAYER, false)) model.playerOpen.value = true
        // Reopening from recents replays the old intent.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        if (intent.getBooleanExtra(UPDATE, false)) model.updateAsked()
        when (intent.action) {
            Intent.ACTION_VIEW -> intent.data?.let { model.addFiles(listOf(it)) }
            Intent.ACTION_SEND -> {
                val file = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                when {
                    file != null -> model.addFiles(listOf(file))
                    text != null -> Regex("\\S+://\\S+").find(text)?.let { model.openAddress(it.value) }
                        ?: model.say("There's no link in the shared text.")
                }
            }
            Intent.ACTION_SEND_MULTIPLE ->
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let(model::addFiles)
        }
    }

    companion object {
        const val OPEN_PLAYER = "open_player"
        const val UPDATE = "update"
    }
}
