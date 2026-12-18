package win.tinyweb.tinyweb

import win.tinyweb.wire.CallPhase

/** What one system-back press should do, decided purely from [UiState]. */
enum class BackAction {
    /** Let the system do its default: finish the activity. */
    Exit,
    /** Swallow the press and do nothing (call overlay). */
    Ignore,
    GoHouse,
    OpenLivingRoom,
    OpenKitchen,
    CloseTvPlayer,
    CloseScanner,
    AbandonJoin,
    ClearEntryRoute,
    OpenGameRoom,
    OpenSettings,
    OpenPerson,
    OpenMonitoringMember,
    OpenPhotoWall,
    OpenStreet,
    LeaveNeighborhood,
}

/**
 * The one system-back decision for a state, mirroring each screen's
 * on-screen back/close affordance so system back and the buttons can
 * never disagree:
 * - HOUSE (and FIRST_RUN with nothing scanned) exits the app; a
 *   neighborhood's front page goes back to the family's house.
 * - CHAT follows its Back button: group chats to the Living Room,
 *   direct chats straight to the House.
 * - FAMILY_MAP follows its "Kitchen" button, players follow their
 *   Done/Living Room close, SCAN_ENTRY follows Cancel ([closeScanner]
 *   picks the destination), and PENDING follows Cancel/Start over
 *   ([abandonJoin]).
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
    return when (state.screen) {
        Screen.HOUSE -> if (state.neighborhoodUrl != null) BackAction.LeaveNeighborhood else BackAction.Exit
        Screen.NEIGHBORHOODS -> BackAction.GoHouse
        Screen.FIRST_RUN ->
            if (state.entryRoute != null) BackAction.ClearEntryRoute else BackAction.Exit
        Screen.ADD_FAMILY ->
            if (state.entryRoute != null) BackAction.ClearEntryRoute else BackAction.GoHouse
        Screen.PENDING -> BackAction.AbandonJoin
        Screen.LIVING_ROOM -> BackAction.GoHouse
        Screen.KITCHEN -> BackAction.GoHouse
        Screen.BEDROOM -> BackAction.GoHouse
        Screen.CHAT ->
            if (state.chatGroup != null) BackAction.OpenLivingRoom else BackAction.GoHouse
        Screen.SETTINGS -> BackAction.GoHouse
        Screen.FRONT_DOOR -> BackAction.GoHouse
        Screen.SCAN_ENTRY -> BackAction.CloseScanner
        Screen.FAMILY_MAP -> BackAction.OpenKitchen
        Screen.GAME_ROOM -> BackAction.GoHouse
        Screen.GAME_MATCH -> BackAction.OpenGameRoom
        Screen.TROPHY_SHELF -> BackAction.OpenGameRoom
        Screen.TV_PLAYER -> BackAction.CloseTvPlayer
        Screen.PERSON -> BackAction.OpenSettings
        Screen.MONITORING_MEMBER -> BackAction.OpenPerson
        Screen.MONITORING_THREAD -> BackAction.OpenMonitoringMember
        Screen.PHOTO_WALL -> BackAction.OpenLivingRoom
        Screen.PHOTO_DETAIL -> BackAction.OpenPhotoWall
        Screen.STREET -> BackAction.GoHouse
        Screen.STREET_HOUSE -> BackAction.OpenStreet
    }
}
