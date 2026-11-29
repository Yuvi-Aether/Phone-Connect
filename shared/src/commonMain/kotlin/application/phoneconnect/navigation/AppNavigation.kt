package application.phoneconnect.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.RemotePhase
import application.phoneconnect.control.RemoteSessionState
import application.phoneconnect.model.DevicePlatform

internal enum class AppTab(
    val label: String,
    val feature: RemoteFeature? = null,
) {
    Home("Home"),
    Devices("Devices"),
    Control("Control", RemoteFeature.Control),
    GameMode("Game mode", RemoteFeature.GameMode),
    Screen("Screen", RemoteFeature.Screen),
    Webcam("Webcam", RemoteFeature.Webcam),
    Settings("Settings"),
    ;

    fun pendingCount(sessions: List<RemoteSessionState>): Int =
        sessions.count { it.feature == feature && it.phase == RemotePhase.AwaitingConsent }

    fun isFullscreen(platform: DevicePlatform): Boolean = this == Control && platform == DevicePlatform.Android
}

@Composable
internal fun AppNavigation(
    tab: AppTab,
    onTabChange: (AppTab) -> Unit,
    sessions: List<RemoteSessionState>,
    compact: Boolean,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
            val rows = if (compact) AppTab.entries.chunked(4) else listOf(AppTab.entries)
            for (row in rows) {
                NavigationRow(row, tab, onTabChange, sessions)
            }
        }
    }
}

@Composable
private fun NavigationRow(
    items: List<AppTab>,
    tab: AppTab,
    onTabChange: (AppTab) -> Unit,
    sessions: List<RemoteSessionState>,
) {
    val selectedIndex = items.indexOf(tab)
    SecondaryTabRow(
        selectedTabIndex = selectedIndex.coerceAtLeast(0),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        divider = {},
        indicator = {
            if (selectedIndex >= 0) {
                Box(
                    Modifier
                        .tabIndicatorOffset(selectedIndex, matchContentSize = false)
                        .fillMaxHeight()
                        .padding(4.dp)
                        .background(MaterialTheme.colorScheme.secondaryContainer, CircleShape)
                        .zIndex(-1f),
                )
            }
        },
    ) {
        for (item in items) {
            val pending = item.pendingCount(sessions)
            Tab(
                selected = tab == item,
                onClick = { onTabChange(item) },
                selectedContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                text = {
                    Text(
                        if (pending == 0) item.label else "${item.label} ($pending)",
                        Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center,
                    )
                },
                modifier = Modifier.heightIn(min = 48.dp).clip(CircleShape),
            )
        }
    }
}

internal class AppNavigator {
    var tab by mutableStateOf(AppTab.Home)
        private set
    private var controlPreviousTab = AppTab.Home

    fun navigate(target: AppTab) {
        if (target != tab) {
            if (target == AppTab.Control) controlPreviousTab = tab
            tab = target
        }
    }

    fun leaveControl() = navigate(controlPreviousTab)
}
