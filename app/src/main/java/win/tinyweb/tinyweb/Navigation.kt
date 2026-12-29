package win.tinyweb.tinyweb

import win.tinyweb.wire.CallPhase

/** What one back press should do, decided purely from [UiState]. */
sealed interface BackAction {
    /** Let the system do its default: finish the activity. */
    data object Exit : BackAction
    /** Swallow the press and do nothing (call overlay). */
    data object Ignore : BackAction
    /** Go to that screen. */
    data class Show(val screen: Screen) : BackAction
    /** Go to where this family opens, which is the waiting screen before anyone let this person in. */
    data object GoHome : BackAction
    data object CloseTvPlayer : BackAction
    data object CloseScanner : BackAction
    data object AbandonJoin : BackAction
    data object ClearEntryRoute : BackAction
    data object LeaveNeighborhood : BackAction
}

/**
 * The one back decision for a state. The system's back and every back
 * button on a screen ask here ([AppViewModel.goBack]), so they can never
 * disagree:
 * - The first screen of a tab goes to the first tab, and from there out
 *   of the app. A neighborhood's page goes back to the family.
 * - A screen with one way in goes back there. One with more goes back to
 *   where it was opened from ([UiState.cameFrom]).
 * - A scanned entry code on FIRST_RUN/ADD_FAMILY is a mid-flow step:
 *   back clears it (the on-screen "Start over") before leaving.
 * - Any live call overlay swallows back entirely: system back must
 *   never hang up, decline, or navigate away from a call.
 */
fun backActionFor(state: UiState): BackAction {
    if (state.call.phase != CallPhase.IDLE) return BackAction.Ignore
    if (state.inGroupCall && !state.groupCallMinimized) return BackAction.Ignore
    // The enrolled name-step sheet dismisses first (dismissing clears the route).
    if (state.showsNameStepSheet()) return BackAction.ClearEntryRoute
    return when (val screen = state.shownScreen()) {
        Screen.CHATS, Screen.PHOTO_WALL, Screen.CALENDAR, Screen.GAMES, Screen.MORE, Screen.NEIGHBORHOOD_HOME -> when {
            screen != state.frontScreen() -> BackAction.Show(state.frontScreen())
            state.neighborhoodUrl != null -> BackAction.LeaveNeighborhood
            else -> BackAction.Exit
        }
        Screen.FIRST_RUN ->
            if (state.entryRoute != null) BackAction.ClearEntryRoute else BackAction.Exit
        Screen.ADD_FAMILY -> when {
            state.entryRoute != null -> BackAction.ClearEntryRoute
            state.cameFrom != null -> BackAction.Show(state.cameFrom)
            else -> BackAction.GoHome
        }
        Screen.PENDING -> BackAction.AbandonJoin
        Screen.CHAT -> BackAction.Show(if (state.isClanSpace()) Screen.NEIGHBORHOOD_HOME else Screen.CHATS)
        Screen.PROFILE -> BackAction.Show(state.cameFrom ?: if (state.chatPartner != null) Screen.CHAT else Screen.CHATS)
        Screen.ADD_SOMEONE, Screen.NEIGHBORHOODS, Screen.FAMILY_MAP -> BackAction.Show(state.cameFrom ?: Screen.MORE)
        Screen.SETTINGS -> BackAction.Show(Screen.MORE)
        Screen.PERSON -> BackAction.Show(Screen.SETTINGS)
        Screen.MONITORING_MEMBER -> BackAction.Show(Screen.PERSON)
        Screen.MONITORING_THREAD -> BackAction.Show(Screen.MONITORING_MEMBER)
        Screen.SCAN_ENTRY -> BackAction.CloseScanner
        Screen.GAME_MATCH, Screen.TROPHY_SHELF -> BackAction.Show(Screen.GAMES)
        Screen.TV_PLAYER -> BackAction.CloseTvPlayer
        Screen.PHOTO_DETAIL -> BackAction.Show(Screen.PHOTO_WALL)
        Screen.STREET, Screen.MEMBER_FAMILIES -> BackAction.Show(Screen.NEIGHBORHOOD_HOME)
    }
}
