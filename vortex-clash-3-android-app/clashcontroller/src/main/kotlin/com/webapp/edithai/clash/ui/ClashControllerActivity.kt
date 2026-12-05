package com.webapp.edithai.clash.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.webapp.edithai.clash.core.ControlMode
import com.webapp.edithai.clash.core.SetupGuide
import com.webapp.edithai.clash.service.ClashRuntime
import com.webapp.edithai.clash.service.ClashVoiceService
import com.webapp.edithai.clash.service.hasMicPermission
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The voice assistant screen (Jetpack Compose): Assistant, Setup and Settings.
 *
 * Launch it from any host app with `startActivity(Intent(context, ClashControllerActivity::class.java))`.
 * Everything with a lifecycle lives here (permissions, opening other apps, the one-second refresh); the screens only
 * read state from [ClashViewModel] and call [Actions].
 */
class ClashControllerActivity : ComponentActivity() {

    private val vm: ClashViewModel by viewModels()

    private var tab by mutableIntStateOf(TAB_ASSISTANT)

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.onPermissionResult(micRationale())
    }

    private val packFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) vm.importPack(uri)
    }

    private val actions = Actions(
        toggleMic = ::toggleMic,
        askMic = ::askMic,
        openAppSettings = ::openAppSettings,
        openAccessibility = ::openAccessibility,
        openClash = { openClashRoyale() },
        calibrate = ::calibrate,
        pickPackZip = { packFile.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
        goToSetup = { tab = TAB_SETUP },
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState != null) tab = savedInstanceState.getInt(KEY_TAB, TAB_ASSISTANT)

        // Re-read permissions and services about once a second, but only while the screen is visible.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    vm.refresh(micRationale())
                    delay(1000)
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.messages.collect { Toast.makeText(this@ClashControllerActivity, it, Toast.LENGTH_LONG).show() }
            }
        }

        setContent {
            ClashTheme {
                ScreenBackground {
                    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars)) {
                        Box(Modifier.weight(1f)) {
                            when (tab) {
                                TAB_SETUP -> SetupScreen(vm, actions)
                                TAB_SETTINGS -> OptionsScreen(vm)
                                else -> AssistantScreen(vm, actions)
                            }
                        }
                        TabBar(tab) { tab = it }
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_TAB, tab)
    }

    // ------------------------------------------------------------------ actions

    private fun micRationale(): Boolean = shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)

    /** Asks for the microphone (and, on Android 13+, for the notification that shows while listening). */
    private fun askMic() {
        val wanted = ArrayList<String>()
        wanted += Manifest.permission.RECORD_AUDIO
        if (Build.VERSION.SDK_INT >= 33) wanted += Manifest.permission.POST_NOTIFICATIONS
        permissions.launch(wanted.toTypedArray())
    }

    private fun openAppSettings() {
        startActivitySafely(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }

    private fun openAccessibility() {
        startActivitySafely(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    private fun startActivitySafely(intent: Intent) {
        try { startActivity(intent) } catch (_: ActivityNotFoundException) { vm.say("This phone has no screen for that. Open Settings yourself.") }
    }

    private fun openClashRoyale(): Boolean {
        val intent = packageManager.getLaunchIntentForPackage(CLASH_PACKAGE)
        if (intent == null) { vm.say("Clash Royale is not installed"); return false }
        startActivitySafely(intent)
        return true
    }

    private fun calibrate() {
        val svc = ClashRuntime.a11y
        if (svc == null) { vm.say("Turn on the accessibility service first"); return }
        svc.startCalibration(delayMs = 2500)
        openClashRoyale()
    }

    /** Starts or stops listening. Only the microphone is needed to start; taps are optional. */
    private fun toggleMic() {
        if (ClashRuntime.armed) { ClashVoiceService.stop(this); return }
        if (!hasMicPermission(this) || !ClashVoiceService.start(this)) { askMic(); return }
        // With taps available the player wants the game in front; as a voice-only assistant they stay here to see the answers.
        if (SetupGuide.mode(vm.device.value.setup) == ControlMode.FULL) openClashRoyale()
    }

    companion object {
        const val CLASH_PACKAGE = "com.supercell.clashroyale"
        private const val KEY_TAB = "tab"
        private const val TAB_ASSISTANT = 0
        private const val TAB_SETUP = 1
        private const val TAB_SETTINGS = 2
    }
}

@Composable
private fun TabBar(selected: Int, onSelect: (Int) -> Unit) {
    val labels = listOf("Assistant", "Setup", "Settings")
    Row(Modifier.fillMaxWidth().background(Color(0x66000000))) {
        labels.forEachIndexed { i, label ->
            val on = i == selected
            Box(
                Modifier.weight(1f)
                    .clickable(role = Role.Tab) { onSelect(i) }
                    .semantics { this.selected = on }
                    .padding(vertical = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, color = if (on) Glass.Soft else Glass.Muted, fontSize = 15.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
            }
        }
    }
}
