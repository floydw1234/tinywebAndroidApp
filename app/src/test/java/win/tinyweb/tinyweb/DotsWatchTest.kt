package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.Hex
import win.tinyweb.wire.MessageHeader
import win.tinyweb.wire.TinyMessage

/**
 * Dots show up when things arrive (Will, Dec 26, 2026): the counts behind
 * each chat dot, the light check that notices new things on every family
 * box, and the wiring that runs it while the app is open.
 */
class DotsWatchTest {

    private val me = ByteArray(32) { 1 }
    private val kim = ByteArray(32) { 2 }
    private val sam = ByteArray(32) { 3 }
    private val chat = ByteArray(16) { 9 }
    private val other = ByteArray(16) { 8 }

    private fun direct(from: ByteArray, at: Long) = TinyMessage(
        header = MessageHeader(timestamp = at, senderPubkey = from, recipientsPubkey = listOf(me)),
        payloadNonce = ByteArray(0), ephemeralPubkey = ByteArray(0), payloadCiphertext = ByteArray(0),
        keywraps = emptyList(), signature = ByteArray(0),
    )

    private fun inGroup(group: ByteArray, from: ByteArray, at: Long) = TinyMessage(
        header = MessageHeader(timestamp = at, senderPubkey = from, groupId = group),
        payloadNonce = ByteArray(0), ephemeralPubkey = ByteArray(0), payloadCiphertext = ByteArray(0),
        keywraps = emptyList(), signature = ByteArray(0), sessionId = ByteArray(16) { 5 }, messageIndex = 1,
    )

    // ---- Chat counts ----

    @Test
    fun aOneToOneChatCountsNewMessagesEvenWhenTheBoxSaysNoneAreUnread() {
        // The box's conversation list always says 0 unread; a chat with a
        // row must still show the messages that came since it was opened.
        val recent = listOf(direct(kim, 100), direct(kim, 205), direct(kim, 210), direct(sam, 220), direct(me, 230))
        assertEquals(2, DotCounts.direct(recent, Hex.encode(kim), since = 200, routeUnread = 0))
        assertEquals(1, DotCounts.direct(recent, Hex.encode(sam), since = 200, routeUnread = 0))
        // Group messages never count toward a one-to-one chat.
        assertEquals(0, DotCounts.direct(listOf(inGroup(chat, kim, 300)), Hex.encode(kim), since = 200))
        // A box that does send a real number is not overruled downward.
        assertEquals(5, DotCounts.direct(recent, Hex.encode(kim), since = 200, routeUnread = 5))
    }

    @Test
    fun whatWasSeenInAChatDoesNotComeBackAsNew() {
        val recent = listOf(direct(kim, 100), direct(kim, 150))
        // Opened at 150: both seen.
        assertEquals(0, DotCounts.direct(recent, Hex.encode(kim), since = 150))
        assertEquals(0, DotCounts.group(listOf(inGroup(chat, kim, 150)), Hex.encode(chat), me, since = 150))
    }

    @Test
    fun aGroupChatCountsOthersMessagesInThatGroupOnly() {
        val recent = listOf(
            inGroup(chat, kim, 201), inGroup(chat, sam, 202), inGroup(chat, me, 203),
            inGroup(other, kim, 204), inGroup(chat, kim, 50), direct(kim, 205),
        )
        assertEquals(2, DotCounts.group(recent, Hex.encode(chat), me, since = 200))
        assertEquals(1, DotCounts.group(recent, Hex.encode(other).uppercase(), me, since = 200))
    }

    // ---- One check at a time ----

    @Test
    fun checksNeverOverlapAndOneMoreIsKeptWhileOneRuns() {
        val gate = SingleFlight()
        assertTrue(gate.tryStart())
        assertFalse(gate.tryStart())
        assertFalse(gate.tryStart())
        assertTrue(gate.isRunning())
        // The two asked for meanwhile become exactly one more run.
        assertTrue(gate.runAgain())
        assertFalse(gate.runAgain())
        assertFalse(gate.isRunning())
        assertTrue(gate.tryStart())
        gate.finish()
        assertFalse(gate.isRunning())
        assertTrue(gate.tryStart())
    }

    // ---- The family dot ----

    private class MemMarks : DotsWatch.Marks {
        val marks = mutableMapOf<String, Long>()
        val news = mutableMapOf<String, Boolean>()
        override fun mark(familyId: String) = marks[familyId]
        override fun setMark(familyId: String, latest: Long) { marks[familyId] = latest }
        override fun hasNew(familyId: String) = news[familyId] ?: false
        override fun setHasNew(familyId: String, value: Boolean) { news[familyId] = value }
    }

    @Test
    fun theFirstAnswerOnlyLearnsWhereTheListIs() {
        val w = DotsWatch(MemMarks())
        assertEquals(null, w.after("a"))
        assertEquals(DotsWatch.Outcome.NOTHING, w.answered("a", newNotices = 7, latest = 40, onScreen = false))
        assertEquals(40L, w.after("a"))
        assertTrue(w.withNew(listOf("a")).isEmpty())
    }

    @Test
    fun somethingNewInAnotherFamilyLightsItsDotUntilItIsOpened() {
        val marks = MemMarks()
        val w = DotsWatch(marks)
        w.answered("a", 0, 10, onScreen = false)
        w.answered("b", 0, 10, onScreen = true)
        assertEquals(DotsWatch.Outcome.NOTHING, w.answered("a", 0, 12, onScreen = false))
        assertEquals(DotsWatch.Outcome.FAMILY_DOT, w.answered("a", 1, 13, onScreen = false))
        assertEquals(setOf("a"), w.withNew(listOf("a", "b")))
        // The family on screen reloads instead of getting a dot.
        assertEquals(DotsWatch.Outcome.RELOAD_ON_SCREEN, w.answered("b", 2, 15, onScreen = true))
        assertEquals(setOf("a"), w.withNew(listOf("a", "b")))
        // Opening it clears the dot, and the same notices do not light it again.
        w.opened("a")
        assertTrue(w.withNew(listOf("a", "b")).isEmpty())
        assertEquals(13L, w.after("a"))
        assertEquals(DotsWatch.Outcome.NOTHING, w.answered("a", 0, 15, onScreen = false))
        assertTrue(w.withNew(listOf("a")).isEmpty())
        // The marks are what a restart reads back: nothing seen comes back.
        val again = DotsWatch(marks)
        assertEquals(15L, again.after("a"))
        assertTrue(again.withNew(listOf("a", "b")).isEmpty())
    }

    @Test
    fun aBoxWhoseListStartedOverIsNotShownAsNew() {
        val w = DotsWatch(MemMarks())
        w.answered("a", 0, 500, onScreen = false)
        assertEquals(DotsWatch.Outcome.NOTHING, w.answered("a", 3, 4, onScreen = false))
        assertEquals(4L, w.after("a"))
        assertTrue(w.withNew(listOf("a")).isEmpty())
        assertEquals(DotsWatch.Outcome.FAMILY_DOT, w.answered("a", 1, 5, onScreen = false))
    }

    @Test
    fun forgettingAFamilyErasesItsDotsMarks() {
        val keys = setOf(FamilyStateManifest.dotsMarkKey("ABC"), FamilyStateManifest.dotsNewKey("ABC"))
        assertEquals(setOf("dots.mark.v1.abc", "dots.new.v1.abc"), keys)
        val manifest = src("FamilyStateManifest.kt")
        val erase = manifest.substringAfter("fun eraseFamilyDurableState").substringBefore("\n    fun ")
        assertTrue(erase.contains("dotsMarkKey("))
        assertTrue(erase.contains("dotsNewKey("))
        assertTrue(manifest.substringAfter("fun clearAllDurableState").contains("DOTS_PREFS"))
    }

    // ---- Wiring ----

    @Test
    fun theCheckRunsOnlyWhileTheAppIsInFront() {
        val main = src("MainActivity.kt")
        val block = main.substringAfter("repeatOnLifecycle(Lifecycle.State.STARTED)")
        assertTrue(block.contains("phone.appInFront()"))
        assertTrue(block.substringAfter("finally").substringBefore("}").contains("phone.appInBack()"))
        val phone = src("PhoneModel.kt")
        val front = phone.substringAfter("fun appInFront()").substringBefore("fun appInBack()")
        assertTrue(front.contains("refreshDots("))
        assertTrue(front.contains("checkForNew()"))
        assertTrue(front.contains("delay(DOTS_CHECK_EVERY_MS)"))
        assertTrue(phone.substringAfter("fun appInBack()").substringBefore("\n").contains("dotsTicker?.cancel()"))
        val check = phone.substringAfter("fun checkForNew()").substringBefore("private fun publishFamiliesWithNew")
        assertTrue(check.contains("checkGate.tryStart()"))
        assertTrue(check.contains("withContext(Dispatchers.IO)"))
        assertTrue(check.contains("checkPhotosQuietly()"))
    }

    @Test
    fun aNoticePushReloadsTheDots() {
        val service = src("TinyWebMessagingService.kt")
        assertTrue(service.contains("PhoneModel.runningOrNull()?.pushArrived()"))
        val push = src("PhoneModel.kt").substringAfter("fun pushArrived()").substringBefore("fun checkForNew()")
        assertTrue(push.contains("refreshDots("))
        assertTrue(push.contains("checkForNew()"))
    }

    @Test
    fun leavingAChatOrRoomMarksWhatWasOnScreenSeen() {
        val vm = src("AppViewModel.kt")
        for (f in listOf("fun leaveScreen()", "fun goHouse()", "fun openLivingRoom()")) {
            val body = vm.substringAfter(f).substringBefore("\n    fun ")
            assertTrue("$f marks what was on screen seen", body.contains("markOnScreenSeen()"))
        }
        val refresh = vm.substringAfter("fun refreshDots(").substringBefore("private fun markOnScreenSeen")
        assertTrue(refresh.contains("dotsGate.tryStart()"))
        assertTrue(refresh.contains("withContext(Dispatchers.IO)"))
        assertTrue(refresh.contains("loadHouseInternal()"))
        assertTrue(refresh.contains("refreshPhotoPostsNow()"))
        assertTrue(refresh.contains("markOnScreenSeen()"))
    }

    @Test
    fun everyChatDotIsCountedFromTheMessages() {
        val vm = src("AppViewModel.kt")
        val badges = vm.substringAfter("HouseStep(\"Badges\"").substringBefore("HouseStep(\"Chores\"")
        assertTrue(badges.contains("DotCounts.direct("))
        assertTrue(badges.contains("DotCounts.group("))
        assertFalse(badges.contains("computed[partnerKey] = fromRoute.unreadCount"))
        val living = src("LivingRoomScreen.kt")
        assertFalse(living.contains("conv.unreadCount"))
        assertTrue(living.contains("s.badges[partnerHex.lowercase()]"))
        assertTrue(living.substringAfter("Other groups").contains("s.badges[g.groupIdHex.lowercase()]"))
    }

    @Test
    fun theFamilyListShowsADotOnAFamilyWithSomethingNew() {
        val settings = src("SettingsScreen.kt")
        assertTrue(settings.contains("vm.familiesWithNew.collectAsState()"))
        assertTrue(settings.contains("NeedsYou.NEW_IN_FAMILY.takeIf { f.id in familiesWithNew }"))
    }

    private fun src(name: String): String {
        val file = listOf("src/main/java/win/tinyweb/tinyweb/$name", "app/src/main/java/win/tinyweb/tinyweb/$name")
            .map { java.io.File(it) }.firstOrNull { it.isFile }
            ?: error("source not found from ${java.io.File("").absolutePath}")
        return file.readText()
    }
}
