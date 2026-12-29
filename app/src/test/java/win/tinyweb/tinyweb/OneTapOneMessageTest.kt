package win.tinyweb.tinyweb

import android.app.Application
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.Identity
import win.tinyweb.wire.NodeGroup
import win.tinyweb.wire.NodeUser
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch

/**
 * Dec 26: Send stayed on after a tap, so one message could go out twice.
 * Now texting works like iOS Messages: the text goes into the chat at
 * once and the box empties, "Delivered" shows beneath your newest
 * delivered message, "Not Delivered" beneath any that didn't land, and
 * tapping that tries again without making a second copy.
 */
class OneTapOneMessageTest {

    private class Saved(var families: List<Family>) : FamilyStorage {
        override fun loadAll() = families
        override fun activeIndex() = 0
        override fun enqueueSave(families: List<Family>, active: Int) { this.families = families }
        override fun clear() = Unit
    }

    /** How the box answers the next message submit. */
    private enum class Answer { OK, REFUSE, LOSE_THE_ANSWER, NEVER_ARRIVES }

    @Volatile private var hold: CountDownLatch? = null
    @Volatile private var answer = Answer.OK
    /** Messages stamped before this are older than the box's minute, as after a long wait. */
    @Volatile private var staleBefore = 0L
    /** The box can't list the chat (no connection, say). */
    @Volatile private var listingDown = false
    /**
     * What the box kept, as the real one does: a refused message is not
     * kept, and the same bytes again are a duplicate, not a second copy.
     */
    private val kept = CopyOnWriteArrayList<ByteArray>()

    private val server: LocalBox = LocalBox { path ->
        when {
            path.endsWith("/messages/submit") -> {
                hold?.await()
                // As the box does: the age check comes before the duplicate check.
                if (win.tinyweb.wire.TinyMessage.parse(lastSubmit()).header.timestamp < staleBefore) {
                    return@LocalBox """400 {"error":"Message expired (outside 60s window)"}"""
                }
                when (answer) {
                    Answer.REFUSE -> """403 {"error":"Refused for the test"}"""
                    // The box keeps it, then the answer never reaches the phone.
                    Answer.LOSE_THE_ANSWER -> { keep(lastSubmit()); throw IllegalStateException("dropped") }
                    // Lost on the way: the box never had it.
                    Answer.NEVER_ARRIVES -> throw IllegalStateException("dropped")
                    Answer.OK -> { keep(lastSubmit()); "{}" }
                }
            }
            path.endsWith("/content/submit") -> { hold?.await(); "{}" }
            path.endsWith("/share-recipients") ->
                """{"devices":[{"member_pubkey":"${partnerId.memberHex()}","device_pubkey":"${partnerId.deviceHex()}"}]}"""
            else -> null
        }
    }.also { box ->
        box.bytesAnswer = { path -> if (!listingDown && (path.endsWith("/messages/conversation") || path.endsWith("/messages/recent"))) listing() else null }
    }

    /**
     * This submit's message. A group chat also saves its keys on the box
     * (`/content/submit`) at the same time, so the last body sent may not be it.
     */
    private fun lastSubmit() = server.sentBytes.last { it.first.endsWith("/messages/submit") }.second

    @Synchronized private fun keep(bytes: ByteArray) { if (kept.none { it.contentEquals(bytes) }) kept.add(bytes) }

    /** The kept messages as the box lists them, newest first: each one as field 1. */
    private fun listing(): ByteArray {
        val out = ByteArrayOutputStream()
        for (m in kept.reversed()) {
            out.write(0x0A)
            var n = m.size
            while (n >= 0x80) { out.write((n and 0x7F) or 0x80); n = n ushr 7 }
            out.write(n)
            out.write(m)
        }
        return out.toByteArray()
    }

    @After fun stop() { hold?.countDown(); ActiveCallRegistry.clear(); server.stop() }

    private val prefs = mutableMapOf<String, SharedPreferences>()
    private val app = object : Application() {
        override fun getSharedPreferences(name: String, mode: Int) = prefs.getOrPut(name) { FamilyStateManifestTest.FakePrefs() }
        override fun getCacheDir() = File(System.getProperty("java.io.tmpdir"), "one-tap-test")
    }
    private val meId = Identity.generate("Me").copy(enrolled = true, nodeBaseUrl = "${server.url}/a")
    private val me = Family(meId, null)
    private val partnerId = Identity.generate("You")
    private val partner = NodeUser(partnerId.memberHex(), "You")
    private val someoneElse = NodeUser(Identity.generate("Other").memberHex(), "Other")
    private val group = NodeGroup("ab".repeat(16), "Family", meId.memberHex(), listOf(meId.memberHex(), partnerId.memberHex()))

    private fun model() = PhoneModel(app, Saved(listOf(me)), Dispatchers.Unconfined).current.value

    private fun eventually(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!check()) {
            assertTrue("timed out: $what", System.currentTimeMillis() < end)
            Thread.sleep(10)
        }
    }

    private fun submitsSent() = server.sentBytes.filter { it.first == "/a/messages/submit" }.map { it.second }

    /**
     * Each different copy sent, in order. The HTTP connection itself may
     * repeat a POST whose connection dropped (the same bytes), so the late
     * tests count copies, not requests.
     */
    private fun copiesSent(): List<ByteArray> =
        submitsSent().fold(mutableListOf()) { acc, b -> if (acc.none { it.contentEquals(b) }) acc.add(b); acc }

    private fun AppViewModel.shown(): List<ChatLine> =
        state.value.let { chatLinesWithOutbox(it.chatLines, it.outbox, it.chatContext) }

    private fun AppViewModel.mineShown() = shown().filter { it.mine }

    @Test
    fun twoQuickTapsGiveOneMessageThatShowsAtOnce() {
        val model = model()
        model.chats.openDirectChat(partner)
        hold = CountDownLatch(1)
        var draft = "hello"
        draft = sendFromComposer(model, draft)
        assertEquals("the box empties at the tap", "", draft)
        val first = model.mineShown().single()
        assertEquals("hello", first.text)
        assertEquals("in the chat at once, on its way", Delivery.SENDING, first.delivery)
        assertNull("no words while it goes", first.delivery!!.words)
        // A second tap right away has nothing left to send.
        draft = sendFromComposer(model, draft)
        eventually("on its way") { submitsSent().size == 1 }
        hold!!.countDown()
        eventually("delivered") { model.mineShown().singleOrNull()?.delivery == Delivery.DELIVERED }
        Thread.sleep(200)
        assertEquals("one tap, one message", 1, submitsSent().size)
        assertEquals(1, kept.size)
        // Once the box lists it, the box's line takes the phone's place.
        eventually("the box's line") { model.state.value.outbox.isEmpty() }
        val line = model.mineShown().single()
        assertFalse(line.id.startsWith("local:"))
        assertEquals("Delivered", line.delivery?.words)
        // Later, the same words again are a new message.
        hold = null
        sendFromComposer(model, "hello")
        eventually("second sent") { kept.size == 2 && model.state.value.outbox.isEmpty() }
        assertEquals(listOf(null, "Delivered"), model.mineShown().map { it.delivery?.words })
    }

    @Test
    fun aRefusedSendSaysNotDeliveredStaysAfterLeavingAndTryingAgainGivesOne() {
        val model = model()
        model.chats.openDirectChat(partner)
        answer = Answer.REFUSE
        sendFromComposer(model, "hello")
        eventually("refused") { model.mineShown().singleOrNull()?.delivery == Delivery.NOT_DELIVERED }
        assertEquals("hello", model.mineShown().single().text)
        assertEquals("Not Delivered", Delivery.NOT_DELIVERED.words)
        assertNull("beneath the message, not in the banner", model.state.value.error)
        // Leave the chat, look at another, come back: it is still there.
        model.goBack()
        model.chats.openDirectChat(someoneElse)
        assertTrue(model.mineShown().isEmpty())
        model.chats.openDirectChat(partner)
        eventually("still not delivered") { model.mineShown().singleOrNull()?.delivery == Delivery.NOT_DELIVERED }
        answer = Answer.OK
        model.chats.retrySend(model.mineShown().single().localId!!)
        eventually("delivered") { model.state.value.outbox.isEmpty() && model.mineShown().size == 1 }
        assertEquals("Delivered", model.mineShown().single().delivery?.words)
        assertEquals("the box has it once", 1, kept.size)
    }

    @Test
    fun whenTheAnswerIsLostTryingAgainSendsTheSameBytesSoThereIsStillOne() {
        val model = model()
        model.chats.openDirectChat(partner)
        answer = Answer.LOSE_THE_ANSWER
        sendFromComposer(model, "hello")
        eventually("not known to have landed") { model.mineShown().singleOrNull()?.delivery == Delivery.NOT_DELIVERED }
        answer = Answer.OK
        model.chats.retrySend(model.mineShown().single().localId!!)
        eventually("delivered") { model.state.value.outbox.isEmpty() }
        val sent = submitsSent()
        assertTrue(sent.size >= 2)
        sent.forEach { assertArrayEquals("every try is the same message", sent.first(), it) }
        assertEquals("one message on the box", 1, kept.size)
        assertEquals(1, model.mineShown().size)
    }

    @Test
    fun tappingNotDeliveredTwiceQuicklyTriesOnce() {
        val model = model()
        model.chats.openDirectChat(partner)
        answer = Answer.REFUSE
        sendFromComposer(model, "hello")
        eventually("refused") { model.mineShown().singleOrNull()?.delivery == Delivery.NOT_DELIVERED }
        answer = Answer.OK
        hold = CountDownLatch(1)
        val localId = model.mineShown().single().localId!!
        model.chats.retrySend(localId)
        model.chats.retrySend(localId)
        eventually("on its way") { submitsSent().size == 2 }
        hold!!.countDown()
        eventually("delivered") { model.state.value.outbox.isEmpty() }
        Thread.sleep(200)
        assertEquals("the first try and one retry", 2, submitsSent().size)
        assertEquals(1, kept.size)
    }

    @Test
    fun groupChatsWorkTheSameWay() {
        val model = model()
        model.chats.openGroupChat(group)
        answer = Answer.LOSE_THE_ANSWER
        sendFromComposer(model, "hello all")
        eventually("not delivered") { model.mineShown().singleOrNull()?.delivery == Delivery.NOT_DELIVERED }
        assertEquals("hello all", model.mineShown().single().text)
        answer = Answer.OK
        model.chats.retrySend(model.mineShown().single().localId!!)
        eventually("delivered") { model.state.value.outbox.isEmpty() && model.mineShown().size == 1 }
        val sent = submitsSent()
        sent.forEach { assertArrayEquals(sent.first(), it) }
        assertEquals(1, kept.size)
        assertEquals("Delivered", model.mineShown().single().delivery?.words)
        assertEquals("hello all", model.mineShown().single().text)
    }

    /** Over a minute passes: everything stamped so far is too old for the box. */
    private fun aMinuteLater() {
        staleBefore = System.currentTimeMillis() / 1000 + 1
        while (System.currentTimeMillis() / 1000 < staleBefore) Thread.sleep(20)
    }

    private fun lostAnswerThenLateRetryGivesOne(open: (AppViewModel) -> Unit, words: String) {
        val model = model()
        open(model)
        answer = Answer.LOSE_THE_ANSWER
        sendFromComposer(model, words)
        eventually("not known to have landed") { model.mineShown().singleOrNull()?.delivery == Delivery.NOT_DELIVERED }
        assertEquals(1, kept.size)
        aMinuteLater()
        answer = Answer.OK
        model.chats.retrySend(model.mineShown().single().localId!!)
        eventually("delivered") { model.state.value.outbox.isEmpty() && model.mineShown().size == 1 }
        assertEquals("only the first copy: the late retry sent the same bytes, refused as too old", 1, copiesSent().size)
        assertTrue("it did try them again", submitsSent().size >= 2)
        assertEquals("the family sees it once", 1, kept.size)
        assertEquals("Delivered", model.mineShown().single().delivery?.words)
        assertEquals(words, model.mineShown().single().text)
    }

    @Test
    fun aLostAnswerAndARetryOverAMinuteLaterGiveOneMessage() =
        lostAnswerThenLateRetryGivesOne({ it.chats.openDirectChat(partner) }, "hello")

    @Test
    fun aLostAnswerAndARetryOverAMinuteLaterGiveOneMessageInAGroup() =
        lostAnswerThenLateRetryGivesOne({ it.chats.openGroupChat(group) }, "hello all")

    private fun neverArrivedStillGoesOutLate(open: (AppViewModel) -> Unit, words: String) {
        val model = model()
        open(model)
        answer = Answer.NEVER_ARRIVES
        sendFromComposer(model, words)
        eventually("not delivered") { model.mineShown().singleOrNull()?.delivery == Delivery.NOT_DELIVERED }
        assertEquals(0, kept.size)
        aMinuteLater()
        answer = Answer.OK
        model.chats.retrySend(model.mineShown().single().localId!!)
        eventually("delivered") { model.state.value.outbox.isEmpty() && model.mineShown().size == 1 }
        val copies = copiesSent()
        assertEquals("the lost copy (tried again, refused as too old), then a new one", 2, copies.size)
        assertEquals(1, kept.size)
        assertArrayEquals(copies[1], kept.single())
        assertEquals("Delivered", model.mineShown().single().delivery?.words)
        assertEquals(words, model.mineShown().single().text)
    }

    @Test
    fun aMessageThatNeverArrivedStillGoesOutOnALateRetry() =
        neverArrivedStillGoesOutLate({ it.chats.openDirectChat(partner) }, "hello")

    @Test
    fun aMessageThatNeverArrivedStillGoesOutOnALateRetryInAGroup() =
        neverArrivedStillGoesOutLate({ it.chats.openGroupChat(group) }, "hello all")

    @Test
    fun whenTheAppCantLookItStaysNotDeliveredRatherThanRiskASecondCopy() {
        for (open in listOf<(AppViewModel) -> Unit>({ it.chats.openDirectChat(partner) }, { it.chats.openGroupChat(group) })) {
            kept.clear(); server.sentBytes.clear(); staleBefore = 0; listingDown = false
            val model = model()
            open(model)
            answer = Answer.LOSE_THE_ANSWER
            sendFromComposer(model, "hello")
            eventually("not known to have landed") { model.mineShown().singleOrNull()?.delivery == Delivery.NOT_DELIVERED }
            aMinuteLater()
            answer = Answer.OK
            listingDown = true
            val localId = model.state.value.outbox.single().localId
            val before = submitsSent().size
            model.chats.retrySend(localId)
            eventually("tried") { submitsSent().size > before && model.state.value.outbox.single().status == OutgoingStatus.FAILED }
            Thread.sleep(200)
            assertEquals("no new copy went out", 1, copiesSent().size)
            assertEquals(1, kept.size)
            assertEquals(Delivery.NOT_DELIVERED, model.mineShown().last().delivery)
            // Once the box can be asked again, the next tap finds the first copy.
            listingDown = false
            model.chats.retrySend(localId)
            eventually("delivered") { model.state.value.outbox.isEmpty() }
            assertEquals(1, copiesSent().size)
            assertEquals(1, kept.size)
        }
    }

    @Test
    fun deliveredOnlyBeneathTheNewestAndNotDeliveredBeneathEachFailure() {
        fun line(id: String, mine: Boolean, ts: Long) = ChatLine(id = id, text = id, mine = mine, senderName = if (mine) "You" else "Bea", timestamp = ts)
        fun out(n: String, status: OutgoingStatus, ts: Long, itemId: String? = null, context: String = "c") =
            OutgoingText(localId = n, context = context, text = n, createdAt = ts, status = status, itemId = itemId)
        val lines = listOf(line("a", true, 1), line("b", false, 2), line("c", true, 3), line("d", false, 4))
        val outbox = listOf(
            out("failed1", OutgoingStatus.FAILED, 5),
            out("sent", OutgoingStatus.SENT, 6, itemId = "x"),
            out("failed2", OutgoingStatus.FAILED, 7),
            out("going", OutgoingStatus.SENDING, 8),
            out("elsewhere", OutgoingStatus.FAILED, 9, context = "other chat"),
            out("listed", OutgoingStatus.SENT, 2, itemId = "c"),
        )
        val shown = chatLinesWithOutbox(lines, outbox, "c")
        assertEquals(listOf("a", "b", "c", "d", "local:failed1", "local:sent", "local:failed2", "local:going"), shown.map { it.id })
        assertEquals(
            listOf(null, null, null, null, "Not Delivered", "Delivered", "Not Delivered", null),
            shown.map { it.delivery?.words },
        )
        // With nothing of yours waiting, the newest of yours the box lists says it.
        assertEquals(listOf(null, null, "Delivered", null), chatLinesWithOutbox(lines, emptyList(), "c").map { it.delivery?.words })
        assertEquals(listOf(null), chatLinesWithOutbox(listOf(line("b", false, 2)), emptyList(), "c").map { it.delivery?.words })
    }

    @Test
    fun gameChatTooSendsOneLinePerTap() {
        val model = model()
        hold = CountDownLatch(1)
        val game = "cd".repeat(16)
        model.games.sendGameChat(game, "gg")
        eventually("first on its way") { server.asked.count { it == "POST /a/content/submit" } == 1 }
        model.games.sendGameChat(game, "gg")
        assertTrue(model.state.value.isSendingGameChat)
        hold!!.countDown()
        eventually("sent") { !model.state.value.isSendingGameChat }
        Thread.sleep(200)
        assertEquals(1, server.asked.count { it == "POST /a/content/submit" })
    }

    @Test
    fun theChatShowsTheWaitingTextsAndTheirWords() {
        val chat = File("src/main/java/win/tinyweb/tinyweb/ChatScreen.kt").readText()
        assertTrue(chat.contains("chatLinesWithOutbox(s.chatLines, s.outbox, s.chatContext)"))
        assertTrue(chat.contains("draft = sendFromComposer(vm, draft)"))
        assertTrue(chat.contains("vm.chats.retrySend("))
        val game = File("src/main/java/win/tinyweb/tinyweb/GameMatchScreen.kt").readText()
        assertTrue(game.contains("enabled = !s.isSendingGameChat && chatText.isNotBlank()"))
        val tv = File("src/main/java/win/tinyweb/tinyweb/TvPlayerScreen.kt").readText()
        assertTrue(tv.contains("enabled = !s.couchChatSending && chatText.isNotBlank()"))
    }
}
