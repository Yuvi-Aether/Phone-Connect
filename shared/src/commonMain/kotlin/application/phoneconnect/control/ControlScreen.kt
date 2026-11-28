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
import application.phoneconnect.model.ConnectionStatus
import application.phoneconnect.pairing.PairingState
import application.phoneconnect.pairing.PhoneConnectController
import kotlinx.coroutines.delay

@Composable
fun ControlScreen(
    state: PairingState,
    controller: PhoneConnectController,
    onBack: () -> Unit,
    onOpenScreen: () -> Unit,
) {
    val connected =
        state.connections
            .filter { it.status == ConnectionStatus.Connected }
            .map { it.deviceId }
            .toSet()
    val peers = state.trustedDevices.filter { it.identity.id in connected }
    var selectedPeer by remember { mutableStateOf<String?>(null) }
    val peer = peers.find { it.identity.id == selectedPeer } ?: peers.firstOrNull()
    val control =
        state.remoteSessions.find { it.peerId == peer?.identity?.id && it.feature == RemoteFeature.Control }
    val active = control?.phase == RemotePhase.Active
    var dragging by remember(peer?.identity?.id, control?.id) { mutableStateOf(false) }
    var text by remember(peer?.identity?.id, control?.id) { mutableStateOf(TextFieldValue()) }

    fun send(input: RemoteInput) {
        if (input.kind == InputKind.Click || input.kind == InputKind.Key || input.kind == InputKind.DragStart) {
            text =
                TextFieldValue()
        }
        peer?.let { controller.sendRemoteInput(it.identity.id, input) }
    }
    DisposableEffect(
        peer?.identity?.id,
        control?.id,
    ) { onDispose { send(RemoteInput(InputKind.DragEnd)) } }
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .safeDrawingPadding()
            .imePadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        val compact = maxHeight < 600.dp
        val scroll = maxHeight < 360.dp
        Column(
            if (scroll) {
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            } else {
                Modifier.fillMaxSize()
            },
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onBack, Modifier.semantics { contentDescription = "Back to previous tab" }) {
                    Text(
                        "←",
                        fontSize = 28.sp,
                    )
                }
                Text(
                    peer?.identity?.name ?: "Control",
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Box(
                    Modifier
                        .size(10.dp)
                        .background(
                            if (peer != null) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outline
                            },
                            CircleShape,
                        ).semantics {
                            contentDescription = if (peer != null) "Connected" else "Disconnected"
                        },
                )
                if (active) {
                    TextButton(
                        {
                            controller.stopRemote(
                                peer!!.identity.id,
                                RemoteFeature.Control,
                            )
                        },
                        Modifier.semantics { contentDescription = "Stop PC control" },
                    ) { Text("Stop") }
                }
            }
            if (!compact) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(true, {}, { Text("Touchpad") }, Modifier.weight(1f))
                    val pending =
                        state.remoteSessions.count {
                            it.feature == RemoteFeature.Screen &&
                                it.phase == RemotePhase.AwaitingConsent
                        }
                    FilterChip(
                        false,
                        onOpenScreen,
                        { Text(if (pending == 0) "Screen" else "Screen ($pending)") },
                        Modifier.weight(1f),
                    )
                }
                state.message?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (peers.size > 1) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    peers.forEach { candidate ->
                        FilterChip(
                            candidate == peer,
                            { selectedPeer = candidate.identity.id },
                            { Text(candidate.identity.name) },
                        )
                    }
                }
            }
            key(peer?.identity?.id, control?.id) {
                Box(
                    if (scroll) {
                        Modifier.fillMaxWidth().height(160.dp)
                    } else {
                        Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    },
                ) {
                    Touchpad(active, dragging, ::send, Modifier.fillMaxSize())
                    if (!active) {
                        Column(
                            Modifier.align(Alignment.Center).padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            when {
                                peer == null -> {
                                    Text(
                                        "Connect a trusted PC from Devices to start.",
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    )
                                }

                                peer.identity.id !in state.remotePeers -> {
                                    Text(
                                        "Update both apps and reconnect to use Control.",
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    )
                                }

                                control?.phase == RemotePhase.Requesting -> {
                                    Text(
                                        "Waiting for approval in the PC’s Control tab.",
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    )
                                    OutlinedButton({
                                        controller.stopRemote(
                                            peer.identity.id,
                                            RemoteFeature.Control,
                                        )
                                    }) { Text("Cancel request") }
                                }

                                else -> {
                                    Button({
                                        controller.requestRemote(
                                            peer.identity.id,
                                            RemoteFeature.Control,
                                        )
                                    }) { Text("Request PC control") }
                                }
                            }
                        }
                    }
                }
                ControlButtons(active, dragging, { dragging = it }, text, { value ->
                    val next = value.text.take(4096).replace("\u0000", "")
                    keyboardEdit(text.text, next)?.let(::send)
                    text =
                        if (next.length == 4096 && value.composition == null) {
                            TextFieldValue()
                        } else {
                            value.copy(text = next, selection = TextRange(next.length))
                        }
                }, { text = TextFieldValue() }, ::send)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ControlButtons(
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
    val holdingLeft by rememberUpdatedState(dragging)
    val setDragging by rememberUpdatedState(onDragging)
    val onInput by rememberUpdatedState(send)
    LaunchedEffect(keyboardVisible) {
        if (keyboardVisible) {
            focus.requestFocus()
            keyboard?.show()
        } else {
            keyboard?.hide()
            focusManager.clearFocus()
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        MouseButton.entries.forEach { button ->
            val press =
                if (button == MouseButton.Left) {
                    Modifier.pointerInput(enabled) {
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
            { keyboardVisible = !keyboardVisible },
            Modifier.weight(1.5f),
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
        TextButton({
            keyboardVisible = false
            moreKeys = true
        }, enabled = enabled) { Text("More") }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("Ctrl" to 1, "Alt" to 2, "Shift" to 4).forEach { (label, flag) ->
            FilterChip(
                modifiers and flag != 0,
                { modifiers = modifiers xor flag },
                { Text(label) },
                Modifier.weight(1f),
                enabled = enabled,
            )
        }
    }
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
    if (moreKeys) {
        ModalBottomSheet(onDismissRequest = { moreKeys = false }) {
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
                ControlKey.entries.chunked(3).forEach { keys ->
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
}

internal suspend fun repeatBackspace(send: () -> Unit) {
    delay(400)
    while (true) {
        send()
        delay(60)
    }
}
