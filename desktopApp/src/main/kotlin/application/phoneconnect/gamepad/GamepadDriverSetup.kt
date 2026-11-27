package application.phoneconnect.gamepad

import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun GamepadDriverSetup() {
    val scope = rememberCoroutineScope()
    var needed by remember { mutableStateOf(false) }
    var installing by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        if (WindowsGamepad.available) {
            val ready = withContext(Dispatchers.IO) { runCatching(WindowsGamepad::driverReady) }
            needed = ready.getOrNull() == false
            if (ready.isFailure) notice = "Windows could not load the GameMode component."
        }
    }
    if (needed) {
        Text("GameMode needs the bundled ViGEmBus driver. Windows will ask for administrator approval.")
        Button(
            enabled = !installing,
            onClick = {
                installing = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) { runCatching(GamepadDriver::install) }
                    notice = result.getOrElse { "Windows could not complete GameMode setup." }
                    needed = notice != null
                    installing = false
                }
            },
        ) { Text(if (installing) "Installing driver…" else "Set up GameMode") }
    }
    notice?.let { Text(it) }
}
