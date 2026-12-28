package app.murmur.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.murmur.BuildInfo
import app.murmur.data.HeadsetSkip
import app.murmur.data.Setting
import app.murmur.playback.PlaybackLog
import app.murmur.update.UpdateState

private val lengths = listOf(5, 10, 15, 20, 30, 45, 60, 90, 120)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SkipLengths(model: AppModel) {
    @Composable
    fun choice(title: String, setting: Setting<Int>) {
        val value by setting.flow.collectAsStateWithLifecycle()
        Text(title, Modifier.padding(top = 10.dp, bottom = 2.dp), style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (seconds in lengths) FilterChip(value == seconds, { setting.value = seconds }, { Text("$seconds s") })
        }
    }
    choice("Skip back", model.settings.skipBackSec)
    choice("Skip forward", model.settings.skipForwardSec)
}

@SuppressLint("BatteryLife") // Resuming from a headset hours later is the point of this app.
@Composable
fun SettingsScreen(model: AppModel, onBack: () -> Unit) {
    val settings = model.settings
    val context = LocalContext.current
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(model::importFile) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/x-opml")) { it?.let(model::exportOpml) }
    var unrestricted by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) {
        unrestricted = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
        onPauseOrDispose {}
    }

    Column(Modifier.fillMaxSize()) {
        TopBar("Settings", onBack)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            // First, so that a notice about a new version leads straight to it.
            Updates(model)

            Section("Colour")
            ColourPicker(model)

            Section("Playback")
            Column(Modifier.padding(horizontal = 20.dp)) { SkipLengths(model) }
            val headset by settings.headsetSkip.flow.collectAsStateWithLifecycle()
            Toggle(
                "Headset next and back skip in time", if (headset == HeadsetSkip.TIME) "Uses the lengths above" else "They change the episode",
                headset == HeadsetSkip.TIME,
            ) { settings.headsetSkip.value = if (it) HeadsetSkip.TIME else HeadsetSkip.EPISODE }
            Toggle("Keep playing", "Start the next episode when one ends", settings.continuous)
            Toggle("Shorten silence", "Skips the gaps in speech", settings.skipSilence)

            Section("Background")
            Action(
                if (unrestricted) "Battery use is unrestricted" else "Let the app run without battery limits",
                if (unrestricted) "Your headset can always wake the app"
                else "Recommended. Some phones otherwise block the play button on your headset after a while",
            ) {
                val request = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
                val list = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                runCatching { context.startActivity(if (unrestricted) list else request) }.onFailure { model.say("Your phone has no such setting.") }
            }

            Action("Share the playback log", "Says what happened when playing didn't start, for finding out why") {
                PlaybackLog.share(context)
            }

            Section("Downloads")
            Toggle("Only on Wi-Fi", "Downloads wait until you're on Wi-Fi", settings.wifiOnlyDownloads)
            Toggle("Delete after playing", "Removes the download once you finish an episode", settings.deletePlayedDownloads)

            Section("Subscriptions")
            Action("Import", "From an OPML file or a Podcast Addict backup, which also brings over what you've played") { import.launch(arrayOf("*/*")) }
            Action("Export", "Saves your shows as an OPML file") { export.launch("podcast-subscriptions.opml") }
        }
    }
}

@Composable
private fun Updates(model: AppModel) {
    val updates = model.updates
    val context = LocalContext.current
    val state by updates.state.collectAsStateWithLifecycle()
    var allowed by remember { mutableStateOf(true) }
    /** Whether the listener is on the way to Android's settings to allow the update they asked for. */
    var waiting by rememberSaveable { mutableStateOf(false) }
    fun askPermission() = runCatching { context.startActivity(updates.permissionPage()) }
        .onFailure { model.say("Your phone has no such setting.") }
    LifecycleResumeEffect(Unit) {
        allowed = updates.allowed()
        if (waiting && allowed) updates.now()
        waiting = false
        onPauseOrDispose {}
    }

    Section("Updates")
    val installed = "You have version ${BuildInfo.VERSION}"
    val (title, text) = when (val now = state) {
        UpdateState.Idle -> "Update now" to installed
        UpdateState.Checking -> "Looking for a new version" to installed
        UpdateState.Newest -> "Update now" to "$installed, the newest one"
        is UpdateState.Downloading -> "Downloading version ${now.version}" to "${(now.progress * 100).toInt()} %"
        is UpdateState.NotAllowed -> "Install version ${now.version}" to "Tap to allow it. Android asks for this once"
        is UpdateState.Installing -> "Installing version ${now.version}" to "The app closes for a moment"
        is UpdateState.Failed -> "Update now" to now.message
    }
    Action(title, text) {
        if (state is UpdateState.NotAllowed && !updates.allowed()) {
            waiting = true
            askPermission()
        } else {
            updates.now()
        }
    }
    Toggle("Update at night", "Installs new versions by itself while nothing is playing", model.settings.nightlyUpdates)
    if (!allowed && state !is UpdateState.NotAllowed) {
        Action("Allow the app to install updates", "Android asks for this once. Until then you get a notice instead") { askPermission() }
    }
}

@Composable
private fun Section(title: String) = Text(
    title, Modifier.padding(start = 20.dp, end = 20.dp, top = 26.dp, bottom = 4.dp), style = MaterialTheme.typography.titleLarge,
    color = MaterialTheme.colorScheme.primary,
)

@Composable
private fun Toggle(title: String, text: String, setting: Setting<Boolean>) {
    val on by setting.flow.collectAsStateWithLifecycle()
    Toggle(title, text, on) { setting.value = it }
}

@Composable
private fun Toggle(title: String, text: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange).padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Labels(title, text, Modifier.weight(1f).padding(end = 16.dp))
        Switch(
            on, null,
            colors = SwitchDefaults.colors(
                checkedTrackColor = MaterialTheme.colorScheme.tertiary, checkedThumbColor = MaterialTheme.colorScheme.onTertiary,
            ),
        )
    }
}

@Composable
private fun Action(title: String, text: String, onClick: () -> Unit) =
    Labels(title, text, Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 12.dp))

@Composable
private fun Labels(title: String, text: String, modifier: Modifier) = Column(modifier) {
    Text(title, style = MaterialTheme.typography.titleMedium)
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
