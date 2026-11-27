package application.phoneconnect.clipboard

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import application.phoneconnect.pairing.PhoneConnectController

internal fun Activity.sendClipboard(
    controller: PhoneConnectController,
    recipientId: String,
) {
    if (!hasWindowFocus()) {
        controller.reportError("Open Phone Connect to send clipboard text.")
        return
    }
    try {
        val clip = getSystemService(ClipboardManager::class.java).primaryClip
        val text =
            clip
                ?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)
                ?.text
                ?.toString()
        if (text.isNullOrEmpty()) {
            controller.reportError("The clipboard contains no text.")
        } else {
            controller.sendClipboard(recipientId, text)
        }
    } catch (_: Exception) {
        controller.reportError("Couldn't read clipboard text. Copy the text again and retry.")
    }
}

internal fun Context.copyClipboard(
    controller: PhoneConnectController,
    text: String,
) {
    try {
        setClipboardText(text)
        controller.reportError("Copied to clipboard.")
    } catch (_: Exception) {
        controller.reportError("Couldn't copy the received text. Try again.")
    }
}

/** Background receiving writes text without reading the phone's clipboard. */
internal fun Context.setClipboardText(text: String) {
    getSystemService(ClipboardManager::class.java).setPrimaryClip(
        ClipData.newPlainText(
            "Phone Connect",
            text,
        ),
    )
}
