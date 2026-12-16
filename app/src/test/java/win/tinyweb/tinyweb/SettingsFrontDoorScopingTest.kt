package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.Identity
import java.io.File

/** Settings + Front Door scoping (brief `BRIEF-settings-android`), mirroring iOS XCTest. */
class SettingsFrontDoorScopingTest {

    private fun source(fileName: String): String {
        val candidates = listOf(
            File("src/main/java/win/tinyweb/tinyweb/$fileName"),
            File("app/src/main/java/win/tinyweb/tinyweb/$fileName"),
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("$fileName not found from ${File("").absolutePath}")
    }

  // MARK: Scope table

    @Test
    fun settingsScopeTable() {
        assertEquals(SettingsScope.GLOBAL, SettingsItem.FAMILY_SWITCHER.scope)
        assertEquals(SettingsScope.GLOBAL, SettingsItem.YOUR_DEVICES.scope)
        assertEquals(SettingsScope.GLOBAL, SettingsItem.JOIN_OR_SET_UP.scope)
        val global = setOf(SettingsItem.FAMILY_SWITCHER, SettingsItem.YOUR_DEVICES, SettingsItem.JOIN_OR_SET_UP)
        for (item in SettingsItem.entries) {
            if (item !in global) {
                assertEquals("$item", SettingsScope.ACTIVE_FAMILY, item.scope)
            }
        }
    }

    @Test
    fun frontDoorScopeTable() {
        assertEquals(SettingsScope.GLOBAL, FrontDoorItem.FAMILY_SWITCHER.scope)
        assertEquals(SettingsScope.GLOBAL, FrontDoorItem.JOIN_OR_SET_UP.scope)
        assertEquals(SettingsScope.ACTIVE_NEIGHBORHOOD, FrontDoorItem.NEIGHBORHOOD_INVITE.scope)
        assertEquals(SettingsScope.ACTIVE_NEIGHBORHOOD, FrontDoorItem.NEIGHBORHOOD_MEMBERS.scope)
        val exceptions = setOf(
            FrontDoorItem.FAMILY_SWITCHER,
            FrontDoorItem.JOIN_OR_SET_UP,
            FrontDoorItem.NEIGHBORHOOD_INVITE,
            FrontDoorItem.NEIGHBORHOOD_MEMBERS,
        )
        for (item in FrontDoorItem.entries) {
            if (item !in exceptions) {
                assertEquals("$item", SettingsScope.ACTIVE_FAMILY, item.scope)
            }
        }
    }

  // MARK: Same-box neighborhood ownership

    private fun family(url: String, kind: FamilyKind): Family =
        Family(Identity.generate("Me").copy(enrolled = true, nodeBaseUrl = url), null, kind = kind)

    @Test
    fun ownNeighborhoodRequiresSameBox() {
        val homeA = family("https://a.test/api", FamilyKind.HOME)
        val clanA = family("https://a.test/api/d/hood", FamilyKind.CLAN)
        val clanOther = family("https://other.test/api/d/hood", FamilyKind.CLAN)

        assertTrue(FamilyBoxScope.activeFamilyHasOwnNeighborhood(homeA, listOf(homeA, clanA)))
        assertFalse(FamilyBoxScope.activeFamilyHasOwnNeighborhood(homeA, listOf(homeA, clanOther)))
        assertFalse(FamilyBoxScope.activeFamilyHasOwnNeighborhood(homeA, listOf(homeA)))
        assertFalse(FamilyBoxScope.activeFamilyHasOwnNeighborhood(clanA, listOf(homeA, clanA)))
        assertEquals(
            clanA.id,
            FamilyBoxScope.ownClanRecord(homeA, listOf(homeA, clanOther, clanA))?.id,
        )
        assertEquals(clanA.id, FamilyBoxScope.ownClanRecord(clanA, listOf(homeA, clanA))?.id)
        assertNull(FamilyBoxScope.ownClanRecord(homeA, listOf(homeA, clanOther)))
    }

  // MARK: Front Door gates

    @Test
    fun foundNeighborhoodGateIsActiveScoped() {
        assertTrue(
            FrontDoorScoping.showsFoundNeighborhood(
                isFamilyFounder = true,
                isClanFamily = false,
                activeFamilyHasOwnNeighborhood = false,
            ),
        )
        assertFalse(
            FrontDoorScoping.showsFoundNeighborhood(
                isFamilyFounder = true,
                isClanFamily = false,
                activeFamilyHasOwnNeighborhood = true,
            ),
        )
        assertFalse(
            FrontDoorScoping.showsFoundNeighborhood(
                isFamilyFounder = true,
                isClanFamily = true,
                activeFamilyHasOwnNeighborhood = false,
            ),
        )
        assertFalse(
            FrontDoorScoping.showsFoundNeighborhood(
                isFamilyFounder = false,
                isClanFamily = false,
                activeFamilyHasOwnNeighborhood = false,
            ),
        )
    }

    @Test
    fun neighborhoodInviteToolsGateIsActiveScoped() {
        assertTrue(
            FrontDoorScoping.showsNeighborhoodInviteTools(
                isClanFamily = false,
                isNeighborhoodFounder = false,
                activeFamilyHasOwnNeighborhood = true,
            ),
        )
        assertFalse(
            FrontDoorScoping.showsNeighborhoodInviteTools(
                isClanFamily = false,
                isNeighborhoodFounder = false,
                activeFamilyHasOwnNeighborhood = false,
            ),
        )
        assertTrue(
            FrontDoorScoping.showsNeighborhoodInviteTools(
                isClanFamily = true,
                isNeighborhoodFounder = true,
                activeFamilyHasOwnNeighborhood = false,
            ),
        )
        assertFalse(
            FrontDoorScoping.showsNeighborhoodInviteTools(
                isClanFamily = true,
                isNeighborhoodFounder = false,
                activeFamilyHasOwnNeighborhood = true,
            ),
        )
    }

    @Test
    fun membersAndInboxGates() {
        assertTrue(FrontDoorScoping.showsNeighborhoodMembers(isClanFamily = true))
        assertFalse(FrontDoorScoping.showsNeighborhoodMembers(isClanFamily = false))
        assertTrue(FrontDoorScoping.showsFounderInbox(isFamilyFounder = true, isClanFamily = false))
        assertFalse(FrontDoorScoping.showsFounderInbox(isFamilyFounder = true, isClanFamily = true))
        assertFalse(FrontDoorScoping.showsFounderInbox(isFamilyFounder = false, isClanFamily = false))
    }

  // MARK: Switch clears Settings / Front Door scoped state

    @Test
    fun switchUsesClearedForFamilySwitch() {
        val vm = source("AppViewModel.kt")
        assertTrue(vm.contains("clearedForFamilySwitch("))
    }

    @Test
    fun clearedForFamilySwitchDropsSettingsAndRemoteInviteState() {
        val seeded = UiState(
            families = listOf(family("https://a.test/api", FamilyKind.HOME)),
            activeFamily = 0,
            syncStatus = win.tinyweb.wire.SyncStatus(ownRecords = 1, ownBlobs = 0, peers = emptyList()),
            syncStatusError = "old",
            familyVisibility = listOf(
                win.tinyweb.wire.FamilyVisibilitySetting("aa", win.tinyweb.wire.VisibilityLevel.FULL, win.tinyweb.wire.VisibilityLevel.FULL, true),
            ),
            householdDevices = listOf(win.tinyweb.wire.HouseholdMemberDevices(memberHex = "aa", devices = emptyList())),
            remoteInviteStatus = win.tinyweb.wire.RemoteInviteRecord(
                inviteId = "inv",
                role = "user",
                membershipKind = "resident",
            ),
        )
        val cleared = seeded.clearedForFamilySwitch(0, seeded.families, emptyMap(), Screen.HOUSE)
        assertNull(cleared.syncStatus)
        assertNull(cleared.syncStatusError)
        assertTrue(cleared.familyVisibility.isEmpty())
        assertTrue(cleared.householdDevices.isEmpty())
        assertNull(cleared.remoteInviteStatus)
        assertNull(cleared.remoteAddEnabled)
    }

  // MARK: Loader generation guards

    @Test
    fun syncAndRemoteInviteLoadersGuardActiveFamily() {
        val vm = source("AppViewModel.kt")
        val loadSync = vm.substringAfter("fun loadSyncStatus()").substringBefore("\n    fun ")
        assertTrue(loadSync.contains("familyIndex"))
        assertTrue(loadSync.contains("activeFamily != familyIndex"))
        assertTrue(vm.contains("activeFamily == familyIndex"))
        assertTrue(vm.contains("isRemoteInviteBusy = false"))
    }

    @Test
    fun viewModelExposesActiveFamilyNeighborhoodFacts() {
        val vm = source("AppViewModel.kt")
        assertTrue(vm.contains("fun activeFamilyHasNeighborhood()"))
        assertTrue(vm.contains("FamilyBoxScope.activeFamilyHasOwnNeighborhood"))
        assertTrue(vm.contains("fun showsNeighborhoodInviteTools()"))
    }
}