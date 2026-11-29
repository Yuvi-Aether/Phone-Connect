package application.phoneconnect.control

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
fun ControlScreen(
    state: AppState,
    controller: PhoneConnectController,
    onBack: () -> Unit,
    onOpenScreen: () -> Unit,
) {
    val peers = state.connectedDevices()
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
    ControlLayout(
        header = { ControlHeader(peer, active, controller, onBack) },
        modes = { ControlModeSwitches(state, onOpenScreen) },
        peers = { ControlPeerChoice(peers, peer) { selectedPeer = it } },
    ) { scroll ->
        key(peer?.identity?.id, control?.id) {
            ControlTouchpad(active, dragging, scroll, ::send) {
                ControlPrompt(peer, state, control, controller)
            }
            ControlButtons(active, dragging, { dragging = it }, text, { value ->
                text = editControlText(text, value, ::send)
            }, { text = TextFieldValue() }, ::send)
        }
    }
}

@Composable
private fun ControlHeader(
    peer: TrustedDevice?,
    active: Boolean,
    controller: PhoneConnectController,
    onBack: () -> Unit,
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
        if (active && peer != null) {
            TextButton(
                {
                    controller.stopRemote(
                        peer.identity.id,
                        RemoteFeature.Control,
                    )
                },
                Modifier.semantics { contentDescription = "Stop PC control" },
            ) { Text("Stop") }
        }
    }
}

@Composable
private fun ControlModeSwitches(
    state: AppState,
    onOpenScreen: () -> Unit,
) {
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

@Composable
private fun ControlPeerChoice(
    peers: List<TrustedDevice>,
    peer: TrustedDevice?,
    onSelect: (String) -> Unit,
) {
    if (peers.size > 1) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            peers.forEach { candidate ->
                FilterChip(
                    candidate == peer,
                    { onSelect(candidate.identity.id) },
                    { Text(candidate.identity.name) },
                )
            }
        }
    }
}

@Composable
private fun BoxScope.ControlPrompt(
    peer: TrustedDevice?,
    state: AppState,
    control: RemoteSessionState?,
    controller: PhoneConnectController,
) {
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

private fun editControlText(
    previous: TextFieldValue,
    value: TextFieldValue,
    send: (RemoteInput) -> Unit,
): TextFieldValue {
    val next = value.text.take(MAX_REMOTE_TEXT_LENGTH).replace("\u0000", "")
    keyboardEdit(previous.text, next)?.let(send)
    return if (next.length == MAX_REMOTE_TEXT_LENGTH && value.composition == null) {
        TextFieldValue()
    } else {
        value.copy(text = next, selection = TextRange(next.length))
    }
}

@Composable
private fun ControlLayout(
    header: @Composable () -> Unit,
    modes: @Composable () -> Unit,
    peers: @Composable () -> Unit,
    controls: @Composable ColumnScope.(Boolean) -> Unit,
) {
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
            header()
            if (!compact) modes()
            peers()
            controls(scroll)
        }
    }
}

@Composable
private fun ColumnScope.ControlTouchpad(
    active: Boolean,
    dragging: Boolean,
    scroll: Boolean,
    send: (RemoteInput) -> Unit,
    prompt: @Composable BoxScope.() -> Unit,
) {
    Box(
        if (scroll) Modifier.fillMaxWidth().height(160.dp) else Modifier.fillMaxWidth().weight(1f),
    ) {
        Touchpad(active, dragging, send, Modifier.fillMaxSize())
        if (!active) prompt()
    }
}
