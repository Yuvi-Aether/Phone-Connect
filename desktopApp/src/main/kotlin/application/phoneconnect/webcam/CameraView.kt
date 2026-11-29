package application.phoneconnect.webcam

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import application.phoneconnect.pairing.PhoneConnectController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun CameraView(
    camera: VirtualCamera,
    controller: PhoneConnectController,
) {
    val status by camera.status.collectAsState()
    val state by controller.state.collectAsState()
    val frame = state.webcamFrames.values.firstOrNull()
    val preview by produceState<ImageBitmap?>(null, frame) {
        value =
            frame?.let {
                withContext(
                    Dispatchers.Default,
                ) { runCatching { cameraImage(it).toComposeImageBitmap() }.getOrNull() }
            }
    }
    Text(
        status.message.ifEmpty { if (status.installed) "Camera ready" else "Preparing camera…" },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onBackground,
    )
    if (!status.installed && status.message.isNotEmpty()) TextButton(camera::install) { Text("Retry") }
    preview?.let {
        Image(
            it,
            "Live phone camera preview",
            Modifier.fillMaxWidth().heightIn(max = 360.dp),
            contentScale = ContentScale.Fit,
        )
    }
}
