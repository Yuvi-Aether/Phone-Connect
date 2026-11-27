package application.phoneconnect.gamepad

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import application.phoneconnect.pairing.ThemePreference
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

private const val MOTION_TIMEOUT_MILLIS = 500L

@Composable
fun GamepadScreen(
    initialProfile: GamepadProfile,
    theme: ThemePreference,
    selectProfile: (GamepadLayout) -> GamepadProfile,
    saveProfile: (GamepadProfile) -> Unit,
    close: () -> Unit,
    activeSessionId: String?,
    sendInput: (GamepadState) -> Unit,
    motionSource: GamepadMotionSource,
    sensorsActive: Boolean,
    inputReset: Int = 0,
    cutouts: List<IntRect> = emptyList(),
    connection: @Composable () -> Unit,
) {
    val dark =
        when (theme) {
            ThemePreference.System -> isSystemInDarkTheme()
            ThemePreference.Light -> false
            ThemePreference.Dark -> true
        }
    val editor = remember { LayoutEditor(initialProfile) }
    val skin = gamepadSkins[editor.profile.layout]
    val colors = remember(skin, dark) { skin?.colorScheme() ?: if (dark) darkColorScheme() else lightColorScheme() }
    MaterialTheme(colors) {
        val editing = editor.draft != null
        var optionsOpen by remember { mutableStateOf(false) }
        var editorVisible by remember { mutableStateOf(false) }
        val controls = remember(editor.profile, editing, activeSessionId, inputReset) { GamepadInput(editor.profile) }
        var input by remember(controls) { mutableStateOf(GamepadState()) }
        var motionReady by remember(controls) { mutableStateOf(false) }
        val modes = motionSource.modes
        val motionMode = editor.profile.motionMode.takeIf { it in modes } ?: GamepadMotionMode.Touch
        val send by rememberUpdatedState(sendInput)
        val publish: (GamepadState) -> Unit = { next ->
            if (next != input) {
                input = next
                send(next)
            }
        }
        LaunchedEffect(controls, motionSource, motionMode, sensorsActive) {
            motionReady = false
            input = controls.motion(null)
            send(input)
            if (motionMode != GamepadMotionMode.Touch && sensorsActive && !editing) {
                motionSource.samples(motionMode).collectLatest { angles ->
                    motionReady = angles != null
                    publish(controls.motion(angles))
                    if (angles != null) {
                        delay(MOTION_TIMEOUT_MILLIS)
                        motionReady = false
                        publish(controls.motion(null))
                    }
                }
            }
        }

        val optionsLabel =
            when {
                !editing -> "GameMode options"
                editorVisible -> "Hide profile editor"
                else -> "Show profile editor"
            }
        val toggleOptions: () -> Unit = {
            if (editing) editorVisible = !editorVisible else optionsOpen = true
        }
        Box(
            Modifier
                .fillMaxSize()
                .background(skin?.panel ?: MaterialTheme.colorScheme.surfaceContainerLow),
        ) {
            GamepadBoard(
                profile = editor.draft ?: editor.profile,
                input = input,
                selection = editor.selected.takeIf { editing },
                modifier = Modifier.fillMaxSize(),
                cutouts = cutouts,
                optionsLabel = optionsLabel,
                onOptions = toggleOptions,
                onInput = { control, sample -> publish(controls.touch(control, sample)) },
                onTouchpadMove = { sample -> publish(controls.touchpad(sample)) },
                onTouchpadPress = { pressed -> publish(controls.pressTouchpad(pressed)) },
                onSelect = { editor.selected = it },
                onMove = editor::move,
            )
            editor.draft?.takeIf { editorVisible }?.let { edited ->
                ProfileEditor(
                    edited,
                    editor.selected,
                    onSelect = { editor.selected = it },
                    onEdit = { editor.draft = it },
                    cancel = { editor.draft = null },
                    save = { editor.save(saveProfile) },
                    hide = { editorVisible = false },
                    modifier =
                        Modifier
                            .matchParentSize()
                            .zIndex(1f)
                            .safeDrawingPadding()
                            .padding(8.dp),
                )
            }
        }

        if (optionsOpen) {
            val status =
                when {
                    motionMode != GamepadMotionMode.Touch && !motionReady -> "Waiting for motion · Touch controls available"
                    activeSessionId != null -> "Controller connected"
                    else -> "Layout preview"
                }
            GamepadOptions(status, dismiss = { optionsOpen = false }) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    connection()
                    LayoutMenu(editor.profile.layout) {
                        editor.profile = selectProfile(it)
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MotionMenu(motionMode, modes) { mode ->
                        val updated = editor.profile.copy(motionMode = mode)
                        saveProfile(updated)
                        editor.profile = updated
                        optionsOpen = false
                    }
                    if (motionMode != GamepadMotionMode.Touch) {
                        TextButton({
                            motionReady = false
                            publish(controls.motion(null))
                            motionSource.recenter(motionMode)
                            optionsOpen = false
                        }) { Text("Recenter") }
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(close) { Text("Exit GameMode") }
                    Spacer(Modifier.weight(1f))
                    Button({
                        editor.draft = editor.profile
                        editorVisible = true
                        optionsOpen = false
                    }) { Text("Edit profile") }
                }
            }
        }
    }
}

private class LayoutEditor(
    initial: GamepadProfile,
) {
    var profile by mutableStateOf(initial)
    var draft by mutableStateOf<GamepadProfile?>(null)
    var selected by mutableStateOf(GamepadControl.LeftStick)

    fun save(write: (GamepadProfile) -> Unit) {
        val edited = draft ?: return
        write(edited)
        profile = edited
        draft = null
    }

    fun move(
        control: GamepadControl,
        dx: Float,
        dy: Float,
        aspectRatio: Float,
    ) {
        val edited = draft ?: return
        val placement = edited.placement(control)
        val layout = edited.layout
        val x = layout.layoutX(layout.screenX(placement.x, aspectRatio) + dx, aspectRatio)
        draft =
            edited.updatePlacement(
                control,
                placement.copy(
                    x = x,
                    y = (placement.y + dy).coerceIn(0f, 1f),
                ),
            )
    }
}

@Composable
private fun GamepadOptions(
    status: String,
    dismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            Modifier.safeDrawingPadding().widthIn(max = 440.dp).fillMaxWidth(0.90f),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("GameMode", style = MaterialTheme.typography.titleMedium)
                Text(status, style = MaterialTheme.typography.bodySmall)
                content()
            }
        }
    }
}

@Composable
private fun MotionMenu(
    mode: GamepadMotionMode,
    supported: Set<GamepadMotionMode>,
    select: (GamepadMotionMode) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({ open = true }, enabled = supported.isNotEmpty()) {
            Text(if (supported.isEmpty()) "Touch only" else mode.label)
        }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            for (choice in GamepadMotionMode.entries) {
                if (choice != GamepadMotionMode.Touch && choice !in supported) continue
                DropdownMenuItem(
                    text = { Text(choice.label) },
                    onClick = {
                        open = false
                        select(choice)
                    },
                )
            }
        }
    }
}

@Composable
private fun LayoutMenu(
    layout: GamepadLayout,
    select: (GamepadLayout) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({ open = true }) { Text(layout.name) }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            GamepadLayout.entries.forEach { choice ->
                DropdownMenuItem(text = { Text(choice.name) }, onClick = {
                    open = false
                    select(choice)
                })
            }
        }
    }
}
