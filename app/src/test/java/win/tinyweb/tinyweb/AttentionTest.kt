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

    // Games

    @Test
    fun aTurnGameDotsTheTabAndTheGameUntilTheMoveIsMade() {
        val mine = game("checkers", seatToMove = 0)
        val on = attention(state { copy(games = listOf(mine)) })
        assertTrue(on.games > 0)
        assertTrue(on.isYourTurn(mine))
        val moved = mine.copy(seatToMove = 1)
        val off = attention(state { copy(games = listOf(moved)) })
        assertFalse(off.games > 0)
        assertFalse(off.isYourTurn(moved))
    }

    @Test
    fun chessFollowsTheBoardsSideToMove() {
        val start = ChessState.initial()
        val mine = game("chess", chess = start)
        assertTrue(attention(state { copy(games = listOf(mine)) }).games > 0)
        val after = Chess.apply(start, Chess.legalMoves(start).first())
        assertFalse(attention(state { copy(games = listOf(mine.copy(chess = after, seatToMove = after.seatToMove))) }).games > 0)
    }

    @Test
    fun finishedDecidedGappedAndWatchedGamesNeverWaitOnMe() {
        val finished = game("checkers", finished = true)
        val decided = game("checkers", decidedWinnerHex = other)
        val gapped = game("checkers", gap = true)
        val watched = game("checkers", players = listOf(other, third))
        val a = attention(state { copy(games = listOf(finished, decided, gapped, watched)) })
        assertFalse(a.games > 0)
    }

    @Test
    fun battleshipWaitsOnMeToSetMyFleetAndToShootButNotToAnswer() {
        val empty = BattleshipState(listOf(null, null), listOf(emptyList(), emptyList()), listOf(null, null))
        val placing = game("battleship", battleship = empty)
        assertTrue(attention(state { copy(games = listOf(placing)) }).games > 0)
        val committed = empty.copy(commits = listOf("aa", null))
        assertFalse(attention(state { copy(games = listOf(placing.copy(battleship = committed))) }).games > 0)
        val bothIn = empty.copy(commits = listOf("aa", "bb"))
        assertTrue("seat 0 shoots first", attention(state { copy(games = listOf(placing.copy(battleship = bothIn))) }).games > 0)
        val fired = bothIn.copy(shotsBy = listOf(listOf(BattleshipShot(12)), emptyList()))
        assertFalse(attention(state { copy(games = listOf(placing.copy(battleship = fired))) }).games > 0)
        val theyFired = bothIn.copy(shotsBy = listOf(listOf(BattleshipShot(12, result = 0)), listOf(BattleshipShot(40))))
        assertFalse("my phone answers their shot on its own", attention(state { copy(games = listOf(placing.copy(battleship = theyFired))) }).games > 0)
    }

    @Test
    fun crazyEightsWaitsOnMeOnlyOnceDealtAndOnMyTurn() {
        val shuffling = game("crazyeights", crazyEights = CrazyEightsState())
        assertFalse(attention(state { copy(games = listOf(shuffling)) }).games > 0)
        val myPlay = shuffling.copy(crazyEights = CrazyEightsState(discard = listOf(5), turnSeat = 0))
        assertTrue(attention(state { copy(games = listOf(myPlay)) }).games > 0)
        val theirPlay = shuffling.copy(crazyEights = CrazyEightsState(discard = listOf(5), turnSeat = 1))
        assertFalse(attention(state { copy(games = listOf(theirPlay)) }).games > 0)
    }

    @Test
    fun telephoneWaitsOnMeWhileABookIsInMyHands() {
        val players = listOf(meHex, other, third)
        val books = TelephoneState(3)
        val g = game("telephone", players = players, telephone = books)
        assertTrue(attention(state { copy(games = listOf(g)) }).games > 0)
        val written = books.applyAction(Telephone.encodePhrase("a cat on a hat"), 0)!!
        assertFalse(attention(state { copy(games = listOf(g.copy(telephone = written))) }).games > 0)
    }

    @Test
    fun triviaWaitsOnMeUntilIAnswerTheRound() {
        val players = listOf(meHex, other)
        val quiz = TriviaState(2, listOf(0, 1), 0L)
        val g = game("trivia", players = players, trivia = quiz)
        assertTrue(attention(state { copy(games = listOf(g)) }).games > 0)
        val answered = quiz.applyAction(Trivia.encodeAnswer(0, 1), 0, 1L)!!
        assertFalse(attention(state { copy(games = listOf(g.copy(trivia = answered))) }).games > 0)
    }

    @Test
    fun pictionaryWaitsOnThePerformer() {
        val players = listOf(meHex, other, third)
        val mine = game("pictionary", players = players, promptGame = PromptGameState(3, listOf("cat", "dog", "sun")))
        assertTrue(attention(state { copy(games = listOf(mine)) }).games > 0)
        val theirs = mine.copy(promptGame = PromptGameState(listOf("cat", "dog", "sun"), turn = 1, scores = listOf(0, 0, 0)))
        assertFalse(attention(state { copy(games = listOf(theirs)) }).games > 0)
    }

    @Test
    fun yahtzeeWaitsOnTheSeatToRoll() {
        val dice = YahtzeeState(2)
        val g = game("yahtzee", yahtzee = dice)
        assertTrue(attention(state { copy(games = listOf(g)) }).games > 0)
        assertFalse(attention(state { copy(games = listOf(g.copy(yahtzee = dice.copy(scoresCompleted = 1)))) }).games > 0)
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
        assertFalse(b.games > 0)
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

    // Someone waiting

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
    fun someoneAskingToJoinDotsMoreAndTheirRequestUntilLetIn() {
        val asking = pending()
        val on = attention(withInvite(state { copy(approvalsCan = approver, joinRequests = listOf(asking)) }))
        assertTrue(on.more > 0)
        assertTrue(on.isAskingToJoin("123456"))
        assertFalse(on.isAskingToJoin("999999"))
        val letIn = attention(withInvite(state { copy(approvalsCan = approver, joinRequests = listOf(pending(status = "approved"))) }))
        assertFalse(letIn.more > 0)
        assertFalse(letIn.isAskingToJoin("123456"))
        val gone = attention(withInvite(state { copy(approvalsCan = approver, joinRequests = emptyList()) }))
        assertFalse(gone.more > 0)
    }

    @Test
    fun aJoinRequestWaitsOnlyOnSomeoneWhoMayLetPeopleInThroughTheCodeStillGood() {
        val asking = listOf(pending())
        assertFalse("may not let people in", attention(withInvite(state { copy(joinRequests = asking) })).more > 0)
        assertFalse("the code aged out", attention(withInvite(state { copy(approvalsCan = approver, joinRequests = asking) }, createdAt = now - PARENT_INVITE_LIFETIME_MS - 1)).more > 0)
        assertFalse("an older code", attention(withInvite(state { copy(approvalsCan = approver, joinRequests = listOf(pending(inviteId = "e".repeat(32)))) })).more > 0)
        assertFalse("the request expired", attention(withInvite(state { copy(approvalsCan = approver, joinRequests = listOf(pending(expiresAt = nowSeconds - 1))) })).more > 0)
        assertFalse("no code shown yet", attention(state { copy(approvalsCan = approver, joinRequests = asking) }).more > 0)
    }

    private fun hoodInvite(id: String, status: String?) = FrontDoorInvite(
        inviteId = id, neighborhoodName = "Elm Street", neighborhoodFounderPubkey = other, neighborhoodId = "n1", status = status,
    )

    @Test
    fun aNeighborhoodInviteDotsMoreAndTheInviteUntilAnswered() {
        val waiting = hoodInvite("i1", status = "delivered")
        val on = attention(state { copy(frontDoorInbox = FrontDoorInbox(incoming = listOf(waiting))) })
        assertTrue(on.more > 0)
        assertTrue(on.awaitsAnswer(waiting))
        val accepted = hoodInvite("i1", status = "accepted")
        val off = attention(state { copy(frontDoorInbox = FrontDoorInbox(incoming = listOf(accepted))) })
        assertFalse(off.more > 0)
        assertFalse(off.awaitsAnswer(accepted))
        val takenBackable = hoodInvite("i1", status = win.tinyweb.wire.NeighborhoodPlace.AWAITING_FOUNDER)
        assertFalse("we accepted; it waits on their founder", attention(state { copy(frontDoorInbox = FrontDoorInbox(incoming = listOf(takenBackable))) }).more > 0)
    }

    @Test
    fun aFamilyWaitingForOurApprovalDotsMoreUntilApproved() {
        val waiting = hoodInvite("o1", status = win.tinyweb.wire.NeighborhoodPlace.AWAITING_FOUNDER)
        val on = attention(state { copy(frontDoorInbox = FrontDoorInbox(outgoing = listOf(waiting))) })
        assertTrue(on.more > 0)
        assertTrue(on.awaitsApproval(waiting))
        val sent = hoodInvite("o1", status = "delivered")
        val off = attention(state { copy(frontDoorInbox = FrontDoorInbox(outgoing = listOf(sent))) })
        assertFalse("a sent invite waits on the other family", off.more > 0)
    }

    // Calendar

    private fun event(id: String, start: Long = nowSeconds + 3600, end: Long = nowSeconds + 7200, deleted: Boolean = false, by: String = other) =
        NodeClient.EventRow(id, "Dinner", start, end, by, deleted)

    private fun rsvp(eventId: String, member: String, status: String = EventRsvps.GOING_STATUS) =
        NodeEventRsvp(eventId, status, member, "d0", nowSeconds)

    @Test
    fun anUnansweredEventDotsTheCalendarAndTheEventUntilIAnswer() {
        val dinner = event("E1")
        val on = attention(state { copy(events = listOf(dinner), rsvpsByEvent = mapOf("e1" to listOf(rsvp("e1", other)))) })
        assertTrue(on.calendar > 0)
        assertTrue(on.awaitsAnswer(dinner))
        val off = attention(state { copy(events = listOf(dinner), rsvpsByEvent = mapOf("e1" to listOf(rsvp("e1", meHex.uppercase(), EventRsvps.NOT_GOING_STATUS)))) })
        assertFalse(off.calendar > 0)
        assertFalse(off.awaitsAnswer(dinner))
    }

    @Test
    fun anEventIMadeNeverDotsEvenBeforeIAnswer() {
        val mine = event("e1", by = meHex.uppercase())
        val s = attention(state { copy(events = listOf(mine), rsvpsByEvent = mapOf("e1" to emptyList())) })
        assertFalse(s.calendar > 0)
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
        assertFalse(attention(s).calendar > 0)
        val underway = event("e5", start = nowSeconds - 600, end = nowSeconds + 600)
        assertTrue("not over yet", attention(state { copy(events = listOf(underway), rsvpsByEvent = mapOf("e5" to emptyList())) }).calendar > 0)
    }

    private fun chore(state: String) = NodeChore("c1", "Dishes", other, "none", state)

    @Test
    fun aChoreToConfirmDotsTheCalendarAndTheChoreUntilConfirmed() {
        val manager = Capabilities(setOf(Capability.MANAGE))
        val waiting = chore("awaiting_confirmation")
        val on = attention(state { copy(chores = listOf(waiting), choresCan = manager) })
        assertTrue(on.calendar > 0)
        assertTrue(on.awaitsConfirmation(waiting))
        val confirmed = chore("done")
        val off = attention(state { copy(chores = listOf(confirmed), choresCan = manager) })
        assertFalse(off.calendar > 0)
        assertFalse(off.awaitsConfirmation(confirmed))
        assertFalse("only someone who may confirm", attention(state { copy(chores = listOf(waiting)) }).calendar > 0)
    }

    @Test
    fun theNumberOnATabCountsWhatWaitsInIt() {
        val everything = state {
            copy(
                games = listOf(game("checkers", seatToMove = 0)), events = listOf(event("e1"), event("e2")),
                rsvpsByEvent = mapOf("e1" to emptyList(), "e2" to emptyList()),
                chores = listOf(chore("awaiting_confirmation")), choresCan = Capabilities(setOf(Capability.MANAGE)),
                frontDoorInbox = FrontDoorInbox(incoming = listOf(hoodInvite("i1", status = "delivered"))),
                unseenPhotoCount = 4,
            )
        }
        val a = attention(everything)
        assertEquals(listOf(0, 4, 3, 1, 1), AppTab.entries.map { everything.badge(it, a) })
    }

    @Test
    fun eachScreenAndItsItemsReadTheirDotsFromAttention() {
        assertTrue(screenSection("MoreScreen").contains("NeedsYou.SOMEONE.takeIf { attention.joinRequests.isNotEmpty() }"))
        assertTrue(screenSection("MoreScreen").contains("if (attention.neighborhoods)"))
        assertTrue(screenSection("NeighborhoodHomeScreen").contains("NeedsYou.CALENDAR.takeIf { attention.calendar > 0 }"))
        assertTrue(screenSection("GameRoomScreen").contains("attention.isYourTurn(g)"))
        assertTrue(screenSection("FrontDoorInboxCard").contains("attention.awaitsAnswer(invite)"))
        assertTrue(screenSection("FrontDoorInboxCard").contains("attention.awaitsApproval(invite)"))
        assertTrue(screenSection("InviteSomeoneSection").contains("attention.isAskingToJoin(nearby.pendingKey())"))
        assertTrue(screenSection("Events").contains("attention.awaitsAnswer(e)"))
        assertTrue(screenSection("ChoreChartSection").contains("attention.awaitsConfirmation(chore)"))
    }

    @Test
    fun nothingNeedsAnyoneInAnEmptyFamily() {
        val a = attention(state())
        assertFalse(a.games > 0)
        assertFalse(a.more > 0)
        assertFalse(a.calendar > 0)
    }
}
