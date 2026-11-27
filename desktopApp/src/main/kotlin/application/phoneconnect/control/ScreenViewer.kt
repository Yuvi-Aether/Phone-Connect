package application.phoneconnect.control

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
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
    state.remoteSessions.filter { it.feature == RemoteFeature.Screen && it.phase == RemotePhase.Active }
        .forEach { session ->
            key(session.id) {
                val bitmap = screenFrame(state.screenFrames[session.peerId])
                if (bitmap != null) {
                    val initial = remember {
                        val bounds =
                            GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration.bounds
                        viewerSize(
                            bitmap.width, bitmap.height, bounds.width - 80, bounds.height - 80
                        )
                    }
                    val windowState =
                        rememberWindowState(width = initial.width.dp, height = initial.height.dp)
                    var fittedSize by remember { mutableStateOf(windowState.size) }
                    val name =
                        state.trustedDevices.find { it.identity.id == session.peerId }?.identity?.name
                            ?: "Phone"
                    Window(
                        onCloseRequest = {
                            controller.stopRemote(
                                session.peerId, RemoteFeature.Screen
                            )
                        },
                        title = "$name · Phone screen",
                        state = windowState,
                        icon = icon,
                    ) {
                        LaunchedEffect(bitmap.width, bitmap.height) {
                            val bounds = window.graphicsConfiguration.bounds
                            val desktop = Toolkit.getDefaultToolkit()
                                .getScreenInsets(window.graphicsConfiguration)
                            val size = viewerSize(
                                bitmap.width,
                                bitmap.height,
                                bounds.width - desktop.left - desktop.right - 80,
                                bounds.height - desktop.top - desktop.bottom - 80,
                                window.insets
                            )
                            fittedSize = DpSize(size.width.dp, size.height.dp)
                            windowState.size = fittedSize
                        }
                        val contentScale = viewerContentScale(windowState.size, fittedSize)
                        val sourceSize = Size(bitmap.width.toFloat(), bitmap.height.toFloat())
                        Image(
                            bitmap,
                            "Live phone screen",
                            Modifier.fillMaxSize().background(Color.Black).drawWithCache {
                                val outline = Path().apply {
                                    addRoundRect(
                                        viewerScreenOutline(
                                            sourceSize, size, contentScale
                                        )
                                    )
                                }
                                onDrawWithContent {
                                    clipPath(outline) { this@onDrawWithContent.drawContent() }
                                }
                            },
                            contentScale = contentScale,
                        )
                    }
                }
            }
        }
}

// Automatic sizing already matches the phone's aspect ratio; fill any pixel-rounding gaps.
internal fun viewerContentScale(windowSize: DpSize, fittedSize: DpSize): ContentScale =
    if (windowSize == fittedSize) ContentScale.FillBounds else ContentScale.Fit

internal fun viewerScreenOutline(
    sourceSize: Size, viewSize: Size, contentScale: ContentScale
): RoundRect {
    val scale = contentScale.computeScaleFactor(sourceSize, viewSize)
    val width = sourceSize.width * scale.scaleX
    val height = sourceSize.height * scale.scaleY
    val left = (viewSize.width - width) / 2
    val top = (viewSize.height - height) / 2
    // shortcut: radius approximates the hardware corners, use device geometry when available.
    val radius = minOf(width, height) * 0.06f
    return RoundRect(left, top, left + width, top + height, CornerRadius(radius, radius))
}

internal fun viewerSize(
    width: Int,
    height: Int,
    availableWidth: Int,
    availableHeight: Int,
    insets: Insets = Insets(0, 0, 0, 0)
): Dimension {
    val borderWidth = insets.left + insets.right
    val borderHeight = insets.top + insets.bottom
    val scale = minOf(
        1.0,
        maxOf(1, availableWidth - borderWidth).toDouble() / width,
        maxOf(1, availableHeight - borderHeight).toDouble() / height
    )
    return Dimension(
        maxOf(1, (width * scale).roundToInt()) + borderWidth,
        maxOf(1, (height * scale).roundToInt()) + borderHeight
    )
}
