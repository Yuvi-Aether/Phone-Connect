package application.phoneconnect.navigation

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.RemotePhase
import application.phoneconnect.control.RemoteSessionState
import application.phoneconnect.devices.connectedDevices
import application.phoneconnect.devices.connectedDevicesFirst
import application.phoneconnect.model.AppState
import application.phoneconnect.model.ConnectionState
import application.phoneconnect.model.ConnectionStatus
import application.phoneconnect.model.DeviceIdentity
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.model.TrustedDevice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NavigationTest {
    @Test
    fun onlyPhoneControlUsesTheFullscreenLayout() {
        assertTrue(AppTab.Control.isFullscreen(DevicePlatform.Android))
        assertEquals(false, AppTab.Control.isFullscreen(DevicePlatform.Windows))
        assertEquals(false, AppTab.Home.isFullscreen(DevicePlatform.Android))
    }

    @Test
    fun approvalCountsOnlyIncludePendingRequestsForTheDestination() {
        val sessions =
            listOf(
                RemoteSessionState("phone", RemoteFeature.Control, "1", RemotePhase.AwaitingConsent),
                RemoteSessionState("phone", RemoteFeature.Screen, "2", RemotePhase.AwaitingConsent),
                RemoteSessionState("phone", RemoteFeature.Control, "3", RemotePhase.Active),
            )
        assertEquals(1, AppTab.Control.pendingCount(sessions))
        assertEquals(1, AppTab.Screen.pendingCount(sessions))
        assertEquals(0, AppTab.Home.pendingCount(sessions))
        assertEquals(0, AppTab.Settings.pendingCount(sessions))
        assertEquals(7, AppTab.entries.size)
    }

    @Test
    fun connectedDevicesComeFirstWithoutLosingOfflineDevices() {
        val offline = device("00000000-0000-0000-0000-000000000001", "Offline phone")
        val online = device("00000000-0000-0000-0000-000000000002", "Connected phone")
        val state =
            AppState(
                device = DeviceIdentity("00000000-0000-0000-0000-000000000003", "PC", DevicePlatform.Windows),
                trustedDevices = listOf(offline, online),
                connections = listOf(ConnectionState(online.identity.id, ConnectionStatus.Connected)),
            )
        assertEquals(listOf(online, offline), state.connectedDevicesFirst())
        assertEquals(listOf(offline, online), state.copy(connections = emptyList()).connectedDevicesFirst())
        assertEquals(listOf(online), state.connectedDevices())
        assertEquals(emptyList(), state.copy(connections = emptyList()).connectedDevices())
        assertEquals(
            emptyList(),
            state
                .copy(
                    connections = listOf(ConnectionState(online.identity.id, ConnectionStatus.Connecting)),
                ).connectedDevices(),
        )
    }

    @Test
    fun primaryTextAndStatusColorsHaveReadableContrastInBothModes() {
        for (dark in listOf(false, true)) {
            val colors = appColors(dark)
            val hoveredPrimary =
                colors.onPrimary
                    .copy(
                        alpha = HOVER_CONTRAST_ALPHA,
                    ).compositeOver(colors.primary)
            val pairs =
                listOf(
                    colors.onPrimary to colors.primary,
                    colors.onPrimary to hoveredPrimary,
                    colors.onPrimaryContainer to colors.primaryContainer,
                    colors.primary to colors.surfaceContainerHighest,
                    colors.onBackground to colors.background,
                    colors.onSurface to colors.surface,
                    colors.onSurfaceVariant to colors.surfaceContainer,
                    colors.onSecondaryContainer to colors.secondaryContainer,
                )
            for ((text, background) in pairs) {
                assertTrue(contrast(text, background) >= 4.5f, "Low text contrast in dark=$dark")
            }
        }
    }

    private fun device(
        id: String,
        name: String,
    ) = TrustedDevice(DeviceIdentity(id, name, DevicePlatform.Android), "public key", null, null, 0)

    private fun contrast(
        first: Color,
        second: Color,
    ): Float {
        val luminances = listOf(first.luminance(), second.luminance())
        return (luminances.max() + 0.05f) / (luminances.min() + 0.05f)
    }
}

// Test a stronger overlay than Material 3's default hover state to keep a contrast margin.
private const val HOVER_CONTRAST_ALPHA = 0.12f
