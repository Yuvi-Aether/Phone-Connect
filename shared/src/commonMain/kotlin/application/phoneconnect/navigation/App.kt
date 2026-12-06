package application.phoneconnect.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import application.phoneconnect.control.ControlScreen
import application.phoneconnect.control.ControlTab
import application.phoneconnect.control.MirroringTab
import application.phoneconnect.devices.SharingActivity
import application.phoneconnect.devices.TrustedDevices
import application.phoneconnect.gamepad.GamepadTab
import application.phoneconnect.model.AppState
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.pairing.PairingCard
import application.phoneconnect.pairing.PairingInputs
import application.phoneconnect.pairing.PhoneConnectController
import application.phoneconnect.settings.GitHubCredit
import application.phoneconnect.settings.SettingsTab
import application.phoneconnect.webcam.WebcamTab

@Composable
fun App(
    controller: PhoneConnectController,
    onScanQrCode: () -> Unit = {},
    qrContent: @Composable (String) -> Unit = {},
    ensureLocalNetworkAccess: (() -> Unit) -> Unit = { it() },
    onSendFile: (String) -> Unit = {},
    onSendClipboard: (String) -> Unit = {},
    onCopyClipboard: (String) -> Unit = {},
    onStartScreen: (String) -> Unit = {},
    onStartWebcam: (String, Boolean) -> Unit = { _, _ -> },
    onOpenUsbSettings: () -> Unit = {},
    webcamContent: @Composable () -> Unit = {},
    onOpenGamepad: (() -> Unit)? = null,
    gamepadContent: @Composable () -> Unit = {},
    controlBackHandler: @Composable (Boolean, () -> Unit) -> Unit = { _, _ -> },
) {
    val state by controller.state.collectAsState()
    AppTheme(state.theme) {
        val navigator = remember { AppNavigator() }
        val navigate: (AppTab) -> Unit = navigator::navigate
        val leaveControl: () -> Unit = navigator::leaveControl
        controlBackHandler(navigator.tab == AppTab.Control, leaveControl)
        var name by remember(state.device.name) { mutableStateOf(state.device.name) }
        val pairing = remember { PairingInputs() }
        val deviceList: @Composable (Boolean) -> Unit = { settings ->
            TrustedDevices(
                state,
                controller,
                settings,
                onSendFile,
                onSendClipboard,
                onOpenUsbSettings,
                ensureLocalNetworkAccess,
            )
        }
        AppLayout(state, navigator.tab, navigate) { currentTab ->
            when (currentTab) {
                AppTab.Home -> {
                    HomeTab(state, controller, onSendFile, onSendClipboard, navigate)
                }

                AppTab.Control -> {
                    ControlRoute(state, controller, leaveControl) { navigate(AppTab.Screen) }
                }

                AppTab.Screen -> {
                    MirroringTab(state, controller, onStartScreen)
                }

                AppTab.Webcam -> {
                    WebcamTab(state, controller, onStartWebcam, webcamContent)
                }

                AppTab.GameMode -> {
                    GamepadTab(state, controller, onOpenGamepad, gamepadContent)
                }

                AppTab.Devices -> {
                    DevicesRoute(
                        state,
                        controller,
                        pairing,
                        onScanQrCode,
                        qrContent,
                        ensureLocalNetworkAccess,
                        onCopyClipboard,
                        deviceList,
                    )
                }

                AppTab.Settings -> {
                    SettingsRoute(state, controller, name, { name = it }, deviceList)
                }
            }
        }
        AppDialogs(state, controller, ensureLocalNetworkAccess)
    }
}

@Composable
private fun ControlRoute(
    state: AppState,
    controller: PhoneConnectController,
    onBack: () -> Unit,
    onScreen: () -> Unit,
) {
    if (state.device.platform == DevicePlatform.Android) {
        ControlScreen(state, controller, onBack = onBack, onOpenScreen = onScreen)
    } else {
        ControlTab(state, controller)
    }
}

@Composable
private fun DevicesRoute(
    state: AppState,
    controller: PhoneConnectController,
    pairing: PairingInputs,
    onScan: () -> Unit,
    qrContent: @Composable (String) -> Unit,
    ensureNetwork: (() -> Unit) -> Unit,
    onCopy: (String) -> Unit,
    deviceList: @Composable (Boolean) -> Unit,
) {
    SharingActivity(state, controller, onCopy)
    deviceList(false)
    PairingCard(state, controller, pairing, onScan, qrContent, ensureNetwork)
}

@Composable
private fun SettingsRoute(
    state: AppState,
    controller: PhoneConnectController,
    name: String,
    onName: (String) -> Unit,
    deviceList: @Composable (Boolean) -> Unit,
) {
    SettingsTab(state, controller, name, onName)
    deviceList(true)
    GitHubCredit(controller::reportError)
}
