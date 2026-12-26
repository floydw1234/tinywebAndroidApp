package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.BattleshipShot
import win.tinyweb.wire.BattleshipState
import win.tinyweb.wire.Capabilities
import win.tinyweb.wire.Capability
import win.tinyweb.wire.Chess
import win.tinyweb.wire.ChessState
import win.tinyweb.wire.CrazyEightsState
import win.tinyweb.wire.EventRsvps
import win.tinyweb.wire.FoldedGame
import win.tinyweb.wire.FrontDoorInbox
import win.tinyweb.wire.FrontDoorInvite
import win.tinyweb.wire.Identity
import win.tinyweb.wire.NodeChore
import win.tinyweb.wire.NodeClient
import win.tinyweb.wire.NodeEventRsvp
import win.tinyweb.wire.PendingInfo
import win.tinyweb.wire.PromptGameState
import win.tinyweb.wire.Telephone
import win.tinyweb.wire.TelephoneState
import win.tinyweb.wire.Trivia
import win.tinyweb.wire.TriviaState
import win.tinyweb.wire.YahtzeeState

/**
 * The dots that guide people to what needs them: each one lights while
 * the thing needs this person and goes out once it is done, the room's
 * dot always agreeing with the dots inside it.
 */
class AttentionTest {

    private val me = Identity.generate("Me")
    private val meHex = me.memberHex()
    private val other = "b".repeat(64)
    private val third = "c".repeat(64)
    private val now = 1_800_000_000_000L
    private val nowSeconds = now / 1000

    private fun state(change: UiState.() -> UiState = { this }): UiState =
        UiState(families = listOf(Family(me, null))).change()

    private fun attention(s: UiState) = Attention.of(s, now)

    private fun game(
        kind: String,
        players: List<String> = listOf(meHex, other),
        seatToMove: Int = 0,
        id: String = "a1",
        finished: Boolean = false,
        decidedWinnerHex: String? = null,
        gap: Boolean = false,
        createdAt: Long = 0,
        chess: ChessState? = null,
        battleship: BattleshipState? = null,
        crazyEights: CrazyEightsState? = null,
        telephone: TelephoneState? = null,
        trivia: TriviaState? = null,
        promptGame: PromptGameState? = null,
        yahtzee: YahtzeeState? = null,
        tournamentKind: String? = null,
    ) = FoldedGame(
        gameIdHex = id, gameKind = kind, players = players, lastSeq = 0, board = null,
        seatToMove = seatToMove, finished = finished, winnerHex = null, decidedWinnerHex = decidedWinnerHex, gap = gap,
        chess = chess, battleship = battleship, crazyEights = crazyEights, telephone = telephone, trivia = trivia,
        promptGame = promptGame, yahtzee = yahtzee, createdAt = createdAt, tournamentKind = tournamentKind,
    )

    // Game Room

    @Test
    fun aTurnGameDotsTheRoomAndTheGameUntilTheMoveIsMade() {
        val mine = game("checkers", seatToMove = 0)
        val on = attention(state { copy(games = listOf(mine)) })
        assertTrue(on.gameRoom)
        assertTrue(on.isYourTurn(mine))
        val moved = mine.copy(seatToMove = 1)
        val off = attention(state { copy(games = listOf(moved)) })
        assertFalse(off.gameRoom)
        assertFalse(off.isYourTurn(moved))
    }

    @Test
    fun chessFollowsTheBoardsSideToMove() {
        val start = ChessState.initial()
        val mine = game("chess", chess = start)
        assertTrue(attention(state { copy(games = listOf(mine)) }).gameRoom)
        val after = Chess.apply(start, Chess.legalMoves(start).first())
        assertFalse(attention(state { copy(games = listOf(mine.copy(chess = after, seatToMove = after.seatToMove))) }).gameRoom)
    }

    @Test
    fun finishedDecidedGappedAndWatchedGamesNeverWaitOnMe() {
        val finished = game("checkers", finished = true)
        val decided = game("checkers", decidedWinnerHex = other)
        val gapped = game("checkers", gap = true)
        val watched = game("checkers", players = listOf(other, third))
        val a = attention(state { copy(games = listOf(finished, decided, gapped, watched)) })
        assertFalse(a.gameRoom)
    }

    @Test
    fun battleshipWaitsOnMeToSetMyFleetAndToShootButNotToAnswer() {
        val empty = BattleshipState(listOf(null, null), listOf(emptyList(), emptyList()), listOf(null, null))
        val placing = game("battleship", battleship = empty)
        assertTrue(attention(state { copy(games = listOf(placing)) }).gameRoom)
        val committed = empty.copy(commits = listOf("aa", null))
        assertFalse(attention(state { copy(games = listOf(placing.copy(battleship = committed))) }).gameRoom)
        val bothIn = empty.copy(commits = listOf("aa", "bb"))
        assertTrue("seat 0 shoots first", attention(state { copy(games = listOf(placing.copy(battleship = bothIn))) }).gameRoom)
        val fired = bothIn.copy(shotsBy = listOf(listOf(BattleshipShot(12)), emptyList()))
        assertFalse(attention(state { copy(games = listOf(placing.copy(battleship = fired))) }).gameRoom)
        val theyFired = bothIn.copy(shotsBy = listOf(listOf(BattleshipShot(12, result = 0)), listOf(BattleshipShot(40))))
        assertFalse("my phone answers their shot on its own", attention(state { copy(games = listOf(placing.copy(battleship = theyFired))) }).gameRoom)
    }

    @Test
    fun crazyEightsWaitsOnMeOnlyOnceDealtAndOnMyTurn() {
        val shuffling = game("crazyeights", crazyEights = CrazyEightsState())
        assertFalse(attention(state { copy(games = listOf(shuffling)) }).gameRoom)
        val myPlay = shuffling.copy(crazyEights = CrazyEightsState(discard = listOf(5), turnSeat = 0))
        assertTrue(attention(state { copy(games = listOf(myPlay)) }).gameRoom)
        val theirPlay = shuffling.copy(crazyEights = CrazyEightsState(discard = listOf(5), turnSeat = 1))
        assertFalse(attention(state { copy(games = listOf(theirPlay)) }).gameRoom)
    }

    @Test
    fun telephoneWaitsOnMeWhileABookIsInMyHands() {
        val players = listOf(meHex, other, third)
        val books = TelephoneState(3)
        val g = game("telephone", players = players, telephone = books)
        assertTrue(attention(state { copy(games = listOf(g)) }).gameRoom)
        val written = books.applyAction(Telephone.encodePhrase("a cat on a hat"), 0)!!
        assertFalse(attention(state { copy(games = listOf(g.copy(telephone = written))) }).gameRoom)
    }

    @Test
    fun triviaWaitsOnMeUntilIAnswerTheRound() {
        val players = listOf(meHex, other)
        val quiz = TriviaState(2, listOf(0, 1), 0L)
        val g = game("trivia", players = players, trivia = quiz)
        assertTrue(attention(state { copy(games = listOf(g)) }).gameRoom)
        val answered = quiz.applyAction(Trivia.encodeAnswer(0, 1), 0, 1L)!!
        assertFalse(attention(state { copy(games = listOf(g.copy(trivia = answered))) }).gameRoom)
    }

    @Test
    fun pictionaryWaitsOnThePerformer() {
        val players = listOf(meHex, other, third)
        val mine = game("pictionary", players = players, promptGame = PromptGameState(3, listOf("cat", "dog", "sun")))
        assertTrue(attention(state { copy(games = listOf(mine)) }).gameRoom)
        val theirs = mine.copy(promptGame = PromptGameState(listOf("cat", "dog", "sun"), turn = 1, scores = listOf(0, 0, 0)))
        assertFalse(attention(state { copy(games = listOf(theirs)) }).gameRoom)
    }

    @Test
    fun yahtzeeWaitsOnTheSeatToRoll() {
        val dice = YahtzeeState(2)
        val g = game("yahtzee", yahtzee = dice)
        assertTrue(attention(state { copy(games = listOf(g)) }).gameRoom)
        assertFalse(attention(state { copy(games = listOf(g.copy(yahtzee = dice.copy(scoresCompleted = 1)))) }).gameRoom)
    }

    @Test
    fun theCupWaitsOnMeUntilMyMatchIsOnTheTable() {
        val cup = game("tournament", id = "c0", createdAt = 100, tournamentKind = "chess")
        val a = attention(state { copy(games = listOf(cup)) })
        assertTrue(a.isYourTurn(cup))
        val match = game("chess", players = listOf(other, meHex), id = "m1", createdAt = 200, chess = ChessState.initial())
        val b = attention(state { copy(games = listOf(cup, match)) })
        assertFalse("the match is on the table now", b.isYourTurn(cup))
        assertFalse("and it is White's move, theirs", b.isYourTurn(match))
        assertFalse(b.gameRoom)
    }

    @Test
    fun yourMoveTextAgreesWithTheDot() {
        val players = listOf(meHex, other, third)
        val written = TelephoneState(3).applyAction(Telephone.encodePhrase("a cat"), 0)!!
        val g = game("telephone", players = players, telephone = written)
        val s = state { copy(games = listOf(g)) }
        assertFalse(attention(s).isYourTurn(g))
        assertEquals("Waiting for the others…", gameStatusText(s, g))
        val mine = game("checkers")
        assertEquals("Your move.", gameStatusText(state { copy(games = listOf(mine)) }, mine))
    }

    // Front Door

    private val invite = "f".repeat(32)
    private fun pending(status: String = "pending", inviteId: String? = invite, expiresAt: Long? = nowSeconds + 300, code: String = "123456") =
        PendingInfo(
            status = status, displayName = "Cy", deviceLabel = null, memberHex = null, deviceHex = null,
            certHashHex = null, expiresAt = expiresAt, code = code, inviteId = inviteId,
        )

    private fun withInvite(s: UiState, createdAt: Long = now - 60_000) =
        s.copy(families = s.families.map { it.copy(parentInviteId = invite, parentInviteCreatedAt = createdAt) })

    private val approver = Capabilities(setOf(Capability.APPROVE))

    @Test
    fun someoneAskingToJoinDotsTheFrontDoorAndTheirRequestUntilLetIn() {
        val asking = pending()
        val on = attention(withInvite(state { copy(approvalsCan = approver, joinRequests = listOf(asking)) }))
        assertTrue(on.frontDoor)
        assertTrue(on.isAskingToJoin("123456"))
        assertFalse(on.isAskingToJoin("999999"))
        val letIn = attention(withInvite(state { copy(approvalsCan = approver, joinRequests = listOf(pending(status = "approved"))) }))
        assertFalse(letIn.frontDoor)
        assertFalse(letIn.isAskingToJoin("123456"))
        val gone = attention(withInvite(state { copy(approvalsCan = approver, joinRequests = emptyList()) }))
        assertFalse(gone.frontDoor)
    }

    @Test
    fun aJoinRequestWaitsOnlyOnSomeoneWhoMayLetPeopleInThroughTheCodeStillGood() {
        val asking = listOf(pending())
        assertFalse("may not let people in", attention(withInvite(state { copy(joinRequests = asking) })).frontDoor)
        assertFalse("the code aged out", attention(withInvite(state { copy(approvalsCan = approver, joinRequests = asking) }, createdAt = now - PARENT_INVITE_LIFETIME_MS - 1)).frontDoor)
        assertFalse("an older code", attention(withInvite(state { copy(approvalsCan = approver, joinRequests = listOf(pending(inviteId = "e".repeat(32)))) })).frontDoor)
        assertFalse("the request expired", attention(withInvite(state { copy(approvalsCan = approver, joinRequests = listOf(pending(expiresAt = nowSeconds - 1))) })).frontDoor)
        assertFalse("no code shown yet", attention(state { copy(approvalsCan = approver, joinRequests = asking) }).frontDoor)
    }

    private fun hoodInvite(id: String, status: String?) = FrontDoorInvite(
        inviteId = id, neighborhoodName = "Elm Street", neighborhoodFounderPubkey = other, neighborhoodId = "n1", status = status,
    )

    @Test
    fun aNeighborhoodInviteDotsTheFrontDoorAndTheInviteUntilAnswered() {
        val waiting = hoodInvite("i1", status = "delivered")
        val on = attention(state { copy(frontDoorInbox = FrontDoorInbox(incoming = listOf(waiting))) })
        assertTrue(on.frontDoor)
        assertTrue(on.awaitsAnswer(waiting))
        val accepted = hoodInvite("i1", status = "accepted")
        val off = attention(state { copy(frontDoorInbox = FrontDoorInbox(incoming = listOf(accepted))) })
        assertFalse(off.frontDoor)
        assertFalse(off.awaitsAnswer(accepted))
        val takenBackable = hoodInvite("i1", status = win.tinyweb.wire.NeighborhoodPlace.AWAITING_FOUNDER)
        assertFalse("we accepted; it waits on their founder", attention(state { copy(frontDoorInbox = FrontDoorInbox(incoming = listOf(takenBackable))) }).frontDoor)
    }

    @Test
    fun aFamilyWaitingForOurApprovalDotsTheFrontDoorUntilApproved() {
        val waiting = hoodInvite("o1", status = win.tinyweb.wire.NeighborhoodPlace.AWAITING_FOUNDER)
        val on = attention(state { copy(frontDoorInbox = FrontDoorInbox(outgoing = listOf(waiting))) })
        assertTrue(on.frontDoor)
        assertTrue(on.awaitsApproval(waiting))
        val sent = hoodInvite("o1", status = "delivered")
        val off = attention(state { copy(frontDoorInbox = FrontDoorInbox(outgoing = listOf(sent))) })
        assertFalse("a sent invite waits on the other family", off.frontDoor)
    }

    // Kitchen

    private fun event(id: String, start: Long = nowSeconds + 3600, end: Long = nowSeconds + 7200, deleted: Boolean = false, by: String = other) =
        NodeClient.EventRow(id, "Dinner", start, end, by, deleted)

    private fun rsvp(eventId: String, member: String, status: String = EventRsvps.GOING_STATUS) =
        NodeEventRsvp(eventId, status, member, "d0", nowSeconds)

    @Test
    fun anUnansweredEventDotsTheKitchenAndTheEventUntilIAnswer() {
        val dinner = event("E1")
        val on = attention(state { copy(events = listOf(dinner), rsvpsByEvent = mapOf("e1" to listOf(rsvp("e1", other)))) })
        assertTrue(on.kitchen)
        assertTrue(on.awaitsAnswer(dinner))
        val off = attention(state { copy(events = listOf(dinner), rsvpsByEvent = mapOf("e1" to listOf(rsvp("e1", meHex.uppercase(), EventRsvps.NOT_GOING_STATUS)))) })
        assertFalse(off.kitchen)
        assertFalse(off.awaitsAnswer(dinner))
    }

    @Test
    fun anEventIMadeNeverDotsEvenBeforeIAnswer() {
        val mine = event("e1", by = meHex.uppercase())
        val s = attention(state { copy(events = listOf(mine), rsvpsByEvent = mapOf("e1" to emptyList())) })
        assertFalse(s.kitchen)
        assertFalse(s.awaitsAnswer(mine))
    }

    @Test
    fun pastDeletedAndUnloadedEventsNeverDot() {
        val past = event("e1", start = nowSeconds - 7200, end = nowSeconds - 3600)
        val deleted = event("e2", deleted = true)
        val unloaded = event("e3")
        val failed = event("e4")
        val s = state {
            copy(
                events = listOf(past, deleted, unloaded, failed),
                rsvpsByEvent = mapOf("e1" to emptyList(), "e2" to emptyList(), "e4" to emptyList()),
                rsvpErrorsByEvent = mapOf("e4" to "The box did not answer."),
            )
        }
        assertFalse(attention(s).kitchen)
        val underway = event("e5", start = nowSeconds - 600, end = nowSeconds + 600)
        assertTrue("not over yet", attention(state { copy(events = listOf(underway), rsvpsByEvent = mapOf("e5" to emptyList())) }).kitchen)
    }

    private fun chore(state: String) = NodeChore("c1", "Dishes", other, "none", state)

    @Test
    fun aChoreToConfirmDotsTheKitchenAndTheChoreUntilConfirmed() {
        val manager = Capabilities(setOf(Capability.MANAGE))
        val waiting = chore("awaiting_confirmation")
        val on = attention(state { copy(chores = listOf(waiting), choresCan = manager) })
        assertTrue(on.kitchen)
        assertTrue(on.awaitsConfirmation(waiting))
        val confirmed = chore("done")
        val off = attention(state { copy(chores = listOf(confirmed), choresCan = manager) })
        assertFalse(off.kitchen)
        assertFalse(off.awaitsConfirmation(confirmed))
        assertFalse("only someone who may confirm", attention(state { copy(chores = listOf(waiting)) }).kitchen)
    }

    @Test
    fun eachRoomAndItsItemsReadTheirDotsFromAttention() {
        val house = screenSection("HouseScreen")
        assertTrue(house.contains("NeedsYou.GAME_ROOM.takeIf { attention.gameRoom }"))
        assertTrue(house.contains("NeedsYou.KITCHEN.takeIf { attention.kitchen }"))
        assertEquals("both Front Door tiles", 2, Regex("""NeedsYou\.FRONT_DOOR\.takeIf \{ attention\.frontDoor \}""").findAll(house).count())
        assertTrue(screenSection("GameRoomScreen").contains("attention.isYourTurn(g)"))
        assertTrue(screenSection("FrontDoorInboxCard").contains("attention.awaitsAnswer(invite)"))
        assertTrue(screenSection("FrontDoorInboxCard").contains("attention.awaitsApproval(invite)"))
        assertTrue(screenSection("InviteSomeoneSection").contains("attention.isAskingToJoin(nearby.pendingKey())"))
        assertTrue(screenSection("KitchenScreen").contains("attention.awaitsAnswer(e)"))
        assertTrue(screenSection("ChoreChartSection").contains("attention.awaitsConfirmation(chore)"))
    }

    @Test
    fun nothingNeedsAnyoneInAnEmptyHouse() {
        val a = attention(state())
        assertFalse(a.gameRoom)
        assertFalse(a.frontDoor)
        assertFalse(a.kitchen)
    }
}
