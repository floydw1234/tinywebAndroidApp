package win.tinyweb.tinyweb

import android.app.Application
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.Capability
import win.tinyweb.wire.Crypto
import win.tinyweb.wire.Hex
import win.tinyweb.wire.FrontDoorInvite
import win.tinyweb.wire.Identity
import win.tinyweb.wire.NeighborhoodFounding
import win.tinyweb.wire.NodeClient
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch

/**
 * A family's neighborhoods, each with its own model under the family's
 * (iOS `FoundingTests`, `PhoneModelTests`): real models and wire client,
 * two boxes at `/a` and `/b`, neighborhoods at `/d/<name>` on them.
 */
class NeighborhoodModelTest {

    private val HOOD_ID = "44".repeat(32)

    private class Saved(var families: List<Family>) : FamilyStorage {
        override fun loadAll() = families
        override fun activeIndex() = 0
        override fun enqueueSave(families: List<Family>, active: Int) { this.families = families }
        override fun clear() { families = emptyList() }
    }

    private val answers = ConcurrentHashMap<String, String>()
    private val held = ConcurrentHashMap<String, CountDownLatch>()
    private val FAMILY_ID = "55".repeat(32)
    private val server = LocalBox { path ->
        held[path]?.await()
        answers[path] ?: when {
            path.endsWith("/node/info") -> """{"node_pubkey":"${"33".repeat(32)}"}"""
            path.endsWith("/family/id") -> """{"family_id":"$FAMILY_ID"}"""
            else -> null
        }
    }
    @After fun stop() { held.values.forEach { it.countDown() }; server.stop() }

    private val prefs = mutableMapOf<String, SharedPreferences>()
    private val app = object : Application() {
        override fun getSharedPreferences(name: String, mode: Int) = prefs.getOrPut(name) { FamilyStateManifestTest.FakePrefs() }
        override fun getCacheDir() = File(System.getProperty("java.io.tmpdir"), "neighborhood-model-test")
    }

    private val hood = "${server.url}/a/d/hood"
    private val elm = "${server.url}/a/d/elm"
    private fun family(name: String, box: String, vararg hoods: String) = Family(
        Identity.generate(name).copy(enrolled = true, nodeBaseUrl = "${server.url}/$box"), null,
        householdName = "The ${name}s", neighborhoods = hoods.map { NeighborhoodMembership(it, it.substringAfterLast('/')) },
    )

    private fun roles(vararg rows: Pair<String, String>) =
        """{"members":[${rows.joinToString(",") { """{"member_pubkey":"${it.first}","role":"${it.second}","membership_kind":"resident"}""" }}]}"""
    private fun clan(founder: String, mayInvite: Boolean = false) =
        """{"capabilities":{"can_approve_families":$mayInvite},"clan_config":{"neighborhood_name":"Maple","neighborhood_founder_pubkey":"$founder","neighborhood_id":"$HOOD_ID","founded_at":1,"signature":"aa"},"members":[]}"""
    private fun members(vararg hexes: String) =
        """{"members":[${hexes.joinToString(",") { """{"household_founder_pubkey":"$it","household_name":"N","neighborhood_founder_pubkey":"$it","status":"active","admitted_at":1,"admit_signature":"aa"}""" }}],"count":${hexes.size}}"""

    private fun eventually(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!check()) {
            assertTrue("timed out: $what", System.currentTimeMillis() < end)
            Thread.sleep(10)
        }
    }

    /** The family on screen, once its box has said who its founder is. */
    private fun home(phone: PhoneModel, founder: String): AppViewModel {
        val model = phone.current.value
        eventually("roles") { model.state.value.familyRoles.any { it.memberHex == founder && it.role == "founder" } }
        return model
    }

    private fun phone(saved: Saved) = PhoneModel(app, saved, Dispatchers.Unconfined)
    private fun AppViewModel.settled() = eventually("settled") { !state.value.isFoundingBusy }
    private fun sentTo(path: String) = server.sent.filter { it.first == path }.map { it.second }
    private fun field(body: String, name: String) = NodeClient.extractJsonString(body, name)

    @Test
    fun foundingNamesTheFamilyFirstAndSavesTheNeighborhoodOnItsRecord() {
        val a = family("Ay", "a").copy(householdName = null)
        val saved = Saved(listOf(a))
        answers["/a/family/roles"] = roles(a.id to "founder")
        answers["/a/household/config"] = """{"enabled_apps":[],"household_name":"","dataset_kind":"home"}"""
        val model = home(phone(saved), a.id)

        // No name is no refusal (Will, Dec 25: "name should not be a
        // requirement"): the unnamed family's founding goes to the box as is.
        answers["/a/neighborhoods/create"] = """{"error":"Not today"}"""
        model.frontDoor.foundNeighborhood("Maple", "")
        model.settled()
        assertEquals("Not today", model.state.value.foundingError)
        assertEquals(1, sentTo("/a/neighborhoods/create").size)
        assertNull(saved.families.single().householdName)

        answers["/a/household/config"] = """{"enabled_apps":[],"household_name":"The Ays","dataset_kind":"home"}"""
        answers["/a/neighborhoods/create"] = """{"error":"Not today"}"""
        model.frontDoor.foundNeighborhood(" Maple ", "The Ays")
        model.settled()
        assertEquals("Not today", model.state.value.foundingError)
        assertEquals("The Ays", saved.families.single().householdName)
        assertTrue(saved.families.single().neighborhoods.isEmpty())

        answers["/a/neighborhoods/create"] = """{"neighborhood_dataset":"elm"}"""
        answers["/a/d/elm/neighborhood/clan"] = clan(a.id)
        answers["/a/family/neighborhoods"] = listed("elm" to "Maple")
        model.frontDoor.foundNeighborhood(" Maple ", null)
        eventually("saved") { saved.families.single().neighborhoods.isNotEmpty() }
        val body = sentTo("/a/neighborhoods/create").last()
        assertEquals("Maple", field(body, "neighborhood_name"))
        assertFalse("the box asks the family its name", body.contains("household_name"))
        assertEquals("the box says where it is", listOf(elm to "Maple"), saved.families.single().neighborhoods.map { it.hoodBaseUrl to it.name })
        assertEquals("${server.url}/a", saved.families.single().identity.nodeBaseUrl)
    }

    /** A family made before families had ids gets one from its founder's phone when it next connects; nobody else's phone tries. */
    @Test
    fun theFoundersPhoneGivesAFamilyWithNoIdItsId() {
        val a = family("Ay", "a")
        answers["/a/family/roles"] = roles(a.id to "founder")
        answers["/a/family/id"] = """{"family_id":null}"""
        answers["/a/household/config"] = """{"capabilities":{"can_edit":true,"can_represent_family":true},"enabled_apps":[]}"""
        home(phone(Saved(listOf(a))), a.id)
        eventually("given") { sentTo("/a/family/id").isNotEmpty() }
        val body = sentTo("/a/family/id").first()
        val id = Hex.decode(field(body, "family_id")!!)
        assertEquals(32, id.size)
        val at = NodeClient.extractJsonLong(body, "created_at")!!
        assertTrue(
            "signed by the founder",
            Crypto.ed25519Verify(Hex.decode(field(body, "signature")!!), NeighborhoodFounding.familyIdDigest(a.identity.memberPubkey, id, at), a.identity.memberPubkey),
        )
    }

    @Test
    fun aPhoneThatDoesNotSpeakForTheFamilyGivesItNoId() {
        val a = family("Ay", "a")
        answers["/a/family/roles"] = roles("ff".repeat(32) to "founder", a.id to "user")
        answers["/a/family/id"] = """{"family_id":null}"""
        answers["/a/household/config"] = """{"capabilities":{"can_edit":false,"can_represent_family":false},"enabled_apps":[]}"""
        val model = phone(Saved(listOf(a))).current.value
        eventually("house loaded") { server.asked.contains("GET /a/household/config") && !model.state.value.busy }
        assertTrue(sentTo("/a/family/id").isEmpty())
    }

    @Test
    fun aNeighborhoodIsTheSameMemberAtAnotherBaseAndNeverChangesTheFamily() {
        val a = family("Ay", "a", hood, elm)
        val saved = Saved(listOf(a))
        val phone = phone(saved)
        val home = phone.current.value
        home.openNeighborhoodList()
        home.openNeighborhood(hood)
        val open = home.openNeighborhood.value!!
        assertSame(home, phone.current.value)
        assertTrue(open.isClan())
        assertFalse(home.isClan())
        assertEquals(a.id, open.state.value.identity?.memberHex())
        assertEquals(hood, open.state.value.identity?.nodeBaseUrl)
        eventually("its own rooms") { server.asked.contains("GET /a/d/hood/groups") }

        open.intercom.dismissHouseAnnouncement(win.tinyweb.wire.NodeAnnouncement("", "", announcementId = "note"))
        open.location.setLocationPrecise(false)
        val record = saved.families.single()
        assertEquals(listOf(setOf("note"), emptySet<String>()), record.neighborhoods.map { it.dismissedAnnouncementIds })
        assertTrue(record.dismissedAnnouncementIds.isEmpty())
        assertTrue(record.locationPrecise)
        assertEquals("${server.url}/a" to "The Ays", record.identity.nodeBaseUrl to record.householdName)

        // Nobody listens for calls there, so none can be placed, and none are polled for.
        assertFalse(open.canCall)
        assertTrue(server.asked.none { it.startsWith("GET /a/d/hood/calls") })

        assertEquals(BackAction.LeaveNeighborhood, backActionFor(open.state.value))
        open.goBack()
        assertNull(home.openNeighborhood.value)
        assertEquals(Screen.NEIGHBORHOODS, home.state.value.screen)
        assertSame(open, home.neighborhoodModel(hood))
    }

    /** It used to have nowhere to go but the family's first neighborhood. */
    @Test
    fun inviteIsSentAsTheNeighborhoodItWasWrittenIn() {
        val a = family("Ay", "a", hood, elm)
        answers["/a/family/roles"] = roles(a.id to "user")
        answers["/a/d/elm/neighborhood/clan"] = clan(a.id, mayInvite = true)
        answers["/a/d/elm/neighborhood/members"] = members(a.id)
        answers["/a/frontdoor/inbox"] = """{"incoming":[],"outgoing":[]}"""
        answers["/a/neighborhood/invite"] = """{"delivered":true}"""
        val elmModel = phone(Saved(listOf(a))).current.value.neighborhoodModel(elm)!!
        elmModel.hood.inviteFamilyToNeighborhood(" https://other.test/d/parents/ ")
        eventually("sent") { elmModel.state.value.foundingNotice?.startsWith("Invite sent") == true }
        val body = sentTo("/a/neighborhood/invite").single()
        assertEquals("elm", field(body, "neighborhood_dataset"))
        assertEquals("https://other.test/d/parents", field(body, "target_box_url"))
        assertEquals("${server.url}/a", field(body, "founding_box_url"))

        // Whoever did not found it is refused before anything is sent.
        elmModel.settled()
        answers["/a/d/elm/neighborhood/clan"] = clan("ee".repeat(32))
        elmModel.hood.inviteFamilyToNeighborhood("https://other.test")
        eventually("refused") { elmModel.state.value.foundingError == "Only the neighborhood founder can send invites." }
        assertEquals(1, sentTo("/a/neighborhood/invite").size)

        // An http:// typed box address is turned away by the one box-address
        // owner (EntryCode.isValidNodeUrl) before anything is sent.
        elmModel.hood.inviteFamilyToNeighborhood("http://other.test/api")
        eventually("http refused") { elmModel.state.value.foundingError == "That box address is not an https:// box address. Check the address and try again." }
        assertEquals(1, sentTo("/a/neighborhood/invite").size)
    }

    /** Mirror of iOS `testInviteNamingHouseholdAdmitsInSameAction`:
     * a household-naming invite reply produces exactly one admit
     * POST to the hood dataset's `/neighborhood/admit` with the
     * admit body fields; a reply naming no household produces no
     * admit call. */
    @Test
    fun inviteNamingHouseholdAdmitsInSameAction() {
        val a = family("Ay", "a", hood)
        val invited = "bb".repeat(32)
        answers["/a/family/roles"] = roles(a.id to "user")
        answers["/a/d/hood/neighborhood/clan"] = clan(a.id, mayInvite = true)
        answers["/a/d/hood/neighborhood/members"] = members(a.id)
        answers["/a/d/hood/neighborhood/admit"] = """{"status":"pending"}"""
        answers["/a/frontdoor/inbox"] = """{"incoming":[],"outgoing":[]}"""
        answers["/a/neighborhood/invite"] =
            """{"delivered":true,"invited_household_founder_pubkey":"$invited","invited_family_id":"$FAMILY_ID","invited_household_name":"Joneses"}"""
        val hoodModel = phone(Saved(listOf(a))).current.value.neighborhoodModel(hood)!!
        hoodModel.hood.inviteFamilyToNeighborhood("https://other.test/api")
        eventually("admission sent") { sentTo("/a/d/hood/neighborhood/admit").isNotEmpty() }
        hoodModel.settled()
        val admits = sentTo("/a/d/hood/neighborhood/admit")
        assertEquals(1, admits.size)
        val body = admits.single()
        assertEquals(a.id, field(body, "neighborhood_founder_pubkey"))
        assertEquals(invited, field(body, "household_founder_pubkey"))
        assertEquals(FAMILY_ID, field(body, "family_id"))
        assertNull(field(body, "household_name"))
        val at = NodeClient.extractJsonLong(body, "admitted_at")!!
        assertEquals("signed for this neighborhood", NeighborhoodFounding.admitBody(a.identity, HOOD_ID, invited, FAMILY_ID, at), body)
        assertNull(hoodModel.state.value.foundingError)

        // A box that did not take it is an error, and admits nobody.
        answers["/a/neighborhood/invite"] = """{"error":"The other family's box did not take the invitation: 404"}"""
        hoodModel.hood.inviteFamilyToNeighborhood("https://other2.test/api")
        eventually("not sent") { hoodModel.state.value.foundingError?.contains("did not take") == true }
        hoodModel.settled()
        assertEquals(1, sentTo("/a/d/hood/neighborhood/admit").size)
    }

    @Test
    fun acceptingWhileSwitchingFamiliesJoinsTheFamilyThatAccepted() {
        val a = family("Ay", "a"); val b = family("Bee", "b")
        val saved = Saved(listOf(a, b))
        answers["/a/family/roles"] = roles(a.id to "founder")
        answers["/a/frontdoor/inbox"] = """{"incoming":[{"invite_id":"${"11".repeat(16)}","neighborhood_name":"Maple","neighborhood_dataset":"elm","neighborhood_founder_pubkey":"${"ee".repeat(32)}","neighborhood_id":"$HOOD_ID","invited_household_name":"The Ays","status":"delivered"}],"outgoing":[]}"""
        // This box already has a neighborhood called `elm`, so it picked another name.
        answers["/a/frontdoor/inbox/accept"] = """{"status":"accepted","neighborhood_dataset":"hood-1","synced":false}"""
        answers["/a/household/config"] = """{"capabilities":{"can_edit":true,"can_represent_family":true},"enabled_apps":[]}"""
        val phone = phone(saved)
        val model = home(phone, a.id)
        eventually("may answer") { Capability.REPRESENT_FAMILY in model.state.value.houseCan }
        model.frontDoor.loadFrontDoorInbox()
        eventually("inbox") { model.state.value.frontDoorInbox != null }
        answers["/a/family/neighborhoods"] = listed("hood-1" to "Maple")
        held["/a/frontdoor/inbox/accept"] = CountDownLatch(1)
        model.frontDoor.acceptFrontDoorInvite(model.state.value.frontDoorInbox!!.incoming.single())
        eventually("asked") { server.asked.contains("POST /a/frontdoor/inbox/accept") }
        phone.switchFamily(b.id)
        held["/a/frontdoor/inbox/accept"]!!.countDown()
        eventually("joined") { saved.families.first { it.id == a.id }.neighborhoods.isNotEmpty() }
        assertEquals("${server.url}/a/d/hood-1", saved.families.first { it.id == a.id }.neighborhoods.single().hoodBaseUrl)
        assertTrue(saved.families.first { it.id == b.id }.neighborhoods.isEmpty())
    }

    @Test
    fun joiningSaysWhenTheNeighborhoodIsStillArriving() {
        val a = family("Ay", "a")
        val saved = Saved(listOf(a))
        answers["/a/family/roles"] = roles(a.id to "founder")
        answers["/a/frontdoor/inbox"] = """{"incoming":[],"outgoing":[]}"""
        val model = home(phone(saved), a.id)
        val invite = FrontDoorInvite("11".repeat(16), "Maple", "ee".repeat(32), HOOD_ID, neighborhoodDataset = "elm", invitedHouseholdName = "The Ays")

        answers["/a/frontdoor/inbox/accept"] = """{"status":"accepted"}"""
        model.frontDoor.acceptFrontDoorInvite(invite)
        model.settled()
        assertEquals("The box did not confirm where the neighborhood is.", model.state.value.foundingError)
        assertTrue("never guessed", saved.families.single().neighborhoods.isEmpty())

        answers["/a/family/neighborhoods"] = listed("hood-1" to "Maple")
        answers["/a/frontdoor/inbox/accept"] = """{"status":"accepted","neighborhood_dataset":"hood-1","synced":false}"""
        model.frontDoor.acceptFrontDoorInvite(invite)
        model.settled()
        assertEquals("You joined “Maple”. It is still arriving from the other family's box.", model.state.value.foundingNotice)
        assertTrue("nothing to read yet", server.asked.none { it.startsWith("GET /a/d/hood-1/") })

        answers["/a/frontdoor/inbox/accept"] = """{"status":"accepted","neighborhood_dataset":"hood-1","synced":true}"""
        model.frontDoor.acceptFrontDoorInvite(invite)
        eventually("read at once") { server.asked.any { it.startsWith("GET /a/d/hood-1/neighborhood/") } }
        assertEquals("You joined “Maple”.", model.state.value.foundingNotice)
        assertEquals(1, saved.families.single().neighborhoods.size)
    }

    @Test
    fun acceptingBeforeTheFounderApprovesWaitsAndCanBeTakenBack() {
        val a = family("Ay", "a")
        val saved = Saved(listOf(a))
        answers["/a/family/roles"] = roles(a.id to "founder")
        answers["/a/frontdoor/inbox"] = """{"incoming":[],"outgoing":[]}"""
        answers["/a/frontdoor/inbox/accept"] = """{"status":"awaiting_founder","neighborhood_dataset":"hood-1","synced":false}"""
        answers["/a/family/neighborhoods"] = listed("hood-1" to "Maple")
        val model = home(phone(saved), a.id)
        val invite = FrontDoorInvite("11".repeat(16), "Maple", "ee".repeat(32), HOOD_ID, neighborhoodDataset = "elm", invitedHouseholdName = "The Ays")
        model.frontDoor.acceptFrontDoorInvite(invite)
        model.settled()
        assertEquals("You accepted “Maple”. It opens once its founder approves your family.", model.state.value.foundingNotice)
        val waiting = invite.copy(status = "awaiting_founder")
        assertEquals(InviteAnswers(null, "Take back"), InviteAnswers.of(waiting))

        answers["/a/frontdoor/inbox/decline"] = """{"error":"Try again"}"""
        model.frontDoor.declineFrontDoorInvite(waiting)
        model.settled()
        assertEquals("Try again", model.state.value.foundingError)
        assertEquals("still theirs", 1, saved.families.single().neighborhoods.size)

        answers["/a/family/neighborhoods"] = listed()
        answers["/a/frontdoor/inbox/decline"] = """{"status":"declined","neighborhood_dataset":"hood-1"}"""
        model.frontDoor.declineFrontDoorInvite(waiting)
        model.settled()
        assertTrue(saved.families.single().neighborhoods.isEmpty())
    }

    /** A family that accepted first is let in unasked, and only into the neighborhood it was invited to. */
    @Test
    fun aFamilyThatAcceptedFirstIsApprovedInItsOwnNeighborhood() {
        val a = family("Ay", "a", hood, elm)
        val first = "bb".repeat(32); val second = "cc".repeat(32); val elsewhere = "dd".repeat(32)
        fun founderSees(vararg families: String) = members(*families).dropLast(1) + ""","capabilities":{"can_approve_families":true}}"""
        fun sent(id: String, dataset: String, family: String, status: String) =
            """{"invite_id":"${id.repeat(16)}","neighborhood_name":"Maple","neighborhood_dataset":"$dataset","neighborhood_founder_pubkey":"${a.id}","neighborhood_id":"$HOOD_ID","invited_household_founder_pubkey":"$family","invited_family_id":"$FAMILY_ID","invited_household_name":"Joneses","status":"$status"}"""
        answers["/a/family/roles"] = roles(a.id to "founder")
        answers["/a/frontdoor/inbox"] = """{"incoming":[],"outgoing":[${sent("11", "hood", first, "awaiting_founder")},${sent("22", "hood", second, "delivered")},${sent("33", "elm", elsewhere, "awaiting_founder")}]}"""
        answers["/a/d/hood/neighborhood/clan"] = clan(a.id, mayInvite = true)
        answers["/a/d/hood/neighborhood/members"] = founderSees(a.id)
        answers["/a/d/hood/neighborhood/admit"] = """{"status":"active"}"""
        val home = home(phone(Saved(listOf(a))), a.id)
        fun admitted() = sentTo("/a/d/hood/neighborhood/admit").map { field(it, "household_founder_pubkey") }
        home.neighborhoodModel(hood)!!.hood.loadNeighborhoodMembers()
        eventually("both of this neighborhood's") { first in admitted() && second in admitted() }
        eventually("read again") { server.asked.count { it == "GET /a/d/hood/neighborhood/members" } >= 2 }
        assertEquals(listOf<String?>(first, second), admitted())
        answers["/a/d/hood/neighborhood/members"] = founderSees(a.id, first, second)

        // By hand, for when that did not go through.
        val asked = NeighborhoodFounding.parseInbox(answers["/a/frontdoor/inbox"]!!).outgoing[0]
        assertEquals("Joneses accepted. Approve them to let them in.", inviteStatusText(asked, received = false))
        home.frontDoor.approveFamily(asked)
        home.settled()
        assertEquals("You approved Joneses for “Maple”.", home.state.value.foundingNotice)
        assertEquals(2, admitted().count { it == first })
        assertFalse(elsewhere in admitted())
    }

    @Test
    fun onlyAnAnswerFromTheBoxTakesANeighborhoodOffThePhone() {
        val a = family("Ay", "a", hood, elm)
        val saved = Saved(listOf(a))
        val founder = "ff".repeat(32)
        // This member is not the founder; the neighborhood lists families by founder.
        answers["/a/family/roles"] = roles(founder to "founder", a.id to "user")
        val home = home(phone(saved), founder)
        home.openNeighborhood(hood)
        val open = home.openNeighborhood.value!!
        eventually("the box could not say") { open.state.value.neighborhoodMembersError != null }
        assertEquals(2, saved.families.single().neighborhoods.size)

        answers["/a/d/hood/neighborhood/clan"] = clan(founder)
        answers["/a/d/hood/neighborhood/members"] = members(founder)
        open.hood.loadNeighborhoodMembers()
        eventually("still in") { open.state.value.neighborhoodMembers.isNotEmpty() }
        assertEquals(2, saved.families.single().neighborhoods.size)

        // The neighborhood does not show them, but the family's own box says they are in.
        answers["/a/d/hood/neighborhood/members"] = members("ee".repeat(32))
        answers["/a/family/neighborhoods"] = listed("hood" to "hood", "elm" to "elm")
        fun listings() = server.asked.count { it == "GET /a/family/neighborhoods" }
        val before = listings()
        open.hood.loadNeighborhoodMembers()
        eventually("shown") { open.state.value.neighborhoodMembers.singleOrNull()?.householdFounderPubkey == "ee".repeat(32) }
        assertTrue("its box was asked", listings() > before)
        assertEquals(2, saved.families.single().neighborhoods.size)

        answers["/a/family/neighborhoods"] = listed("elm" to "elm")
        open.hood.loadNeighborhoodMembers()
        eventually("gone, and said") { home.state.value.notice?.contains("no longer in that neighborhood") == true }
        assertEquals(1, saved.families.single().neighborhoods.size)
        assertNull(home.openNeighborhood.value)
        assertNull(home.neighborhoodModel(hood))
        assertNotNull(home.neighborhoodModel(elm))
    }

    private fun listed(vararg rows: Pair<String, String>) =
        """{"neighborhoods":[${rows.joinToString(",") { """{"dataset":"${it.first}","name":"${it.second}","status":"active"}""" }}]}"""

    /** Two people in one family, on two phones: only one of them founded the neighborhood. */
    @Test
    fun everyPhoneInTheFamilyShowsTheNeighborhoodsTheFamilysBoxLists() {
        val founder = "ff".repeat(32)
        val me = family("Em", "a")
        val saved = Saved(listOf(me))
        answers["/a/family/roles"] = roles(founder to "founder", me.id to "user")
        answers["/a/family/neighborhoods"] = listed("elm" to "Elm Street")
        val phone = phone(saved)
        val home = home(phone, founder)
        eventually("appeared") { saved.families.single().neighborhoods.isNotEmpty() }
        assertEquals(listOf(elm to "Elm Street"), saved.families.single().neighborhoods.map { it.hoodBaseUrl to it.name })
        assertNotNull(home.neighborhoodModel(elm))

        // Another one is joined; what this phone knows about the first stays.
        home.openNeighborhood(elm)
        val open = home.openNeighborhood.value!!
        open.intercom.dismissHouseAnnouncement(win.tinyweb.wire.NodeAnnouncement("", "", announcementId = "note"))
        answers["/a/family/neighborhoods"] = listed("hood" to "Maple", "elm" to "Elm Road")
        phone.refreshPermissions()
        eventually("both") { saved.families.single().neighborhoods.size == 2 }
        assertEquals(listOf(hood to "Maple", elm to "Elm Road"), saved.families.single().neighborhoods.map { it.hoodBaseUrl to it.name })
        assertEquals(setOf("note"), saved.families.single().neighborhoods.last().dismissedAnnouncementIds)
        assertSame(open, home.openNeighborhood.value)

        // The family is out of the one on screen: it closes here too.
        answers["/a/family/neighborhoods"] = listed("hood" to "Maple")
        phone.refreshPermissions()
        eventually("left") { saved.families.single().neighborhoods.size == 1 }
        assertNull(home.openNeighborhood.value)
        assertNull(home.neighborhoodModel(elm))
        assertNotNull(home.neighborhoodModel(hood))
    }

    @Test
    fun aBoxThatCannotListNeighborhoodsTakesNoneOffThePhone() {
        val a = family("Ay", "a", hood)
        val saved = Saved(listOf(a))
        answers["/a/family/roles"] = roles(a.id to "founder")
        val phone = phone(saved)
        home(phone, a.id)
        fun asked() = server.asked.count { it == "GET /a/family/neighborhoods" }
        for (bad in listOf(null, "{}", """{"neighborhoods":[{"name":"No address"}]}""", LocalBox.refusal("x", "Store error", 401))) {
            if (bad == null) answers.remove("/a/family/neighborhoods") else answers["/a/family/neighborhoods"] = bad
            val before = asked()
            val chores = server.asked.count { it == "GET /a/chores" }
            phone.refreshPermissions()
            // The step after it has started, so its own answer was handled.
            eventually("asked for $bad") { asked() > before && server.asked.count { it == "GET /a/chores" } > chores }
            assertEquals("kept after $bad", listOf(hood), saved.families.single().neighborhoods.map { it.hoodBaseUrl })
        }
    }

    @Test
    fun aListFromBeforeANeighborhoodWasFoundedDoesNotRemoveIt() {
        val a = family("Ay", "a")
        val saved = Saved(listOf(a))
        answers["/a/family/roles"] = roles(a.id to "founder")
        answers["/a/household/config"] = """{"enabled_apps":[],"household_name":"The Ays","dataset_kind":"home"}"""
        answers["/a/neighborhoods/create"] = """{"neighborhood_dataset":"elm"}"""
        val phone = phone(saved)
        val model = home(phone, a.id)
        eventually("house loaded") { !model.state.value.busy }
        answers["/a/family/neighborhoods"] = listed()
        val hold = CountDownLatch(1)
        held["/a/family/neighborhoods"] = hold
        val before = server.asked.count { it == "GET /a/family/neighborhoods" }
        phone.refreshPermissions()
        eventually("asked") { server.asked.count { it == "GET /a/family/neighborhoods" } > before }
        held.remove("/a/family/neighborhoods")
        answers["/a/family/neighborhoods"] = listed("elm" to "Elm")
        model.frontDoor.foundNeighborhood("Elm", null)
        eventually("founded") { saved.families.single().neighborhoods.isNotEmpty() }
        val chores = server.asked.count { it == "GET /a/chores" }
        // What the first question gets is still the list from before.
        answers["/a/family/neighborhoods"] = listed()
        hold.countDown()
        eventually("the old answer was handled") { server.asked.count { it == "GET /a/chores" } > chores }
        assertEquals(listOf(elm), saved.families.single().neighborhoods.map { it.hoodBaseUrl })
    }

    @Test
    fun leavingTakesTheNeighborhoodOffOnlyOnceTheBoxAgrees() {
        val a = family("Ay", "a", hood)
        val saved = Saved(listOf(a))
        answers["/a/family/roles"] = roles(a.id to "founder")
        answers["/a/family/neighborhoods"] = listed("hood" to "Maple")
        answers["/a/d/hood/neighborhood/clan"] = clan(a.id)
        answers["/a/d/hood/neighborhood/members"] = members(a.id)
        val home = home(phone(saved), a.id)
        home.openNeighborhood(hood)
        val open = home.openNeighborhood.value!!
        eventually("loaded") { open.state.value.neighborhoodMembers.isNotEmpty() }
        answers["/a/d/hood/neighborhood/withdraw"] = """{"error":"Not now"}"""
        open.hood.withdrawFromNeighborhood()
        open.settled()
        assertEquals("Not now", open.state.value.neighborhoodMembersError)
        assertEquals(listOf(hood), saved.families.single().neighborhoods.map { it.hoodBaseUrl })

        // The box takes the family off its list when the withdrawal reaches
        // it, not before: a refresh still under way from the refusal above
        // must not see the family gone ahead of time.
        answers["/a/d/hood/neighborhood/withdraw"] = "{}"
        val boxTakesIt = CountDownLatch(1)
        held["/a/d/hood/neighborhood/withdraw"] = boxTakesIt
        open.hood.withdrawFromNeighborhood()
        eventually("withdrawal reached the box") { sentTo("/a/d/hood/neighborhood/withdraw").size == 2 }
        answers["/a/family/neighborhoods"] = listed()
        boxTakesIt.countDown()
        eventually("left") { saved.families.single().neighborhoods.isEmpty() }
        assertNull(home.openNeighborhood.value)
        eventually("said so") { home.state.value.notice == "Your family withdrew from the neighborhood." }
        val told = sentTo("/a/d/hood/neighborhood/withdraw").last()
        val at = NodeClient.extractJsonLong(told, "removed_at")!!
        assertEquals("signed for this neighborhood", NeighborhoodFounding.withdrawBody(a.identity, a.id, HOOD_ID, at), told)
        // A late change from the neighborhood that left cannot reach the family or bring it back.
        open.intercom.dismissHouseAnnouncement(win.tinyweb.wire.NodeAnnouncement("", "", announcementId = "late"))
        assertTrue(saved.families.single().neighborhoods.isEmpty())
        assertTrue(saved.families.single().dismissedAnnouncementIds.isEmpty())
    }

    /** The neighborhood asks the family's box; the phone tells it nothing. */
    @Test
    fun aFamilyChangeSendsNothingToItsNeighborhoods() {
        val a = family("Ay", "a", hood, elm)
        val kid = "bb".repeat(32)
        answers["/a/family/roles"] = roles(a.id to "founder", kid to "user")
        answers["/a/family/remove"] = """{"status":"removed"}"""
        answers["/a/family/monitoring"] = """{"enabled":false}"""
        val home = home(phone(Saved(listOf(a))), a.id)
        home.people.removeFamilyMember(kid)
        eventually("removed") { server.asked.contains("POST /a/family/remove") && !home.state.value.isFamilyAdminBusy }
        assertNull(home.state.value.familyPermissionsError)
        assertTrue(server.asked.none { it.startsWith("POST /a/d/") })
    }

    @Test
    fun savedLineHoldsNeighborhoodsAndIsUnchangedWithoutThem() {
        val plain = family("Ay", "a")
        assertEquals(28, FamilyLineCodec.encode(plain).split("|").size)
        val full = plain.copy(
            neighborhoods = listOf(
                NeighborhoodMembership(hood, "Maple | Elm, \"the block\";\nnorth", mutableMapOf("__init__" to 5L, "ab" to 7L), setOf("note")),
                NeighborhoodMembership(elm),
            ),
        )
        assertEquals(full.neighborhoods, FamilyLineCodec.decode(FamilyLineCodec.encode(full)).neighborhoods)
        val line = FamilyLineCodec.encode(full)
        for (bad in listOf("$line;", "$line,", "$line;${line.substringAfterLast('|')}", line.substringBeforeLast('|') + "|?")) {
            try { FamilyLineCodec.decode(bad); throw AssertionError("accepted $bad") } catch (e: FamilyStoreOpenException) { }
        }
    }

    @Test
    fun familyNameForFoundingIsCheckedBeforeTheBoxIsAsked() {
        assertEquals(FoundingName.Saved("Ours"), FoundingName.plan(" Ours ", "Other"))
        assertEquals(FoundingName.SaveFirst("Typed"), FoundingName.plan("  ", " Typed "))
        // No name is not a refusal: an unnamed family founds as it is.
        assertEquals(FoundingName.Unnamed, FoundingName.plan(null, " "))
        assertEquals(FoundingName.Unnamed, FoundingName.plan("  ", null))
        assertTrue(FoundingName.plan(null, "a|b") is FoundingName.Refused)
    }

    // ---- Standing in a neighborhood comes from the family's own roles ----

    /** The family's neighborhood, opened, with the box's real (empty) hood roles and its member list in. */
    private fun openHoodAs(myRole: String, founder: String? = null): Pair<AppViewModel, Family> {
        val a = family("Ay", "a", hood)
        val familyFounder = founder ?: a.id
        answers["/a/family/roles"] = if (founder == null) roles(a.id to myRole) else roles(founder to "founder", a.id to myRole)
        answers["/a/d/hood/family/roles"] = """{"members":[],"residents":[]}"""
        answers["/a/d/hood/neighborhood/clan"] = clan(familyFounder)
        answers["/a/d/hood/neighborhood/members"] = members(familyFounder, "ee".repeat(32))
        answers["/a/d/hood/neighborhood/visits"] = """{"visits":[]}"""
        answers["/a/d/hood/neighborhood/visit/knock"] = """{"visit_id":"v1","visitor_member_pubkey":"aa","visitor_household_founder_pubkey":"bb","host_household_founder_pubkey":"cc","status":"pending","knocked_at":1,"knock_signature":"ss"}"""
        val home = phone(Saved(listOf(a))).current.value
        eventually("family roles") { home.state.value.familyRoles.any { it.memberHex == a.id } }
        home.openNeighborhood(hood)
        val open = home.openNeighborhood.value!!
        open.hood.loadNeighborhoodMembers()
        eventually("members") { open.state.value.neighborhoodMembers.isNotEmpty() }
        return open to a
    }

    private fun doorAskedFor(founder: String) = eventuallyTrue {
        server.targets.any { it.startsWith("GET /a/d/hood/neighborhood/visits?") && it.endsWith("host_household_founder_pubkey=$founder") }
    }

    private fun eventuallyTrue(check: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + 2_000
        while (System.currentTimeMillis() < end) { if (check()) return true; Thread.sleep(10) }
        return check()
    }

    private fun visit(id: String, status: String, mayDecide: Boolean) =
        """{"capabilities":{"can_decide":$mayDecide,"can_end":true},"visit_id":"$id","visitor_member_pubkey":"aa","visitor_household_founder_pubkey":"bb","host_household_founder_pubkey":"cc","status":"$status","knocked_at":1,"knock_signature":"ss"}"""

    @Test
    fun knocksShowToWhoeverTheBoxSaysMayAnswerThem() {
        val founder = "dd".repeat(32)
        val (open, _) = openHoodAs("user", founder)
        assertTrue("the door list is the family's, by its founder", doorAskedFor(founder))
        assertTrue(open.state.value.hostPendingVisits.isEmpty())
        answers["/a/d/hood/neighborhood/visits"] =
            """{"visits":[${visit("v1", "pending", true)},${visit("v2", "pending", false)},${visit("v3", "admitted", true)}]}"""
        open.hood.loadNeighborhoodMembers()
        eventually("knock") { open.state.value.hostPendingVisits.isNotEmpty() }
        assertEquals(listOf("v1"), open.state.value.hostPendingVisits.map { it.visitId })
    }

    @Test
    fun aParentsKnockNamesTheFamilyFounder() {
        val founder = "dd".repeat(32)
        val host = "ee".repeat(32)
        val (open, a) = openHoodAs("user", founder)
        open.hood.knockOnHouse(host)
        eventually("knock sent") { sentTo("/a/d/hood/neighborhood/visit/knock").isNotEmpty() }
        val body = sentTo("/a/d/hood/neighborhood/visit/knock").single()
        assertEquals(founder, field(body, "visitor_household_founder_pubkey"))
        assertEquals(a.id, field(body, "visitor_member_pubkey"))
        assertEquals(host, field(body, "host_household_founder_pubkey"))
    }

    /**
     * Will, Dec 25: no separate page for another family's house, and no
     * knock until visits exist. The Street lists the houses and sends
     * nothing to anyone's door; its Visit button only says visits are coming.
     */
    @Test
    fun theStreetKnocksOnNoDoor() {
        val founder = "dd".repeat(32)
        val (open, _) = openHoodAs("user", founder)
        open.hood.openStreet()
        eventually("street") { open.state.value.screen == Screen.STREET }
        Thread.sleep(200)
        assertTrue(sentTo("/a/d/hood/neighborhood/visit/knock").isEmpty())
        assertEquals("Short home visits available soon", SHORT_VISITS_SOON)
        assertFalse(Screen.entries.any { it.name == "STREET_HOUSE" })
    }

    /**
     * The neighborhood home shows the member families but exposes no
     * management; the Front Door exposes exactly the gated management
     * actions, through the same model state (iOS
     * `testHomeShowsMembersWithoutManagementFrontDoorHasIt`).
     */
    @Test
    fun homeShowsMembersWithoutManagementFrontDoorHasIt() {
        val a = family("Ay", "a", hood)
        val other = "ee".repeat(32)
        fun memberRow(founder: String, name: String, can: String) =
            """{"household_founder_pubkey":"$founder","household_name":"$name","neighborhood_founder_pubkey":"${a.id}","status":"active","admitted_at":1,"admit_signature":"aa","capabilities":$can}"""
        answers["/a/family/roles"] = roles(a.id to "founder")
        answers["/a/d/hood/family/roles"] = """{"members":[],"residents":[]}"""
        answers["/a/d/hood/neighborhood/clan"] = clan(a.id, mayInvite = true)
        answers["/a/d/hood/neighborhood/members"] =
            """{"capabilities":{"can_approve_families":true},"members":[${memberRow(a.id, "Mine", """{"can_remove":true,"can_withdraw":true}""")},${memberRow(other, "Others", """{"can_remove":true}""")}],"count":2}"""
        answers["/a/d/hood/neighborhood/visits"] = """{"visits":[]}"""
        val home = phone(Saved(listOf(a))).current.value
        eventually("family roles") { home.state.value.familyRoles.any { it.memberHex == a.id } }
        home.openNeighborhood(hood)
        val open = home.openNeighborhood.value!!
        open.hood.loadNeighborhoodMembers()
        eventually("members") { open.state.value.neighborhoodMembers.isNotEmpty() }

        val homeState = open.hood.membersViewState(NeighborhoodMembersSurface.NEIGHBORHOOD_HOME)
        assertEquals(listOf("Mine", "Others"), homeState.members.map { it.householdName })
        assertFalse(homeState.showsManagement)
        assertTrue(homeState.removableMembers.isEmpty())
        assertFalse(homeState.canInvite)
        assertFalse(homeState.canWithdraw)
        for (row in homeState.members) assertFalse(homeState.canRemove(row))

        val doorState = open.hood.membersViewState(NeighborhoodMembersSurface.MEMBERSHIP)
        assertEquals(listOf("Mine", "Others"), doorState.members.map { it.householdName })
        assertTrue(doorState.showsManagement)
        assertEquals("remove is for other families, never your own", listOf("Others"), doorState.removableMembers.map { it.householdName })
        assertTrue(doorState.canRemove(doorState.members.last()))
        assertFalse(doorState.canRemove(doorState.members.first()))
        assertTrue(doorState.canInvite)
        assertTrue(doorState.canWithdraw)
    }

    @Test
    fun withTheFamilyFounderUnknownNoKnockIsSent() {
        val a = family("Ay", "a", hood)
        answers["/a/family/roles"] = roles(a.id to "user")
        answers["/a/d/hood/family/roles"] = """{"members":[],"residents":[]}"""
        val home = phone(Saved(listOf(a))).current.value
        eventually("family roles") { home.state.value.familyRoles.any { it.memberHex == a.id } }
        home.openNeighborhood(hood)
        val open = home.openNeighborhood.value!!
        open.hood.knockOnHouse("ee".repeat(32))
        eventually("refused") { open.state.value.streetVisitError != null }
        assertEquals(FAMILY_NOT_LOADED_FOR_KNOCK, open.state.value.streetVisitError)
        assertTrue(sentTo("/a/d/hood/neighborhood/visit/knock").isEmpty())
    }

}
