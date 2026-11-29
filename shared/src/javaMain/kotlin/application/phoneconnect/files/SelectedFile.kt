package application.phoneconnect.files

import java.io.InputStream

data class SelectedFile(
    val name: String,
    val size: Long,
    val open: () -> InputStream,
)
