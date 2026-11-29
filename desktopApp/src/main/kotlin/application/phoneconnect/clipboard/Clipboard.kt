package application.phoneconnect.clipboard

import application.phoneconnect.pairing.PhoneConnectController
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection

internal fun sendClipboard(
    controller: PhoneConnectController,
    recipientId: String,
) {
    try {
        val clipboard = Toolkit.getDefaultToolkit().systemClipboard
        if (!clipboard.isDataFlavorAvailable(DataFlavor.stringFlavor)) {
            controller.reportError("The clipboard contains no text.")
            return
        }
        controller.sendClipboard(recipientId, clipboard.getData(DataFlavor.stringFlavor) as String)
    } catch (_: IllegalStateException) {
        controller.reportError("The Windows clipboard is busy. Try again.")
    } catch (_: Exception) {
        controller.reportError("Couldn't read clipboard text. Copy the text again and retry.")
    }
}

internal fun copyClipboard(
    controller: PhoneConnectController,
    text: String,
) {
    try {
        setClipboardText(text)
        controller.reportError("Copied to clipboard.")
    } catch (_: IllegalStateException) {
        controller.reportError("The Windows clipboard is busy. Try again.")
    } catch (_: Exception) {
        controller.reportError("Couldn't copy the received text. Try again.")
    }
}

/** Writes received text without reading or monitoring the local clipboard. */
internal fun setClipboardText(text: String) {
    Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
}
