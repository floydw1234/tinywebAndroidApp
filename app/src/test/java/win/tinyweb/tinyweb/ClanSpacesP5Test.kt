package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.Chores
import win.tinyweb.wire.Identity
import win.tinyweb.wire.NodeClient
import win.tinyweb.wire.NodeFamilyRole
import win.tinyweb.wire.NodeUser
import java.io.File

/** P5 clan spaces: clan record opens the spaces, crossed features aim at the clan dataset, excluded features absent, clan-admin gate. */
class ClanSpacesP5Test {

    private fun source(fileName: String): String {
        val candidates = listOf(
            File("src/main/java/win/tinyweb/tinyweb/$fileName"),
            File("app/src/main/java/win/tinyweb/tinyweb/$fileName"),
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("$fileName not found from ${File("").absolutePath}")
    }

    private fun clanFamily(): Family {
        val id = Identity.generate("Cousin").copy(enrolled = true, nodeBaseUrl = "https://box.test/d/clan")
        return Family(id, null, kind = FamilyKind.CLAN, householdName = "The Clan")
    }

    @Test
    fun houseOnlyLoadersRefuseOnAClanModel() {
        // Parity with iOS ctxscope: the refusal is in the loader, not only
        // at call sites — a clan model never issues house-only routes.
        assertFalse(ClanSpaces.houseLoaderMayRun(isClan = true))
        assertTrue(ClanSpaces.houseLoaderMayRun(isClan = false))
        val vm = modelSources()
        assertTrue(vm.contains("if (!ClanSpaces.houseLoaderMayRun(state.isClanSpace())) return\n        val id = host.identity() ?: return; if (!id.enrolled) return\n        val rows = withContext(Dispatchers.IO) { host.client().locations(id) }"))
    }

    @Test
    fun clanRecordOpensTheSpaces() {
        val fam = clanFamily()
        assertEquals(FamilyKind.CLAN, fam.kind)
        assertEquals("Clan", fam.kindCaption)
        assertEquals("The Clan", fam.switcherTitle)
        // Persisted kind round-trips (index 26), so a reopened clan record stays a clan.
        val decoded = FamilyLineCodec.decode(FamilyLineCodec.encode(fam))!!
        assertEquals(FamilyKind.CLAN, decoded.kind)
        assertEquals("https://box.test/d/clan", decoded.identity.nodeBaseUrl)
        // UiState detection: kind alone, dataset_kind alone, and neither.
        assertTrue(UiState(families = listOf(fam), activeFamily = 0).isClanSpace())
        assertTrue(UiState(families = listOf(fam.copy(kind = FamilyKind.HOSTED)), activeFamily = 0, datasetKind = "neighborhood").isClanSpace())
        assertTrue(ClanSpaces.isClan(null, "Neighborhood"))
        assertFalse(UiState(families = listOf(fam.copy(kind = FamilyKind.HOME)), activeFamily = 0, datasetKind = "home").isClanSpace())
        assertEquals(FamilyKind.CLAN, ClanSpaces.kindForDatasetKind("neighborhood", FamilyKind.HOSTED))
        assertEquals(FamilyKind.HOSTED, ClanSpaces.kindForDatasetKind("home", FamilyKind.HOSTED))
        assertEquals(FamilyKind.HOME, ClanSpaces.kindForDatasetKind(null, FamilyKind.HOME))
    }

    @Test
    fun crossedFeaturesReadWriteAgainstClanDataset() {
        val clanBase = "https://box.test/d/clan"
        // Same home routes, clan base: bulletin/groups, messages, photo wall, events, RSVP, announcements, games.
        for (path in listOf("/groups", "/messages/submit", "/messages/recent", "/photo-posts", "/events", "/events/rsvps", "/announcements", "/games", "/game-chat", "/content/submit")) {
            assertEquals("$clanBase$path", NodeClient.requestUrl(clanBase, path))
        }
        // The app builds every client from the active family's base, so switching to the clan re-aims all of them.
        val vm = modelSources()
        assertTrue(vm.contains("NodeClient(url, BuildConfig.TW_DEV_KEY, fam?.tlsCertSha256)"))
        assertTrue(vm.contains("nodeUrlFor(fam) ?: throw NodeUrlMissingException()"))
        assertTrue(vm.contains("ClanSpaces.kindForDatasetKind(full?.datasetKind"))
        // No parallel feature code: crossed lists name the reused features only.
        assertEquals(listOf("bulletin chat", "messages", "photo wall", "events", "announcements"), ClanSpaces.CROSSED_FEATURES)
    }

    @Test
    fun excludedFeaturesAbsentFromClanView() {
        assertEquals(listOf("chores", "shopping", "bedrooms", "parent controls", "monitoring", "utility room", "game room"), ClanSpaces.EXCLUDED_FEATURES)
        assertFalse(ClanSpaces.showsBedrooms(isClan = true))
        assertFalse(ClanSpaces.showsChores(isClan = true))
        assertFalse(ClanSpaces.showsShopping(isClan = true))
        assertFalse(ClanSpaces.showsMonitoring(isClan = true))
        assertFalse(ClanSpaces.showsParentControls(isClan = true))
        assertFalse(ClanSpaces.showsUtilityRoom(isClan = true))
        assertFalse(ClanSpaces.showsFamilyMap(isClan = true))
        assertFalse(ClanSpaces.showsWatchTv(isClan = true))
        assertTrue(ClanSpaces.showsBedrooms(isClan = false))
        assertTrue(ClanSpaces.showsChores(isClan = false))
        assertFalse(ClanSpaces.showsGames(isClan = true))
        assertTrue(ClanSpaces.showsGames(isClan = false))
        assertTrue(ClanSpaces.showsEvents(isClan = true))
        assertTrue(ClanSpaces.showsPhotoWall(isClan = true))
        // No bedrooms for a clan viewer even with members present.
        val members = listOf(NodeUser("aa".repeat(32), "Amy"), NodeUser("bb".repeat(32), "Ben"))
        assertTrue(bedroomsForClanViewer(members, "aa".repeat(32), isHelper = false, isClan = true).isEmpty())
        assertEquals(1, bedroomsForClanViewer(members, "aa".repeat(32), isHelper = false, isClan = false).size)
        // Screens and navigation are gated, not just hidden by convention.
        val main = screenSources()
        assertTrue(main.contains("ClanSpaces.showsBedrooms(vm.isClan())"))
        assertTrue(main.contains("ClanSpaces.showsChores(vm.isClan())"))
        assertTrue(main.contains("ClanSpaces.showsUtilityRoom(vm.isClan())"))
        assertTrue(main.contains("ClanSpaces.showsWatchTv(vm.isClan())"))
        val vm = modelSources()
        assertTrue(vm.contains("if (isClan()) return"))
        assertTrue(vm.contains("if (!isClan()) { choreChart.loadChores(); location.loadLocations() }"))
    }

    @Test
    fun clanTitlesAndBulletinLabel() {
        assertEquals("Neighborhood", ClanSpaces.houseTitle(isClan = true))
        assertEquals("House", ClanSpaces.houseTitle(isClan = false))
        assertEquals("Neighborhood — Clan events", ClanSpaces.kitchenTitle(isClan = true))
        assertEquals("📋 Group Chat", ClanSpaces.bulletinLabel(isClan = true, "Bulletin Board"))
        assertTrue(ClanSpaces.bulletinLabel(isClan = false, "Living Room").contains("Family bulletin — Living Room"))
        // The room stays the Bulletin Board; the chat in it is the Group Chat.
        assertEquals("Bulletin Board", ClanSpaces.livingRoomTitle(isClan = true))
    }

    @Test
    fun theNeighborhoodChatIsTheGroupChatWhateverAnOlderBoxCallsIt() {
        val board = win.tinyweb.wire.NodeGroup("aa", "Bulletin Board", "bb", emptyList(), isBulletin = true)
        val other = win.tinyweb.wire.NodeGroup("cc", "Adults", "bb", emptyList())
        val living = win.tinyweb.wire.NodeGroup("dd", "Living Room", "bb", emptyList(), isBulletin = true)
        assertEquals("Group Chat", ClanSpaces.groupChatName(isClan = true, board))
        assertEquals("Adults", ClanSpaces.groupChatName(isClan = true, other))
        assertEquals("Living Room", ClanSpaces.groupChatName(isClan = false, living))
    }
}
