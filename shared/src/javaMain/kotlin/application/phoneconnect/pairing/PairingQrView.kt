package application.phoneconnect.pairing

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlin.math.floor

@Composable
fun PairingQrView(payload: String) {
    val code = remember(payload) { pairingQrCode(payload) }
    Canvas(Modifier.size(300.dp).background(Color.White)) {
        val module = floor(size.minDimension / code.size)
        val origin = (size.minDimension - module * code.size) / 2
        code.darkModules.forEachIndexed { index, dark ->
            if (dark) {
                drawRect(
                    Color.Black,
                    Offset(origin + index % code.size * module, origin + index / code.size * module),
                    Size(module, module),
                )
            }
        }
    }
}
