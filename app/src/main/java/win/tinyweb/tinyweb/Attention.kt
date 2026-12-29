package win.tinyweb.tinyweb

import win.tinyweb.wire.Capability
import win.tinyweb.wire.EventRsvps
import win.tinyweb.wire.FoldedGame
import win.tinyweb.wire.FrontDoorInvite
import win.tinyweb.wire.NodeChore
import win.tinyweb.wire.NodeClient
import win.tinyweb.wire.PendingInfo
import win.tinyweb.wire.Tournament
import win.tinyweb.wire.YahtzeeStatus

/**
 * What still needs this person: the numbers on the tabs, the dots on the
 * way to each thing and on the thing itself. Worked out from what the phone
 * already holds, every time it changes, with nothing remembered as
 * "seen": a dot stays while the thing still needs them and goes the
 * moment it does not (the move is made, the request answered, the
 * answer sent, the chore confirmed). They all read the same lists, so
 * they always agree.
 */
data class Attention(
    /** Games on the table where the next move is this person's (lowercase game ids). */
    val gamesOnYourTurn: Set<String> = emptySet(),
    /** People asking to join the family through the code now shown in Add someone, for someone who may let them in. */
    val joinRequests: List<PendingInfo> = emptyList(),
    /** Neighborhood invitations this family has yet to accept or decline (invite ids). */
    val neighborhoodInvites: Set<String> = emptySet(),
    /** Families that accepted this family's neighborhood invitation and wait to be approved (invite ids). */
    val familiesToApprove: Set<String> = emptySet(),
    /** Events not over yet that this person has not answered (lowercase event ids). */
    val unansweredEvents: Set<String> = emptySet(),
    /** Chores marked done that wait for this person to confirm (chore ids). */
    val choresToConfirm: Set<String> = emptySet(),
) {
    /** How many things wait in a tab: the number on it. */
    val calendar: Int get() = unansweredEvents.size + choresToConfirm.size
    val games: Int get() = gamesOnYourTurn.size
    val more: Int get() = joinRequests.size + neighborhoodInvites.size + familiesToApprove.size
    val neighborhoods: Boolean get() = neighborhoodInvites.isNotEmpty() || familiesToApprove.isNotEmpty()

    fun isYourTurn(game: FoldedGame): Boolean = game.gameIdHex.lowercase() in gamesOnYourTurn
    fun isAskingToJoin(pendingKey: String?): Boolean =
        pendingKey != null && joinRequests.any { it.pendingKey().equals(pendingKey, ignoreCase = true) }
    fun awaitsAnswer(invite: FrontDoorInvite): Boolean = invite.inviteId in neighborhoodInvites
    fun awaitsApproval(invite: FrontDoorInvite): Boolean = invite.inviteId in familiesToApprove
    fun awaitsAnswer(event: NodeClient.EventRow): Boolean = event.eventIdHex.trim().lowercase() in unansweredEvents
    fun awaitsConfirmation(chore: NodeChore): Boolean = chore.choreId in choresToConfirm

    companion object {
        fun of(s: UiState, nowMillis: Long): Attention {
            val meHex = s.identity?.memberHex()
            val family = s.families.getOrNull(s.activeFamily)
            val inbox = s.frontDoorInbox
            return Attention(
                gamesOnYourTurn = s.games.filter { needsMyMove(it, meHex, s.games) }.map { it.gameIdHex.lowercase() }.toSet(),
                joinRequests = joinRequestsForMe(
                    s.joinRequests, s.approvalsCan, family?.parentInviteId, family?.parentInviteCreatedAt ?: 0L, nowMillis,
                ),
                neighborhoodInvites = inbox?.incoming.orEmpty().filter { it.isAnswerable }.map { it.inviteId }.toSet(),
                familiesToApprove = inbox?.outgoing.orEmpty().filter { it.awaitsFounder }.map { it.inviteId }.toSet(),
                unansweredEvents = s.events
                    .filter { eventNeedsMyAnswer(it, s.rsvpsByEvent, s.rsvpErrorsByEvent, meHex, nowMillis / 1000) }
                    .map { it.eventIdHex.trim().lowercase() }.toSet(),
                choresToConfirm = if (Capability.MANAGE in s.choresCan) {
                    s.chores.filter { it.state == "awaiting_confirmation" }.map { it.choreId }.toSet()
                } else {
                    emptySet()
                },
            )
        }

        /**
         * True when [game] waits on [meHex] to act: the same turn each
         * board offers its own player. Finished, decided or gapped games
         * wait on nobody; the cup waits on a player whose match is not on
         * the table yet. [games] is the whole table, for the cup's bracket.
         */
        fun needsMyMove(game: FoldedGame, meHex: String?, games: List<FoldedGame>): Boolean {
            if (meHex == null || game.finished || game.gap) return false
            if (game.winnerHex != null || game.decidedWinnerHex != null || game.decidedDraw) return false
            val mySeat = game.players.indexOfFirst { it.equals(meHex, ignoreCase = true) }
            if (mySeat < 0) return false
            return when (game.gameKind) {
                "chess" -> game.chess?.seatToMove == mySeat
                "checkers", "connectfour", "dominoes", "backgammon" -> game.seatToMove == mySeat
                "battleship" -> game.battleship?.let { bs ->
                    // An answer to their shot is sent by the phone on its own.
                    bs.cheatSeat == null && (bs.commits.getOrNull(mySeat) == null || bs.shooterToMove == mySeat)
                } ?: false
                // Before the deal the phones shuffle on their own.
                "crazyeights" -> game.crazyEights?.let { it.cheatSeat == null && it.dealt && it.turnSeat == mySeat } ?: false
                "telephone" -> game.telephone?.let { !it.isComplete && it.bookInHand(mySeat) != null } ?: false
                "trivia" -> game.trivia?.let { !it.isOver && (it.answers.getOrNull(it.round)?.getOrNull(mySeat) ?: 0) < 0 } ?: false
                // The performer is the one the turn waits on; guessing is open to all.
                "pictionary", "charades" -> game.promptGame?.let { !it.isOver && it.performerSeat == mySeat } ?: false
                "yahtzee" -> game.yahtzee?.let { it.status == YahtzeeStatus.PLAYING && it.currentSeat == mySeat } ?: false
                "tournament" -> {
                    val kind = game.tournamentKind ?: return false
                    Tournament.linkAndAdvance(game.players, kind, game.createdAt, games).flatten().any { match ->
                        !match.isBye && match.winnerSeed == null && (match.seedA == mySeat || match.seedB == mySeat) &&
                            match.seedA != null && match.seedB != null && (match.matchGameIdHex == null || match.drew)
                    }
                }
                else -> false
            }
        }

        /**
         * Requests to join that this person can answer now: they may let
         * people in, the request is still pending and unexpired, and it
         * came through the family's code that is still good (one from an
         * older code can no longer be let in from Add someone).
         */
        fun joinRequestsForMe(
            rows: List<PendingInfo>,
            approvalsCan: win.tinyweb.wire.Capabilities,
            inviteId: String?,
            inviteCreatedAtMillis: Long,
            nowMillis: Long,
        ): List<PendingInfo> {
            if (Capability.APPROVE !in approvalsCan) return emptyList()
            if (inviteId.isNullOrBlank() || !isParentInviteFresh(inviteCreatedAtMillis, nowMillis)) return emptyList()
            return rows.filter { row ->
                row.status == "pending" && row.inviteId.equals(inviteId, ignoreCase = true) &&
                    (row.expiresAt?.let { it > nowMillis / 1000 } ?: true)
            }
        }

        /**
         * True when [event] is not over and this person has not answered
         * it. Answers that have not loaded, or failed to, say nothing
         * either way, so they never light a dot.
         */
        fun eventNeedsMyAnswer(
            event: NodeClient.EventRow,
            rsvpsByEvent: Map<String, List<win.tinyweb.wire.NodeEventRsvp>>,
            rsvpErrorsByEvent: Map<String, String>,
            meHex: String?,
            nowSeconds: Long,
        ): Boolean {
            if (meHex == null || event.deleted || event.endUnix <= nowSeconds) return false
            // An event this person made is theirs, not something waiting on them.
            if (event.createdByHex.equals(meHex, ignoreCase = true)) return false
            val key = event.eventIdHex.trim().lowercase()
            if (key in rsvpErrorsByEvent) return false
            val rsvps = rsvpsByEvent[key] ?: return false
            return EventRsvps.myStatus(rsvps, meHex) == null
        }
    }
}

/** What needs this person now, from this state: worked out again on every state change, so a dot never outlives its reason. */
internal fun UiState.attention(nowMillis: Long = System.currentTimeMillis()): Attention = Attention.of(this, nowMillis)
