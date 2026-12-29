package win.tinyweb.tinyweb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Sharing where this person is, and the family's map. */
class LocationController internal constructor(private val host: FeatureHost, private val phone: PhoneModel) {

    private val state: UiState get() = host.state.value

    fun hasFineLocation(): Boolean = phone.hasFineLocation()

    fun hasBackgroundLocation(): Boolean = phone.hasBackgroundLocation()

    /** Permission was refused: sharing stays off, said in plain words. */
    fun onLocationPermissionDenied() {
        host.update { it.copy(locationMessage = "Location sharing stays off because this phone did not allow TinyWeb to use your location. To share, open Settings, tap Apps, TinyWeb, Permissions, Location, and allow it, then choose sharing again here.") }
    }

    fun setLocationPrecise(precise: Boolean) = host.updateFamily { it.copy(locationPrecise = precise) }

    fun setLocationMode(mode: String) {
        val fam = host.family() ?: return
        if (mode == fam.locationMode) return
        if (mode == LocationModes.OFF) {
            // Publish the tombstone once, best effort, then stop.
            val before = fam
            host.scope.launch {
                withContext(Dispatchers.IO) { try { LocationPublisher(host.app).publishTombstone(before) } catch (e: Exception) { null } }
                host.updateFamily { it.copy(locationMode = LocationModes.OFF) }
                phone.applyLocationSharing()
                host.update { it.copy(locationMessage = "Location sharing is off. Your family can no longer see where you are.") }
                loadLocationsInternal()
            }
            return
        }
        host.updateFamily { it.copy(locationMode = mode) }
        phone.applyLocationSharing()
        host.update {
            it.copy(locationMessage = if (mode == LocationModes.WHILE_USING) "Sharing while you use TinyWeb. Your family can see roughly where you are when the app is open."
                else "Sharing is on, even when TinyWeb is in the background. A note stays in your notifications while it is on, and you can turn it off here any time.")
        }
        if (mode == LocationModes.WHILE_USING) phone.requestImmediateFix()
    }

    fun loadLocations() = host.run { loadLocationsInternal() }

    internal suspend fun loadLocationsInternal() {
        try { loadLocationsThrowing() } catch (e: Exception) { /* best-effort outside the house load */ }
    }

    /** Locations fetch that throws on failure, for the house load's Locations step. */
    internal suspend fun loadLocationsThrowing() {
        // The fetch runs off the main thread whoever calls: after sharing was
        // turned off this ran on the main thread and Android refused it (Dec 26 audit).
        if (!ClanSpaces.houseLoaderMayRun(state.isClanSpace())) return
        val id = host.identity() ?: return; if (!id.enrolled) return
        val rows = withContext(Dispatchers.IO) { host.client().locations(id) }
        host.update { it.copy(locations = rows) }
        // Reverse-geocode on this phone, lazily, for rows we have not named yet.
        val missing = rows.filter { !state.placeNames.containsKey(it.memberHex.lowercase()) }
        for (row in missing) {
            val name = withContext(Dispatchers.IO) { PlaceNames.reverse(host.app, row.latitude, row.longitude) }
            if (name != null) host.update { it.copy(placeNames = it.placeNames + (row.memberHex.lowercase() to name)) }
        }
    }

    fun openFamilyMap(focusMemberHex: String?) {
        if (state.isClanSpace()) return
        host.update { it.copy(screen = Screen.FAMILY_MAP, cameFrom = if (it.screen == Screen.PROFILE) Screen.PROFILE else null, mapFocusMemberHex = focusMemberHex) }
        loadLocations()
    }
}
