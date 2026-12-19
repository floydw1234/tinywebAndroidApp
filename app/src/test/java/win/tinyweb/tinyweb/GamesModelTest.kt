package win.tinyweb.tinyweb

import android.app.Application
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.ConnectFour
import win.tinyweb.wire.CrazyEights
import win.tinyweb.wire.Envelope
import win.tinyweb.wire.GameChat
import win.tinyweb.wire.GameRecord
import win.tinyweb.wire.Hex
import win.tinyweb.wire.Identity
import win.tinyweb.wire.NodeUser
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** What the games on this phone send to the box and show, whichever class holds the code. */
class GamesModelTest {

    private class Saved(val families: List<Family>) : FamilyStorage {
        override fun loadAll() = families
        override fun activeIndex() = 0
        override fun enqueueSave(families: List<Family>, active: Int) = Unit
        override fun clear() = Unit
    }

    private val answers = ConcurrentHashMap(mapOf(
        "/a/games" to """{"records":[]}""", "/a/game-chat" to """{"lines":[]}""", "/a/content/submit" to "{}",
    ))
    private val server = LocalBox { answers[it] }
    @After fun stop() = server.stop()

    private val prefs = mutableMapOf<String, SharedPreferences>()
    private val app = object : Application() {
        override fun getSharedPreferences(name: String, mode: Int) = prefs.getOrPut(name) { FamilyStateManifestTest.FakePrefs() }
        override fun getCacheDir() = File(System.getProperty("java.io.tmpdir"), "games-model-test")
    }
    private val me = Family(Identity.generate("Ay").copy(enrolled = true, nodeBaseUrl = "${server.url}/a"), null)
    private val other = "bb".repeat(32)
    private val bea = NodeUser(other, "Bea")
    private val table = "cc".repeat(16)

    private fun model() = PhoneModel(app, Saved(listOf(me)), Dispatchers.Unconfined).current.value

    private fun eventually(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!check()) {
            assertTrue("timed out: $what", System.currentTimeMillis() < end)
            Thread.sleep(10)
        }
    }

    private fun payloads() = server.sentBytes.filter { it.first == "/a/content/submit" }.map { Envelope.parse(it.second).payloadCiphertext }
    private fun posted() = payloads().map(GameRecord::parse)

    private fun row(seq: Int, kind: String, actor: String, gameKind: String = "", payload: ByteArray = ByteArray(0)) =
        """{"game_id":"$table","seq":$seq,"kind":"$kind","game_kind":"$gameKind","actor_member_pubkey":"$actor",""" +
            """"actor_device_pubkey":"dd","players":${if (seq == 0) """["${me.id}","$other"]""" else "[]"},""" +
            """"payload":"${Hex.encode(payload)}","created_at":${100 + seq}}"""

    /** A Connect Four game where [first] goes first and stacks four in a column. */
    private fun wonBy(first: String): String {
        val second = if (first == me.id) other else me.id
        val setout = """{"game_id":"$table","seq":0,"kind":"setout","game_kind":"connectfour","actor_member_pubkey":"$first",""" +
            """"actor_device_pubkey":"dd","players":["$first","$second"],"payload":"","created_at":100}"""
        val moves = listOf(0, 1, 0, 1, 0, 1, 0).mapIndexed { i, column ->
            row(i + 1, "move", if (i % 2 == 0) first else second, payload = ConnectFour.encodeMove(column))
        }
        return """{"records":[${(listOf(setout) + moves).joinToString(",")}]}"""
    }

    @Test
    fun settingOutAGamePostsItAndSitsDown() {
        val model = model()
        model.games.setOutChess(bea)
        eventually("sat down") { model.state.value.screen == Screen.GAME_MATCH && !model.state.value.busy }
        val record = posted().single()
        assertEquals(listOf("setout", "chess", 0L), listOf(record.kind, record.gameKind, record.seq))
        assertEquals(listOf(me.id, other), record.players.map(Hex::encode))
        assertEquals(Hex.encode(record.gameId), model.state.value.openGameIdHex)
        assertNull(model.state.value.gameError)
    }

    @Test
    fun groupGamesSeatMeFirstThenThePicks() {
        val model = model()
        val cy = NodeUser("ee".repeat(32), "Cy")
        val outs = listOf<Pair<String, () -> Unit>>(
            "telephone" to { model.games.setOutTelephone(listOf(bea, cy)) },
            "trivia" to { model.games.setOutTrivia(listOf(bea, cy)) },
            "yahtzee" to { model.games.setOutYahtzee(listOf(bea, cy)) },
            "pictionary" to { model.games.setOutPromptGame("pictionary", listOf(bea, cy)) },
            "tournament" to { model.games.setOutTournament("chess", listOf(bea, cy)) },
        )
        outs.forEachIndexed { i, (kind, setOut) ->
            setOut()
            eventually(kind) { posted().size == i + 1 && !model.state.value.busy }
            val record = posted().last()
            assertEquals(kind, record.gameKind)
            assertEquals(listOf(me.id, other, cy.pubkeyHex), record.players.map(Hex::encode))
            assertEquals(if (kind == "tournament") "chess" else "", String(record.payload))
            assertEquals(Hex.encode(record.gameId), model.state.value.openGameIdHex)
        }
    }

    @Test
    fun aLiveGameWithTheSamePersonIsOpenedInsteadOfASecondOne() {
        answers["/a/games"] = """{"records":[${row(0, "setout", me.id, "chess")}]}"""
        val model = model()
        model.games.setOutChess(bea)
        eventually("opened") { model.state.value.openGameIdHex == table && !model.state.value.busy }
        assertEquals(Screen.GAME_MATCH, model.state.value.screen)
        assertTrue(posted().isEmpty())
    }

    @Test
    fun aFailedSetOutNamesTheGameAndStaysInTheRoom() {
        answers.remove("/a/content/submit")
        val model = model()
        model.games.setOutCheckers(bea)
        eventually("said so") { model.state.value.gameError != null && !model.state.value.busy }
        assertTrue(model.state.value.gameError!!.startsWith("Checkers didn't set out — "))
        assertNull(model.state.value.error)
        assertEquals("", model.state.value.openGameIdHex)
    }

    @Test
    fun theWinnersPhoneClosesTheGame() {
        answers["/a/games"] = wonBy(me.id)
        val model = model()
        model.games.openGame(table.uppercase())
        eventually("finish posted") { posted().isNotEmpty() }
        val finish = posted().first()
        assertEquals("finish" to 8L, finish.kind to finish.seq)
        assertEquals(me.id, Hex.encode(finish.payload))
    }

    @Test
    fun theLosersPhoneLeavesClosingToTheWinner() {
        answers["/a/games"] = wonBy(other)
        val model = model()
        model.games.openGame(table)
        eventually("shown") { model.state.value.games.singleOrNull()?.decidedWinnerHex == other }
        eventually("chat asked after") { server.targets.any { it == "GET /a/game-chat?game=$table&since=0" } }
        Thread.sleep(200)
        assertTrue(posted().isEmpty())
    }

    @Test
    fun aMoveFollowsTheLastRecord() {
        answers["/a/games"] = """{"records":[${row(0, "setout", me.id, "connectfour")}]}"""
        val model = model()
        model.games.openGame(table)
        eventually("shown") { model.state.value.games.isNotEmpty() }
        model.games.makeConnectFourMove(model.state.value.games.single(), 3)
        eventually("moved") { posted().isNotEmpty() }
        val move = posted().single()
        assertEquals("move" to 1L, move.kind to move.seq)
        assertArrayEquals(ConnectFour.encodeMove(3), move.payload)
    }

    @Test
    fun chatIsTrimmedAndClearedOnlyOnceSent() {
        val model = model()
        var cleared = false
        model.games.sendGameChat(table, "  nice move ") { cleared = true }
        eventually("sent") { cleared && !model.state.value.busy }
        assertEquals("nice move", GameChat.parse(payloads().single()).text)
        model.games.sendGameChat(table, "   ")
        eventually("done") { !model.state.value.busy }
        assertEquals(1, payloads().size)
    }

    @Test
    fun theCrazyEightsSaltStaysOnThisPhoneAndIsShownOnceBothAreIn() {
        val setout = row(0, "setout", me.id, "crazyeights")
        answers["/a/games"] = """{"records":[$setout]}"""
        val model = model()
        model.games.openGame(table)
        eventually("shown") { model.state.value.games.isNotEmpty() }
        assertNull(model.games.crazySalt(table))
        model.games.commitCrazyEights(model.state.value.games.single())
        eventually("committed") { posted().isNotEmpty() }
        val salt = checkNotNull(model.games.crazySalt(table))
        val mine = CrazyEights.saltCommitment(Hex.decode(table), Hex.decode(me.id), salt)
        assertArrayEquals(CrazyEights.encodeCommit(mine), posted().single().payload)

        val theirs = CrazyEights.saltCommitment(Hex.decode(table), Hex.decode(other), ByteArray(32) { 7 })
        answers["/a/games"] = """{"records":[$setout,${row(1, "move", me.id, payload = CrazyEights.encodeCommit(mine))},""" +
            """${row(2, "move", other, payload = CrazyEights.encodeCommit(theirs))}]}"""
        model.games.refresh()
        eventually("revealed") { posted().size > 1 }
        assertArrayEquals(CrazyEights.encodeReveal(salt), posted()[1].payload)
    }

    /** The room asks again every three seconds, and stops when the person leaves it. */
    @Test
    fun theRoomKeepsAskingOnlyWhileItIsOpen() {
        fun asked() = server.asked.count { it == "GET /a/games" }
        val model = model()
        model.games.openRoom()
        eventually("first") { asked() > 0 }
        val opened = asked()
        eventually("again") { asked() > opened }
        model.goHouse()
        Thread.sleep(1_000)
        val left = asked()
        Thread.sleep(3_500)
        assertEquals(left, asked())
    }
}
