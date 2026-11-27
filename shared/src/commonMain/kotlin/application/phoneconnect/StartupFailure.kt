package application.phoneconnect

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun StartupFailure(message: String) {
    MaterialTheme {
        Surface {
            Column(Modifier.padding(24.dp)) {
                Text(
                    "Phone Connect could not start",
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text(message, Modifier.padding(vertical = 16.dp))
                Text("Close and reopen the app. Check that local device storage is available.")
            }
        }
    }
}
