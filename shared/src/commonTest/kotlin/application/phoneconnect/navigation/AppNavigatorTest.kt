package application.phoneconnect.navigation

import kotlin.test.Test
import kotlin.test.assertEquals

class AppNavigatorTest {
    @Test
    fun controlReturnsToItsEntryTabWithoutOverwritingItOnRepeatedSelection() {
        val navigator = AppNavigator()
        navigator.navigate(AppTab.Devices)
        navigator.navigate(AppTab.Control)
        navigator.navigate(AppTab.Control)
        navigator.leaveControl()
        assertEquals(AppTab.Devices, navigator.tab)

        navigator.navigate(AppTab.Screen)
        navigator.navigate(AppTab.Control)
        navigator.leaveControl()
        assertEquals(AppTab.Screen, navigator.tab)
    }
}
