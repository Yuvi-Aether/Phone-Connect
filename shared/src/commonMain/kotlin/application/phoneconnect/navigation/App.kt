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
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.pairing.PairingCard
import application.phoneconnect.pairing.PairingInputs
import application.phoneconnect.pairing.PhoneConnectController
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
        var tab by remember { mutableStateOf(AppTab.Home) }
        var controlPreviousTab by remember { mutableStateOf(AppTab.Home) }
        val navigate: (AppTab) -> Unit = { target ->
            if (target != tab) {
                if (target == AppTab.Control) controlPreviousTab = tab
                tab = target
            }
        }
        val leaveControl = { navigate(controlPreviousTab) }
        controlBackHandler(tab == AppTab.Control, leaveControl)
        var name by remember(state.device.name) { mutableStateOf(state.device.name) }
        val pairing = remember { PairingInputs() }
        AppLayout(state, tab, navigate) { currentTab ->
            when (currentTab) {
                AppTab.Home -> {
                    HomeTab(state, controller, onSendFile, onSendClipboard, navigate)
                }

                AppTab.Control -> {
                    if (state.device.platform == DevicePlatform.Android) {
                        ControlScreen(state, controller, onBack = leaveControl, onOpenScreen = {
                            navigate(AppTab.Screen)
                        })
                    } else {
                        ControlTab(state, controller)
                    }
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
                    SharingActivity(state, controller, onCopyClipboard)
                    TrustedDevices(
                        state,
                        controller,
                        false,
                        onSendFile,
                        onSendClipboard,
                        onOpenUsbSettings,
                        ensureLocalNetworkAccess,
                    )
                    PairingCard(state, controller, pairing, onScanQrCode, qrContent, ensureLocalNetworkAccess)
                }

                AppTab.Settings -> {
                    SettingsTab(state, controller, name, { name = it })
                    TrustedDevices(
                        state,
                        controller,
                        true,
                        onSendFile,
                        onSendClipboard,
                        onOpenUsbSettings,
                        ensureLocalNetworkAccess,
                    )
                }
            }
        }
        AppDialogs(state, controller, ensureLocalNetworkAccess)
    }
}
