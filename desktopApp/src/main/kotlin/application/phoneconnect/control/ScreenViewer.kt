package application.phoneconnect.control

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.rememberWindowState
import application.phoneconnect.pairing.PhoneConnectController
import java.awt.Dimension
import java.awt.GraphicsEnvironment
import java.awt.Insets
import java.awt.Toolkit
import kotlin.math.roundToInt

@Composable
internal fun ScreenViewer(controller: PhoneConnectController, icon: Painter) {
    val state by controller.state.collectAsState()
    state.remoteSessions.filter { it.feature == RemoteFeature.Screen && it.phase == RemotePhase.Active }.forEach { session ->
        key(session.id) {
            val bitmap = screenFrame(state.screenFrames[session.peerId])
            if (bitmap != null) {
                val initial = remember {
                    val bounds = GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration.bounds
                    viewerSize(bitmap.width, bitmap.height, bounds.width - 80, bounds.height - 80)
                }
                val windowState = rememberWindowState(width = initial.width.dp, height = initial.height.dp)
                val name = state.trustedDevices.find { it.identity.id == session.peerId }?.identity?.name ?: "Phone"
                Window(
                    onCloseRequest = { controller.stopRemote(session.peerId, RemoteFeature.Screen) },
                    title = "$name · Phone screen",
                    state = windowState,
                    icon = icon,
                ) {
                    LaunchedEffect(bitmap.width, bitmap.height) {
                        val bounds = window.graphicsConfiguration.bounds
                        val desktop = Toolkit.getDefaultToolkit().getScreenInsets(window.graphicsConfiguration)
                        val size = viewerSize(bitmap.width, bitmap.height,
                            bounds.width - desktop.left - desktop.right - 80,
                            bounds.height - desktop.top - desktop.bottom - 80, window.insets)
                        windowState.size = DpSize(size.width.dp, size.height.dp)
                    }
                    Image(bitmap, "Live phone screen", Modifier.fillMaxSize().background(Color.Black), contentScale = ContentScale.Fit)
                }
            }
        }
    }
}

internal fun viewerSize(width: Int, height: Int, availableWidth: Int, availableHeight: Int, insets: Insets = Insets(0, 0, 0, 0)): Dimension {
    val borderWidth = insets.left + insets.right
    val borderHeight = insets.top + insets.bottom
    val scale = minOf(1.0, maxOf(1, availableWidth - borderWidth).toDouble() / width,
        maxOf(1, availableHeight - borderHeight).toDouble() / height)
    return Dimension(maxOf(1, (width * scale).roundToInt()) + borderWidth,
        maxOf(1, (height * scale).roundToInt()) + borderHeight)
}
