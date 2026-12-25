package com.nuvio.app

import androidx.compose.runtime.Composable
import com.nuvio.app.controller.ControllerNavigationHost
import com.nuvio.app.navigation.AppRoute
import com.nuvio.app.navigation.TabsRoute

/**
 * The gamepad's app-wide buttons: B goes back, the bumpers change page, Y opens Search. It also
 * tells the keyboard handling when the player is on screen.
 */
@Composable
internal fun AppControllerNavigation(
    currentRoute: AppRoute?,
    selectedTab: AppScreenTab,
    leavePage: () -> Unit,
    openTab: (AppScreenTab) -> Unit,
    focusSearch: () -> Unit,
) {
    fun step(by: Int): Boolean {
        if (currentRoute !is TabsRoute) return false
        openTab(neighbouringTab(selectedTab, by))
        return true
    }
    ControllerNavigationHost(
        currentRoute = currentRoute,
        selectedTab = selectedTab,
        onBack = { leavePage(); true },
        onBumperLeft = { step(-1) },
        onBumperRight = { step(1) },
        onSearch = {
            if (currentRoute is TabsRoute) {
                openTab(AppScreenTab.Search)
                focusSearch()
                true
            } else false
        },
    )
}

/** More is the phone menu's page: the bumpers skip it. */
internal fun neighbouringTab(tab: AppScreenTab, by: Int): AppScreenTab {
    val pages = AppScreenTab.entries - AppScreenTab.More
    val at = pages.indexOf(tab).coerceAtLeast(0)
    return pages[(at + by + pages.size) % pages.size]
}
