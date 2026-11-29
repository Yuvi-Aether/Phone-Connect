package application.phoneconnect.gamepad

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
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
    input: GamepadScreenInput,
    cutouts: List<IntRect> = emptyList(),
    connection: @Composable () -> Unit,
) {
    val dark =
        when (theme) {
            ThemePreference.System -> isSystemInDarkTheme()
            ThemePreference.Light -> false
            ThemePreference.Dark -> true
        }
    val select by rememberUpdatedState(selectProfile)
    val save by rememberUpdatedState(saveProfile)
    val send by rememberUpdatedState(input.send)
    val editor = remember { LayoutEditor(initialProfile, { select(it) }, { save(it) }) }
    val editing = editor.draft != null
    val playing =
        remember(editor.profile, editing, input.sessionId, input.resetGeneration) {
            GamepadPlayState(GamepadInput(editor.profile))
        }
    val skin = gamepadSkins[editor.profile.layout]
    val colors = remember(skin, dark) { skin?.colorScheme() ?: if (dark) darkColorScheme() else lightColorScheme() }
    val modes = input.motionSource.modes
    val motionMode = editor.profile.motionMode.takeIf { it in modes } ?: GamepadMotionMode.Touch
    val publish: (GamepadState) -> Unit = { playing.publish(it, send) }
    MaterialTheme(colors) {
        GamepadMotion(playing, input.motionSource, motionMode, input.sensorsActive, editing, input.send)
        GamepadSurface(editor, playing, skin, cutouts, publish)
        if (editor.optionsOpen) {
            GamepadOptionsPanel(
                editor,
                playing,
                input.motionSource,
                motionMode,
                input.sessionId,
                close,
                connection,
                input.send,
            )
        }
    }
}

private class LayoutEditor(
    initial: GamepadProfile,
    private val selectProfile: (GamepadLayout) -> GamepadProfile,
    private val write: (GamepadProfile) -> Unit,
) {
    var optionsOpen by mutableStateOf(false)
    var editorVisible by mutableStateOf(false)
    val optionsLabel: String
        get() =
            when {
                draft == null -> "GameMode options"
                editorVisible -> "Hide profile editor"
                else -> "Show profile editor"
            }
    var profile by mutableStateOf(initial)
    var draft by mutableStateOf<GamepadProfile?>(null)
    var selected by mutableStateOf(GamepadControl.LeftStick)

    fun save() {
        val edited = draft ?: return
        write(edited)
        profile = edited
        draft = null
    }

    fun select(layout: GamepadLayout) {
        profile = selectProfile(layout)
    }

    fun changeMotion(mode: GamepadMotionMode) {
        val updated = profile.copy(motionMode = mode)
        write(updated)
        profile = updated
        optionsOpen = false
    }

    fun toggleOptions() {
        if (draft != null) editorVisible = !editorVisible else optionsOpen = true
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
            Modifier.safeDrawingPadding().widthIn(max = 440.dp).fillMaxWidth(OPTIONS_DIALOG_WIDTH_FRACTION),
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

private const val OPTIONS_DIALOG_WIDTH_FRACTION = 0.9f

@Composable
private fun GamepadMotion(
    playing: GamepadPlayState,
    motionSource: GamepadMotionSource,
    motionMode: GamepadMotionMode,
    sensorsActive: Boolean,
    editing: Boolean,
    send: (GamepadState) -> Unit,
) {
    val onSend by rememberUpdatedState(send)
    LaunchedEffect(playing, motionSource, motionMode, sensorsActive) {
        playing.motionReady = false
        playing.input = playing.controls.motion(null)
        onSend(playing.input)
        if (motionMode != GamepadMotionMode.Touch && sensorsActive && !editing) {
            motionSource.samples(motionMode).collectLatest { angles ->
                playing.motionReady = angles != null
                playing.publish(playing.controls.motion(angles), onSend)
                if (angles != null) {
                    delay(MOTION_TIMEOUT_MILLIS)
                    playing.motionReady = false
                    playing.publish(playing.controls.motion(null), onSend)
                }
            }
        }
    }
}

@Composable
private fun GamepadSurface(
    editor: LayoutEditor,
    playing: GamepadPlayState,
    skin: GamepadSkin?,
    cutouts: List<IntRect>,
    publish: (GamepadState) -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(skin?.panel ?: MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        GamepadBoard(
            profile = editor.draft ?: editor.profile,
            input = playing.input,
            selection = editor.selected.takeIf { editor.draft != null },
            modifier = Modifier.fillMaxSize(),
            cutouts = cutouts,
            optionsLabel = editor.optionsLabel,
            actions =
                GamepadBoardActions(
                    onOptions = editor::toggleOptions,
                    onInput = { control, sample -> publish(playing.controls.touch(control, sample)) },
                    onTouchpadMove = { sample -> publish(playing.controls.touchpad(sample)) },
                    onTouchpadPress = { pressed -> publish(playing.controls.pressTouchpad(pressed)) },
                    onSelect = { editor.selected = it },
                    onMove = editor::move,
                ),
        )
        GamepadEditorOverlay(editor)
    }
}

@Composable
private fun BoxScope.GamepadEditorOverlay(editor: LayoutEditor) {
    editor.draft?.takeIf { editor.editorVisible }?.let { edited ->
        ProfileEditor(
            edited,
            editor.selected,
            onSelect = { editor.selected = it },
            onEdit = { editor.draft = it },
            cancel = { editor.draft = null },
            save = { editor.save() },
            hide = { editor.editorVisible = false },
            modifier =
                Modifier
                    .matchParentSize()
                    .zIndex(1f)
                    .safeDrawingPadding()
                    .padding(8.dp),
        )
    }
}

@Composable
private fun GamepadLayoutOptions(
    editor: LayoutEditor,
    connection: @Composable () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        connection()
        LayoutMenu(editor.profile.layout) {
            editor.select(it)
        }
    }
}

@Composable
private fun GamepadMotionOptions(
    editor: LayoutEditor,
    playing: GamepadPlayState,
    motionSource: GamepadMotionSource,
    motionMode: GamepadMotionMode,
    send: (GamepadState) -> Unit,
) {
    val modes = motionSource.modes
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MotionMenu(motionMode, modes) { mode ->
            editor.changeMotion(mode)
        }
        if (motionMode != GamepadMotionMode.Touch) {
            TextButton({
                playing.motionReady = false
                playing.publish(playing.controls.motion(null), send)
                motionSource.recenter(motionMode)
                editor.optionsOpen = false
            }) { Text("Recenter") }
        }
    }
}

@Composable
private fun GamepadOptionsPanel(
    editor: LayoutEditor,
    playing: GamepadPlayState,
    motionSource: GamepadMotionSource,
    motionMode: GamepadMotionMode,
    activeSessionId: String?,
    close: () -> Unit,
    connection: @Composable () -> Unit,
    send: (GamepadState) -> Unit,
) {
    val status =
        when {
            motionMode != GamepadMotionMode.Touch &&
                !playing.motionReady -> "Waiting for motion · Touch controls available"

            activeSessionId != null -> "Controller connected"

            else -> "Layout preview"
        }
    GamepadOptions(status, dismiss = { editor.optionsOpen = false }) {
        GamepadLayoutOptions(editor, connection)
        GamepadMotionOptions(editor, playing, motionSource, motionMode, send)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(close) { Text("Exit GameMode") }
            Spacer(Modifier.weight(1f))
            Button({
                editor.draft = editor.profile
                editor.editorVisible = true
                editor.optionsOpen = false
            }) { Text("Edit profile") }
        }
    }
}

private class GamepadPlayState(
    val controls: GamepadInput,
) {
    var input by mutableStateOf(GamepadState())
    var motionReady by mutableStateOf(false)

    fun publish(
        next: GamepadState,
        send: (GamepadState) -> Unit,
    ) {
        if (next != input) {
            input = next
            send(next)
        }
    }
}

data class GamepadScreenInput(
    val sessionId: String?,
    val send: (GamepadState) -> Unit,
    val motionSource: GamepadMotionSource,
    val sensorsActive: Boolean,
    val resetGeneration: Int = 0,
)
