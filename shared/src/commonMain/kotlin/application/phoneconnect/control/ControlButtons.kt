package application.phoneconnect.control

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import application.phoneconnect.devices.connectedDevices
import application.phoneconnect.model.AppState
import application.phoneconnect.model.TrustedDevice
import application.phoneconnect.pairing.PhoneConnectController
import kotlinx.coroutines.delay

@Composable
internal fun ControlButtons(
    enabled: Boolean,
    dragging: Boolean,
    onDragging: (Boolean) -> Unit,
    text: TextFieldValue,
    onText: (TextFieldValue) -> Unit,
    clearText: () -> Unit,
    send: (RemoteInput) -> Unit,
) {
    var keyboardVisible by remember { mutableStateOf(false) }
    var moreKeys by remember { mutableStateOf(false) }
    var modifiers by remember { mutableStateOf(0) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    LaunchedEffect(keyboardVisible) {
        if (keyboardVisible) {
            focus.requestFocus()
            keyboard?.show()
        } else {
            keyboard?.hide()
            focusManager.clearFocus()
        }
    }
    ControlMouseButtons(enabled, dragging, onDragging, keyboardVisible, { keyboardVisible = !keyboardVisible }, send)
    if (keyboardVisible) {
        OutlinedTextField(
            text,
            onText,
            Modifier.fillMaxWidth().focusRequester(focus),
            label = { Text("Type on PC") },
            maxLines = 2,
            trailingIcon = { TextButton(clearText) { Text("Clear") } },
        )
    }
    ControlScrollButtons(enabled, dragging, onDragging, {
        keyboardVisible = false
        moreKeys = true
    }, send)
    ControlModifierKeys(enabled, modifiers) { modifiers = it }
    ControlQuickKeys(enabled, modifiers, send)
    if (moreKeys) ControlKeysSheet(enabled, modifiers, { moreKeys = false }, send)
}

@Composable
private fun Modifier.holdLeftDrag(
    enabled: Boolean,
    dragging: Boolean,
    onDragging: (Boolean) -> Unit,
    send: (RemoteInput) -> Unit,
): Modifier {
    val holdingLeft by rememberUpdatedState(dragging)
    val setDragging by rememberUpdatedState(onDragging)
    val onInput by rememberUpdatedState(send)
    return pointerInput(enabled) {
        if (!enabled) return@pointerInput
        awaitEachGesture {
            val down =
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            down.consume()
            val alreadyHolding = holdingLeft
            if (!alreadyHolding) {
                setDragging(true)
                onInput(RemoteInput(InputKind.DragStart))
            }
            try {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val pointer = event.changes.find { it.id == down.id }
                    pointer?.consume()
                } while (pointer?.pressed == true)
            } finally {
                if (!alreadyHolding) {
                    setDragging(false)
                    onInput(RemoteInput(InputKind.DragEnd))
                }
            }
        }
    }
}

@Composable
private fun ControlMouseButtons(
    enabled: Boolean,
    dragging: Boolean,
    onDragging: (Boolean) -> Unit,
    keyboardVisible: Boolean,
    toggleKeyboard: () -> Unit,
    send: (RemoteInput) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        MouseButton.entries.forEach { button ->
            val press =
                if (button == MouseButton.Left) {
                    Modifier.holdLeftDrag(enabled, dragging, onDragging, send)
                } else {
                    Modifier
                }
            OutlinedButton(
                { send(RemoteInput(InputKind.Click, button.ordinal)) },
                Modifier.weight(1f).then(press),
                enabled = enabled,
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
            ) {
                Text(button.name, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
        Button(
            toggleKeyboard,
            Modifier.weight(KEYBOARD_BUTTON_WEIGHT),
            enabled = enabled,
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
        ) {
            Text(
                if (keyboardVisible) "Hide keys" else "Keyboard",
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun ControlScrollButtons(
    enabled: Boolean,
    dragging: Boolean,
    onDragging: (Boolean) -> Unit,
    onMore: () -> Unit,
    send: (RemoteInput) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        FilterChip(dragging, {
            onDragging(!dragging)
            send(RemoteInput(if (!dragging) InputKind.DragStart else InputKind.DragEnd))
        }, { Text("Drag") }, enabled = enabled)
        OutlinedButton(
            { send(RemoteInput(InputKind.Scroll, y = 1)) },
            Modifier.weight(1f).semantics { contentDescription = "Scroll up" },
            enabled = enabled,
            contentPadding = PaddingValues(4.dp),
        ) { Text("Scroll ↑") }
        OutlinedButton(
            { send(RemoteInput(InputKind.Scroll, y = -1)) },
            Modifier.weight(1f).semantics { contentDescription = "Scroll down" },
            enabled = enabled,
            contentPadding = PaddingValues(4.dp),
        ) { Text("Scroll ↓") }
        TextButton(onMore, enabled = enabled) { Text("More") }
    }
}

@Composable
private fun ControlModifierKeys(
    enabled: Boolean,
    modifiers: Int,
    onModifiers: (Int) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("Ctrl" to CONTROL_MODIFIER, "Alt" to ALT_MODIFIER, "Shift" to SHIFT_MODIFIER).forEach { (label, flag) ->
            FilterChip(
                modifiers and flag != 0,
                { onModifiers(modifiers xor flag) },
                { Text(label) },
                Modifier.weight(1f),
                enabled = enabled,
            )
        }
    }
}

@Composable
private fun ControlQuickKeys(
    enabled: Boolean,
    modifiers: Int,
    send: (RemoteInput) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf(
            ControlKey.Escape to "Esc",
            ControlKey.Tab to "Tab",
            ControlKey.Left to "←",
            ControlKey.Up to "↑",
            ControlKey.Down to "↓",
            ControlKey.Right to "→",
        ).forEach { (key, label) ->
            OutlinedButton(
                { send(RemoteInput(InputKind.Key, key.ordinal, modifiers)) },
                Modifier.weight(1f).semantics { contentDescription = key.name },
                enabled = enabled,
                contentPadding = PaddingValues(2.dp),
            ) {
                Text(label, maxLines = 1)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ControlKeysSheet(
    enabled: Boolean,
    modifiers: Int,
    onDismiss: () -> Unit,
    send: (RemoteInput) -> Unit,
) {
    val onInput by rememberUpdatedState(send)

    ModalBottomSheet(onDismissRequest = onDismiss) {
        val backspaceInteraction = remember { MutableInteractionSource() }
        val backspacePressed by backspaceInteraction.collectIsPressedAsState()
        val windowFocused = LocalWindowInfo.current.isWindowFocused
        LaunchedEffect(backspacePressed, enabled, windowFocused) {
            if (backspacePressed && enabled && windowFocused) {
                repeatBackspace {
                    onInput(
                        RemoteInput(
                            InputKind.Key,
                            ControlKey.Backspace.ordinal,
                            modifiers,
                        ),
                    )
                }
            }
        }
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Keyboard shortcuts", style = MaterialTheme.typography.titleLarge)
            ControlKey.entries.chunked(KEYS_PER_ROW).forEach { keys ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    keys.forEach { key ->
                        OutlinedButton(
                            { send(RemoteInput(InputKind.Key, key.ordinal, modifiers)) },
                            Modifier.weight(1f),
                            enabled = enabled,
                            interactionSource = if (key == ControlKey.Backspace) backspaceInteraction else null,
                            contentPadding = PaddingValues(4.dp),
                        ) { Text(key.name) }
                    }
                }
            }
        }
    }
}

internal suspend fun repeatBackspace(send: () -> Unit) {
    delay(BACKSPACE_INITIAL_DELAY_MILLIS)
    while (true) {
        send()
        delay(BACKSPACE_REPEAT_DELAY_MILLIS)
    }
}

private const val KEYBOARD_BUTTON_WEIGHT = 1.5f
private const val KEYS_PER_ROW = 3
private const val BACKSPACE_INITIAL_DELAY_MILLIS = 400L
private const val BACKSPACE_REPEAT_DELAY_MILLIS = 60L
