package application.phoneconnect.navigation

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.Card
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RippleConfiguration
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import application.phoneconnect.model.ConnectionStatus
import application.phoneconnect.pairing.PairingState
import application.phoneconnect.pairing.ThemePreference

private const val TAB_TRANSITION_MILLIS = 220

// shortcut: Material 3 exposes hover opacity through RippleAlpha; replace when its successor supports hover.
internal val buttonFeedback =
    RippleConfiguration(
        rippleAlpha = RippleAlpha(draggedAlpha = 0.16f, focusedAlpha = 0.1f, hoveredAlpha = 0.12f, pressedAlpha = 0.1f),
    )

@Composable
internal fun AppLayout(
    state: PairingState,
    tab: AppTab,
    onTabChange: (AppTab) -> Unit,
    content: @Composable (AppTab) -> Unit,
) {
    val fullscreen = tab.isFullscreen(state.device.platform)
    val layoutModifier = if (fullscreen) Modifier.fillMaxSize() else Modifier.fillMaxSize().safeDrawingPadding()
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
    ) {
        BoxWithConstraints(layoutModifier) {
            val compact = maxWidth < 720.dp
            Column(Modifier.fillMaxSize()) {
                if (!fullscreen) AppTopBar(state, tab, onTabChange, compact)
                AnimatedContent(
                    targetState = tab,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    transitionSpec = { tabSlide() },
                    label = "Tab slide",
                ) { currentTab ->
                    AppPage(state, currentTab, content)
                }
                if (compact && !fullscreen) AppNavigation(tab, onTabChange, state.remoteSessions, compact = true)
            }
        }
    }
}

private fun AnimatedContentTransitionScope<AppTab>.tabSlide(): ContentTransform {
    val direction =
        if (targetState.ordinal > initialState.ordinal) {
            AnimatedContentTransitionScope.SlideDirection.Start
        } else {
            AnimatedContentTransitionScope.SlideDirection.End
        }
    return slideIntoContainer(direction, tween(TAB_TRANSITION_MILLIS)) togetherWith
        slideOutOfContainer(direction, tween(TAB_TRANSITION_MILLIS))
}

@Composable
private fun AppPage(
    state: PairingState,
    tab: AppTab,
    content: @Composable (AppTab) -> Unit,
) {
    if (tab.isFullscreen(state.device.platform)) {
        content(tab)
        return
    }
    val scrollState = rememberAppScrollState(state, tab)
    Column(
        Modifier.fillMaxSize().verticalScroll(scrollState).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        state.message?.let { message ->
            Card(Modifier.fillMaxWidth()) { Text(message, Modifier.padding(16.dp)) }
        }
        content(tab)
    }
}

@Composable
private fun AppTopBar(
    state: PairingState,
    tab: AppTab,
    onTabChange: (AppTab) -> Unit,
    compact: Boolean,
) {
    AppHeader(state)
    if (!compact) AppNavigation(tab, onTabChange, state.remoteSessions, compact = false)
}

@Composable
private fun AppHeader(state: PairingState) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "Phone Connect",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                state.device.name,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val connected = state.connections.count { it.status == ConnectionStatus.Connected }
        val colors = MaterialTheme.colorScheme
        Surface(
            color = if (connected > 0) colors.secondaryContainer else colors.surfaceContainerHigh,
            contentColor = if (connected > 0) colors.onSecondaryContainer else colors.onSurface,
            shape = MaterialTheme.shapes.small,
        ) {
            Text(
                if (connected == 0) "Ready to connect" else "$connected connected",
                Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

@Composable
internal fun AppTheme(
    preference: ThemePreference,
    content: @Composable () -> Unit,
) {
    val dark =
        when (preference) {
            ThemePreference.System -> isSystemInDarkTheme()
            ThemePreference.Light -> false
            ThemePreference.Dark -> true
        }
    MaterialTheme(colorScheme = appColors(dark)) {
        CompositionLocalProvider(LocalRippleConfiguration provides buttonFeedback, content = content)
    }
}

@Composable
internal fun rememberAppScrollState(
    state: PairingState,
    tab: AppTab,
): ScrollState {
    val scrollState = rememberScrollState()
    LaunchedEffect(tab) { scrollState.scrollTo(0) }
    LaunchedEffect(
        state.transfers
            .lastOrNull()
            ?.request
            ?.id,
    ) {
        if (state.transfers.isNotEmpty()) scrollState.animateScrollTo(0)
    }
    LaunchedEffect(state.receivedClipboard?.id) {
        if (state.receivedClipboard != null) scrollState.animateScrollTo(0)
    }
    return scrollState
}
