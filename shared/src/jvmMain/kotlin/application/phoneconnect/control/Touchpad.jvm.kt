package application.phoneconnect.control

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

@Composable
internal actual fun Modifier.unbufferedTouchInput(enabled: Boolean): Modifier = this
