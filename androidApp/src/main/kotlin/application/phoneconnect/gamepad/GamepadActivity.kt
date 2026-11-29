package application.phoneconnect.gamepad

import android.os.Bundle
import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntRect
import androidx.lifecycle.lifecycleScope
import application.phoneconnect.PhoneConnectApplication
import application.phoneconnect.connection.ConnectionService
import application.phoneconnect.connection.Controller
import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.RemotePhase
import application.phoneconnect.control.RemoteSessionState
import application.phoneconnect.model.AppState
import application.phoneconnect.pairing.ThemePreference
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private const val GAMEPAD_SNAPSHOT_INTERVAL_MILLIS = 80L
private const val SELECTED_PC = "gamepadPc"

class GamepadActivity : ComponentActivity() {
    private var controller: Controller? = null
    private var selectedPc by mutableStateOf<String?>(null)
    private var inForeground by mutableStateOf(false)
    private var inputReset by mutableIntStateOf(0)
    private var latestInput: Pair<String, GamepadState>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        selectedPc = savedInstanceState?.getString(SELECTED_PC)
        var cutouts by mutableStateOf(emptyList<IntRect>())
        configureGamepadWindow { cutouts = it }
        val profiles = GamepadProfiles(this)
        val sensors = GamepadSensors(this, profiles) { window.decorView.display?.rotation ?: Surface.ROTATION_0 }
        val initialProfile = profiles.initial()
        val connection = (application as PhoneConnectApplication).startup.getOrNull()
        controller = connection
        if (connection != null) observeSnapshots(connection)
        setContent {
            val state = connection?.state?.collectAsState()?.value
            val session = state?.gamepadSession()
            val active = session?.takeIf { it.phase == RemotePhase.Active }
            val availablePcIds = state?.gamepadPeers.orEmpty()
            val pcs =
                state
                    ?.trustedDevices
                    .orEmpty()
                    .map { it.identity }
                    .filter { it.id in availablePcIds }
            GamepadScreen(
                initialProfile = initialProfile,
                theme = state?.theme ?: ThemePreference.System,
                selectProfile = profiles::select,
                saveProfile = profiles::save,
                close = ::finish,
                input =
                    GamepadScreenInput(
                        sessionId = active?.id,
                        send = { input ->
                            if (inForeground && active != null) {
                                latestInput = active.id to input
                                connection.sendGamepad(active.peerId, active.id, input)
                            }
                        },
                        motionSource = sensors,
                        sensorsActive = inForeground,
                        resetGeneration = inputReset,
                    ),
                cutouts = cutouts,
                connection = {
                    GamepadConnection(
                        pcs,
                        session,
                        connect = { pc -> connect(pc.id) },
                        disconnect = ::disconnect,
                    )
                },
            )
        }
    }

    private fun observeSnapshots(connection: Controller) {
        lifecycleScope.launch {
            connection.state
                .map { it.gamepadSession()?.takeIf { session -> session.phase == RemotePhase.Active } }
                .distinctUntilChanged()
                .collectLatest { session ->
                    if (session == null) return@collectLatest
                    while (true) {
                        sendSnapshot(connection, session)
                        delay(GAMEPAD_SNAPSHOT_INTERVAL_MILLIS)
                    }
                }
        }
    }

    override fun onResume() {
        super.onResume()
        hideGamepadSystemBars()
        inForeground = true
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideGamepadSystemBars()
    }

    override fun onPause() {
        inForeground = false
        inputReset++
        latestInput = null
        controller?.let { connection ->
            connection.state.value.gamepadSession()?.takeIf { it.phase == RemotePhase.Active }?.let { session ->
                sendSnapshot(connection, session)
            }
        }
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(SELECTED_PC, selectedPc)
    }

    override fun onDestroy() {
        if (!isChangingConfigurations) disconnect()
        super.onDestroy()
    }

    private fun AppState.gamepadSession(): RemoteSessionState? =
        remoteSessions.firstOrNull { it.feature == RemoteFeature.GameMode && it.peerId == selectedPc }

    private fun sendSnapshot(
        connection: Controller,
        session: RemoteSessionState,
    ) {
        val input = latestInput?.takeIf { it.first == session.id }?.second ?: GamepadState()
        connection.sendGamepad(session.peerId, session.id, input, suspended = !inForeground)
    }

    private fun connect(pcId: String) {
        val connection = controller ?: return
        try {
            ConnectionService.start(this)
        } catch (_: RuntimeException) {
            connection.reportError("Background connection unavailable. Keep Phone Connect open and reconnect.")
        }
        selectedPc = pcId
        connection.requestRemote(pcId, RemoteFeature.GameMode)
    }

    private fun disconnect() {
        selectedPc?.let { controller?.stopRemote(it, RemoteFeature.GameMode) }
        selectedPc = null
        latestInput = null
    }
}
