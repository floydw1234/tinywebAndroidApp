package win.tinyweb.tinyweb

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import win.tinyweb.wire.Backgammon
import win.tinyweb.wire.Battleship
import win.tinyweb.wire.Checkers
import win.tinyweb.wire.Chess
import win.tinyweb.wire.ConnectFour
import win.tinyweb.wire.CrazyEights
import win.tinyweb.wire.Crypto
import win.tinyweb.wire.Dominoes
import win.tinyweb.wire.FoldedGame
import win.tinyweb.wire.GameChat
import win.tinyweb.wire.GameFold
import win.tinyweb.wire.GameRecord
import win.tinyweb.wire.Games
import win.tinyweb.wire.Hex
import win.tinyweb.wire.Identity
import win.tinyweb.wire.HumanError
import win.tinyweb.wire.NodeUser
import win.tinyweb.wire.PromptGame
import win.tinyweb.wire.Telephone
import win.tinyweb.wire.Trivia
import win.tinyweb.wire.Yahtzee
import win.tinyweb.wire.YahtzeeStatus

/** What the games room needs from the voice lobby next to it. */
internal interface GameRoomLobby {
    fun refresh()
    suspend fun refreshPresence()
    suspend fun refreshCallNotes()
    /** Keeps a call going but gives the screen back to the board. */
    fun minimizeCall()
}

/** The games room and every table in it. */
class GamesController internal constructor(private val host: FeatureHost, private val lobby: GameRoomLobby) {

    private val state: UiState get() = host.state.value

    /**
     * Game set-out failures name the game and the failure in plain
     * words (Game Room redesign, Nov 27, 2026), mirroring iOS
     * `surfaceSetOutError`, e.g. "Chess didn't set out — the box
     * didn't answer." All other failures keep the existing wording.
     */
    private fun surfaceSetOutError(error: Exception, gameName: String) {
        host.update { it.copy(gameError = setOutErrorMessage(error, gameName)) }
    }

    private fun runSetOut(gameName: String, block: suspend () -> Unit) =
        host.runWithError(block) { e -> surfaceSetOutError(e, gameName) }

    private var pollJob: Job? = null

    fun openRoom() {
        if (!ClanSpaces.showsGames(state.isClanSpace())) return
        host.update { it.copy(screen = Screen.GAME_ROOM, gameError = null) }
        refresh()
        lobby.refresh()
        startPolling()
    }

    fun backToRoom() {
        host.update { it.copy(screen = Screen.GAME_ROOM) }
        refresh()
        startPolling()
    }

    fun openTrophyShelf() {
        host.update { it.copy(screen = Screen.TROPHY_SHELF) }
    }

    fun openGame(gameIdHex: String) {
        host.update { it.copy(screen = Screen.GAME_MATCH, openGameIdHex = gameIdHex.lowercase(), gameError = null) }
        refresh()
        startPolling()
        // Sitting down at the table while in the lobby keeps the call
        // but hands the screen back to the board.
        lobby.minimizeCall()
    }

    fun startPolling() {
        if (state.storeFatalMessage != null) return
        if (!host.isOnScreen) return
        if (pollJob?.isActive == true) return
        pollJob = host.scope.launch {
            while (true) {
                delay(3000)
                try { withContext(Dispatchers.IO) { refreshNow() } } catch (e: FamilyStoreOpenException) { host.storeBecameFatal(e); break } catch (e: Exception) { /* next tick retries */ }
                // The voice lobby lives on 177 presence: keep it
                // fresh while in the game room so the occupant
                // line (and, while joined, the mesh) follows
                // people stepping in and out.
                try { lobby.refreshPresence() } catch (e: FamilyStoreOpenException) { host.storeBecameFatal(e); break } catch (e: Exception) { /* next tick retries */ }
                // Real group calls still ride their notes: keep
                // their banners fresh while in the game room.
                try { withContext(Dispatchers.IO) { lobby.refreshCallNotes() } } catch (e: FamilyStoreOpenException) { host.storeBecameFatal(e); break } catch (e: Exception) { /* next tick retries */ }
            }
        }
    }

    fun stopPolling() { pollJob?.cancel(); pollJob = null }

    fun refresh() {
        host.scope.launch {
            try { withContext(Dispatchers.IO) { refreshNow() } }
            catch (e: Exception) { host.update { it.copy(gameError = HumanError.forThrowable(e)) } }
        }
    }

    internal suspend fun refreshNow() {
        val id = host.identity() ?: return; if (!id.enrolled) return
        val c = host.client()
        val folded = GameFold.foldAll(c.games(id))
        val openId = state.openGameIdHex
        val chat = if (openId.isNotEmpty()) {
            try { c.gameChat(id, openId, 0L) } catch (e: Exception) { state.gameChat }
        } else emptyList()
        host.update { it.copy(games = folded, gameChat = chat) }
        val openGame = folded.firstOrNull { it.gameIdHex == openId }
        var acted = false
        if (openGame != null && openGame.gameKind == "battleship") {
            acted = maybeBattleshipDuties(openGame)
        } else if (openGame != null && openGame.gameKind == "crazyeights") {
            acted = maybeCrazyEightsDuties(id, openGame)
        }
        if (!acted) maybePostFinish()
    }

    /**
     * When the open game has been decided by the board but no finish
     * record exists yet, exactly one phone posts it — the winner for
     * a win, the player who made the last move for a decided draw —
     * so the two phones never race to close the game. The room shows
     * the decided board either way.
     */
    private suspend fun maybePostFinish() {
        val s = state
        if (s.screen != Screen.GAME_MATCH && s.screen != Screen.GAME_ROOM) return
        val meHex = host.identity()?.memberHex() ?: return
        val g = s.games.firstOrNull { it.gameIdHex == s.openGameIdHex } ?: return
        if (g.finished || g.gap) return
        val winner = g.decidedWinnerHex
        if (winner != null) {
            if (!winner.equals(meHex, ignoreCase = true)) return
            try { postGameRecord(g, "finish", Hex.decode(winner)) } catch (e: Exception) { /* retried on the next refresh */ }
            return
        }
        if (g.decidedDraw && g.lastMoveActorHex.equals(meHex, ignoreCase = true)) {
            try { postGameRecord(g, "finish", ByteArray(0)) } catch (e: Exception) { /* retried on the next refresh */ }
        }
    }

    private suspend fun postGameRecord(game: FoldedGame, kind: String, payload: ByteArray) {
        val id = host.signedIn()
        val record = GameRecord(
            gameId = Hex.decode(game.gameIdHex),
            seq = game.lastSeq + 1,
            kind = kind,
            payload = payload,
            createdAt = System.currentTimeMillis() / 1000,
        )
        host.client().submitContent(id, Games.buildRecordEnvelope(id, record))
    }

    /** Set out a new checkers game: I sit at seat 0 (bottom, first move). */
    fun setOutCheckers(opponent: NodeUser) = setOut("checkers", opponent)

    /** Set out a new chess game: I sit at seat 0 (White, bottom, first move). */
    fun setOutChess(opponent: NodeUser) = setOut("chess", opponent)

    /** Set out a new Connect Four game: I sit at seat 0 (red) and drop first. */
    fun setOutConnectFour(opponent: NodeUser) = setOut("connectfour", opponent)

    /** Set out a new dominoes game: I sit at seat 0 and lead.
     *  The deal comes from the game id, the same on both phones. */
    fun setOutDominoes(opponent: NodeUser) = setOut("dominoes", opponent)

    /** Set out a new backgammon game: I sit at seat 0 and take
     *  the first turn. The dice come from the game id, the same
     *  on both phones. */
    fun setOutBackgammon(opponent: NodeUser) = setOut("backgammon", opponent)

    /** Set out a new battleship game: I sit at seat 0 and
     *  shoot first, once both fleets are committed. */
    fun setOutBattleship(opponent: NodeUser) = setOut("battleship", opponent)

    /** Set out a new crazy eights game: I sit at seat 0 and
     *  play first once the deck is dealt. */
    fun setOutCrazyEights(opponent: NodeUser) = setOut("crazyeights", opponent)

    /** Pass out the books: a telephone game seats 3–6 —
     *  me plus the picked players, in pick order. */
    fun setOutTelephone(opponents: List<NodeUser>) = runSetOut("Drawing Telephone") {
        if (opponents.size + 1 < Telephone.MIN_PLAYERS) return@runSetOut
        if (opponents.size + 1 > Telephone.MAX_PLAYERS) return@runSetOut
        val id = host.signedIn()
        val gameId = Crypto.randomBytes(16)
        val record = GameRecord(
            gameId = gameId,
            seq = 0L,
            kind = "setout",
            gameKind = "telephone",
            players = listOf(id.memberPubkey) + opponents.map { Hex.decode(it.pubkeyHex) },
            createdAt = System.currentTimeMillis() / 1000,
        )
        host.client().submitContent(id, Games.buildRecordEnvelope(id, record))
        host.update { it.copy(openGameIdHex = Hex.encode(gameId), screen = Screen.GAME_MATCH) }
        startPolling()
        refreshNow()
    }

    /** Trivia night seats 2–6 — me plus the picked
     *  players, in pick order. Played live in the lobby. */
    fun setOutTrivia(opponents: List<NodeUser>) = runSetOut("Trivia night") {
        if (opponents.size + 1 < 2) return@runSetOut
        if (opponents.size + 1 > 6) return@runSetOut
        val id = host.signedIn()
        val gameId = Crypto.randomBytes(16)
        val record = GameRecord(
            gameId = gameId,
            seq = 0L,
            kind = "setout",
            gameKind = "trivia",
            players = listOf(id.memberPubkey) + opponents.map { Hex.decode(it.pubkeyHex) },
            createdAt = System.currentTimeMillis() / 1000,
        )
        host.client().submitContent(id, Games.buildRecordEnvelope(id, record))
        host.update { it.copy(openGameIdHex = Hex.encode(gameId), screen = Screen.GAME_MATCH) }
        startPolling()
        refreshNow()
    }

    fun postTriviaAnswer(game: FoldedGame, choice: Int) = host.run {
        val t = game.trivia ?: return@run
        if (t.isOver) return@run
        postGameRecord(game, "move", Trivia.encodeAnswer(t.round, choice))
        refreshNow()
    }

    fun postTriviaClose(game: FoldedGame) = host.run {
        val t = game.trivia ?: return@run
        if (t.isOver) return@run
        postGameRecord(game, "move", Trivia.encodeClose(t.round))
        refreshNow()
    }

    // MARK: - Yahtzee

    /** Yahtzee seats 2–6 — me plus the picked players,
     *  in pick order. Dice arrive in the records; this
     *  phone only claims rolls and categories. */
    fun setOutYahtzee(opponents: List<NodeUser>) = runSetOut("Yahtzee") {
        if (opponents.size + 1 < 2) return@runSetOut
        if (opponents.size + 1 > 6) return@runSetOut
        val id = host.signedIn()
        val gameId = Crypto.randomBytes(16)
        val record = GameRecord(
            gameId = gameId,
            seq = 0L,
            kind = "setout",
            gameKind = Yahtzee.GAME_KIND,
            players = listOf(id.memberPubkey) + opponents.map { Hex.decode(it.pubkeyHex) },
            createdAt = System.currentTimeMillis() / 1000,
        )
        host.client().submitContent(id, Games.buildRecordEnvelope(id, record))
        host.update { it.copy(openGameIdHex = Hex.encode(gameId), screen = Screen.GAME_MATCH) }
        startPolling()
        refreshNow()
    }

    fun rollYahtzee(game: FoldedGame, dice: List<Int>, holdMask: Int) = host.run {
        val y = game.yahtzee ?: return@run
        if (y.status != YahtzeeStatus.PLAYING) return@run
        val payload = Yahtzee.encodeRoll(dice, holdMask) ?: return@run
        postGameRecord(game, "move", payload)
        refreshNow()
    }

    fun scoreYahtzee(game: FoldedGame, category: Int) = host.run {
        val y = game.yahtzee ?: return@run
        if (y.status != YahtzeeStatus.PLAYING) return@run
        val payload = Yahtzee.encodeScore(category) ?: return@run
        postGameRecord(game, "move", payload)
        refreshNow()
    }

    /** The prompt games seat 3–6 — me plus the picked
     *  players, in pick order. Played live in the lobby. */
    fun setOutPromptGame(kind: String, opponents: List<NodeUser>) = runSetOut(gameKindTitle(kind)) {
        if (opponents.size + 1 < PromptGame.MIN_PLAYERS) return@runSetOut
        if (opponents.size + 1 > PromptGame.MAX_PLAYERS) return@runSetOut
        val id = host.signedIn()
        val gameId = Crypto.randomBytes(16)
        val record = GameRecord(
            gameId = gameId,
            seq = 0L,
            kind = "setout",
            gameKind = kind,
            players = listOf(id.memberPubkey) + opponents.map { Hex.decode(it.pubkeyHex) },
            createdAt = System.currentTimeMillis() / 1000,
        )
        host.client().submitContent(id, Games.buildRecordEnvelope(id, record))
        host.update { it.copy(openGameIdHex = Hex.encode(gameId), screen = Screen.GAME_MATCH) }
        startPolling()
        refreshNow()
    }

    /** Upload the canvas to the blob store, then post the
     *  drawing record naming it. */
    fun postPromptDrawing(game: FoldedGame, png: ByteArray) = host.run {
        val pg = game.promptGame ?: return@run
        if (pg.isOver) return@run
        val id = host.signedIn()
        val blobId = Hex.encode(Crypto.sha256(png))
        host.client().putBlob(id, blobId, png)
        postGameRecord(game, "move", PromptGame.encodeDrawing(pg.turn, Hex.decode(blobId)))
        refreshNow()
    }

    fun postPromptGuess(game: FoldedGame, text: String, onSent: () -> Unit = {}) = host.run {
        val pg = game.promptGame ?: return@run
        if (pg.isOver) return@run
        postGameRecord(game, "move", PromptGame.encodeGuess(pg.turn, text))
        onSent()
        refreshNow()
    }

    fun postPromptGiveUp(game: FoldedGame) = host.run {
        val pg = game.promptGame ?: return@run
        if (pg.isOver) return@run
        postGameRecord(game, "move", PromptGame.encodeGiveUp(pg.turn))
        refreshNow()
    }

    /** Start a family cup: the setout names the bracket
     *  kind in its payload and the seeds in its players
     *  (me first, then the picks in pick order). */
    fun setOutTournament(bracketKind: String, opponents: List<NodeUser>) = runSetOut("Tournament") {
        if (opponents.size + 1 < 2) return@runSetOut
        if (opponents.size + 1 > 6) return@runSetOut
        val id = host.signedIn()
        val gameId = Crypto.randomBytes(16)
        val record = GameRecord(
            gameId = gameId,
            seq = 0L,
            kind = "setout",
            gameKind = "tournament",
            players = listOf(id.memberPubkey) + opponents.map { Hex.decode(it.pubkeyHex) },
            payload = bracketKind.toByteArray(Charsets.UTF_8),
            createdAt = System.currentTimeMillis() / 1000,
        )
        host.client().submitContent(id, Games.buildRecordEnvelope(id, record))
        host.update { it.copy(openGameIdHex = Hex.encode(gameId), screen = Screen.GAME_MATCH) }
        startPolling()
        refreshNow()
    }

    fun postTelephonePhrase(game: FoldedGame, text: String, onSent: () -> Unit = {}) = host.run {
        postGameRecord(game, "move", Telephone.encodePhrase(text))
        onSent()
        refreshNow()
    }

    /** Upload the drawing to the blob store, then post the
     *  entry naming it — pages are PNGs on the box. */
    fun postTelephoneDrawing(game: FoldedGame, png: ByteArray) = host.run {
        val id = host.signedIn()
        val blobId = Hex.encode(Crypto.sha256(png))
        host.client().putBlob(id, blobId, png)
        postGameRecord(game, "move", Telephone.encodeDrawing(Hex.decode(blobId)))
        refreshNow()
    }

    suspend fun fetchTelephoneDrawing(blobIdHex: String): ByteArray? {
        val id = host.identity() ?: return null
        return try {
            host.client().getBlob(id, blobIdHex)
        } catch (e: Exception) {
            null
        }
    }

    /** Callback form of the drawing fetch, for composables. */
    fun loadTelephoneDrawing(blobIdHex: String, onLoaded: (ByteArray?) -> Unit) = host.run {
        val id = host.identity() ?: return@run
        val bytes = try {
            host.client().getBlob(id, blobIdHex)
        } catch (e: Exception) {
            null
        }
        onLoaded(bytes)
    }

    // ---- Crazy Eights salts and automatic reveals ----

    private fun eightsPrefs() =
        host.app.getSharedPreferences(FamilyStateManifest.EIGHTS_PREFS, Context.MODE_PRIVATE)

    /** The salt lives only on this phone, under the owning family
     *  and game id (manifest key), until it is revealed. A
     *  pre-manifest global key is adopted into the owner-keyed name
     *  on this read and deleted. */
    fun crazySalt(gameIdHex: String): ByteArray? {
        val familyId = host.family()?.id ?: return null
        val hex = FamilyStateManifest.namespacedOrAdoptLegacy(
            eightsPrefs(),
            FamilyStateManifest.crazySaltKey(familyId, gameIdHex),
            FamilyStateManifest.legacyCrazySaltKey(gameIdHex),
        ) ?: return null
        return Hex.decode(hex)
    }

    fun playCrazyCard(game: FoldedGame, card: Int, declaredSuit: Int?) = host.run {
        postGameRecord(game, "move", CrazyEights.encodePlay(card, declaredSuit))
        refreshNow()
    }

    fun drawCrazyCard(game: FoldedGame) = host.run {
        postGameRecord(game, "move", CrazyEights.encodeDraw())
        refreshNow()
    }

    fun passCrazy(game: FoldedGame) = host.run {
        postGameRecord(game, "move", CrazyEights.encodePass())
        refreshNow()
    }

    /**
     * The shuffle runs itself while the game is open: this phone
     * locks in a fresh salt (kept only here, under the family's
     * key, the same key [crazySalt] reads) and posts its
     * commitment; once both are locked in, revealing it is safe —
     * neither side can change theirs anymore — so it posts the
     * reveal. A salt stored before a commit that never landed is
     * reused, never replaced, so the commitment always matches
     * what this phone will reveal. Returns true when it posted,
     * so the caller leaves the finish record for the next refresh.
     */
    private suspend fun maybeCrazyEightsDuties(id: Identity, game: FoldedGame): Boolean {
        val ce = game.crazyEights ?: return false
        if (ce.cheatSeat != null) return false
        val mySeat = game.players.indexOfFirst { it.equals(id.memberHex(), ignoreCase = true) }
        if (mySeat < 0) return false
        if (ce.commits[mySeat] == null) {
            val familyId = host.family()?.id ?: return false
            val salt = crazySalt(game.gameIdHex) ?: ByteArray(32).also { fresh ->
                java.security.SecureRandom().nextBytes(fresh)
                val stored = eightsPrefs().edit()
                    .putString(FamilyStateManifest.crazySaltKey(familyId, game.gameIdHex), Hex.encode(fresh))
                    .commit()
                check(stored) { "Couldn't keep this phone's half of the shuffle." }
            }
            val hash = CrazyEights.saltCommitment(Hex.decode(game.gameIdHex), id.memberPubkey, salt)
            postGameRecord(game, "move", CrazyEights.encodeCommit(hash))
            return true
        }
        if (ce.commits.any { it == null }) return false
        if (ce.salts[mySeat] != null) return false
        val salt = crazySalt(game.gameIdHex) ?: return false
        postGameRecord(game, "move", CrazyEights.encodeReveal(salt))
        return true
    }

    private fun setOut(gameKind: String, opponent: NodeUser) = runSetOut(gameKindTitle(gameKind)) {
        val id = host.signedIn()
        // One live match per kind against the same player:
        // if one is already on the table, go back to it
        // instead of setting out a second one.
        refreshNow()
        val meHex = Hex.encode(id.memberPubkey)
        val existing = state.games.firstOrNull {
            !it.finished && it.gameKind == gameKind && it.players.size == 2 &&
                it.players.map { p -> p.lowercase() }.toSet() ==
                    setOf(meHex.lowercase(), opponent.pubkeyHex.lowercase())
        }
        if (existing != null) {
            host.update { it.copy(openGameIdHex = existing.gameIdHex, screen = Screen.GAME_MATCH) }
            startPolling()
            return@runSetOut
        }
        val gameId = Crypto.randomBytes(16)
        val record = GameRecord(
            gameId = gameId,
            seq = 0L,
            kind = "setout",
            gameKind = gameKind,
            players = listOf(id.memberPubkey, Hex.decode(opponent.pubkeyHex)),
            createdAt = System.currentTimeMillis() / 1000,
        )
        host.client().submitContent(id, Games.buildRecordEnvelope(id, record))
        host.update { it.copy(openGameIdHex = Hex.encode(gameId), screen = Screen.GAME_MATCH) }
        startPolling()
        refreshNow()
    }

    fun makeGameMove(game: FoldedGame, path: List<Int>) = host.run {
        postGameRecord(game, "move", Checkers.encodeMove(path))
        refreshNow()
    }

    fun makeChessMove(game: FoldedGame, move: Chess.Move) = host.run {
        postGameRecord(game, "move", Chess.encodeMove(move))
        refreshNow()
    }

    fun makeConnectFourMove(game: FoldedGame, column: Int) = host.run {
        postGameRecord(game, "move", ConnectFour.encodeMove(column))
        refreshNow()
    }

    fun makeDominoMove(game: FoldedGame, move: Dominoes.Move) = host.run {
        postGameRecord(game, "move", Dominoes.encodeMove(move))
        refreshNow()
    }

    fun makeBackgammonMove(game: FoldedGame, move: Backgammon.Move) = host.run {
        postGameRecord(game, "move", Backgammon.encodeMove(move))
        refreshNow()
    }

    fun endBackgammonTurn(game: FoldedGame) = host.run {
        postGameRecord(game, "move", Backgammon.encodeEndTurn())
        refreshNow()
    }

    // ---- Battleship local fleets and automatic answers ----

    private fun battleshipPrefs() =
        host.app.getSharedPreferences(FamilyStateManifest.BATTLESHIP_PREFS, Context.MODE_PRIVATE)

    /** The fleet and salt live only on this phone, under the owning
     *  family and game id (manifest keys), until the end-of-game
     *  reveal. Pre-manifest global keys are adopted on this read. */
    fun battleshipLocalFleet(gameIdHex: String): Pair<ByteArray, List<Battleship.Ship>>? {
        val familyId = host.family()?.id ?: return null
        val prefs = battleshipPrefs()
        val saltHex = FamilyStateManifest.namespacedOrAdoptLegacy(
            prefs,
            FamilyStateManifest.battleshipSaltKey(familyId, gameIdHex),
            FamilyStateManifest.legacyBattleshipSaltKey(gameIdHex),
        ) ?: return null
        val fleetHex = FamilyStateManifest.namespacedOrAdoptLegacy(
            prefs,
            FamilyStateManifest.battleshipFleetKey(familyId, gameIdHex),
            FamilyStateManifest.legacyBattleshipFleetKey(gameIdHex),
        ) ?: return null
        val fleet = Battleship.decodeFleet(Hex.decode(fleetHex)) ?: return null
        return Hex.decode(saltHex) to fleet
    }

    fun saveBattleshipLocal(
        gameIdHex: String,
        salt: ByteArray,
        fleet: List<Battleship.Ship>,
    ) {
        val familyId = host.family()?.id ?: return
        battleshipPrefs().edit()
            .putString(FamilyStateManifest.battleshipSaltKey(familyId, gameIdHex), Hex.encode(salt))
            .putString(FamilyStateManifest.battleshipFleetKey(familyId, gameIdHex), Hex.encode(Battleship.fleetBytes(fleet)))
            .apply()
    }

    /** Commit the drafted fleet: store it locally, then post
     *  the commitment hash as a game action. */
    fun commitBattleship(
        game: FoldedGame,
        salt: ByteArray,
        fleet: List<Battleship.Ship>,
    ) = host.run {
        val id = host.signedIn()
        saveBattleshipLocal(game.gameIdHex, salt, fleet)
        val hash = Battleship.commitment(
            Hex.decode(game.gameIdHex), id.memberPubkey, salt, fleet,
        )
        postGameRecord(game, "move", Battleship.encodeCommit(hash))
        refreshNow()
    }

    fun shootBattleship(game: FoldedGame, cell: Int) = host.run {
        postGameRecord(game, "move", Battleship.encodeShot(cell))
        refreshNow()
    }

    /**
     * When a shot is waiting on me, my phone answers it
     * truthfully from the local fleet — by construction it
     * cannot lie, and the reveal would catch it if it did.
     * When the game is decided, my phone reveals its fleet
     * so the answers can be checked. Returns true when it
     * posted a record — the caller then leaves the finish
     * record for the next refresh, so two posts never spend
     * the same seq.
     */
    private suspend fun maybeBattleshipDuties(game: FoldedGame): Boolean {
        val bs = game.battleship ?: return false
        val meHex = host.identity()?.memberHex() ?: return false
        val mySeat = game.players.indexOfFirst { it.equals(meHex, ignoreCase = true) }
        if (mySeat < 0) return false
        val local = battleshipLocalFleet(game.gameIdHex) ?: return false
        val pending = bs.pendingShot
        if (pending != null && pending.first != mySeat) {
            val priorHits = bs.shotsBy[pending.first]
                .filter { (it.result ?: 0) > 0 }
                .map { it.cell }
                .toSet()
            val truth = Battleship.trueResult(local.second, pending.second.cell, priorHits)
            postGameRecord(
                game, "move",
                Battleship.encodeAnswer(pending.second.cell, truth.first, truth.second),
            )
            return true
        }
        val decided = game.finished || game.decidedWinnerHex != null
        if (decided && bs.commits[mySeat] != null && bs.reveals[mySeat] == null) {
            postGameRecord(
                game, "move",
                Battleship.encodeReveal(local.first, local.second),
            )
            return true
        }
        return false
    }

    fun resignGame(game: FoldedGame) = host.run {
        postGameRecord(game, "resign", ByteArray(0))
        refreshNow()
    }

    /** One tap, one line: while one is on its way another tap does nothing; the words stay on failure. */
    fun sendGameChat(gameIdHex: String, text: String, onSent: () -> Unit = {}) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || state.isSendingGameChat) return
        host.update { it.copy(isSendingGameChat = true, error = null) }
        host.request(always = { host.update { it.copy(isSendingGameChat = false) } }) { id -> withContext(Dispatchers.IO) { sendGameChatLine(id, gameIdHex, trimmed, onSent) } }
    }

    private suspend fun sendGameChatLine(id: win.tinyweb.wire.Identity, gameIdHex: String, trimmed: String, onSent: () -> Unit) {
        val chat = GameChat(
            gameId = Hex.decode(gameIdHex),
            chatId = Crypto.randomBytes(16),
            createdAt = System.currentTimeMillis() / 1000,
            text = trimmed,
        )
        host.client().submitContent(id, Games.buildChatEnvelope(id, chat))
        onSent()
        refreshNow()
    }
}

/**
 * The plain-words set-out failure for [gameName], mirroring iOS
 * `surfaceSetOutError` (AppModel.swift): the known friendly lines
 * become a short reason, anything else keeps its first line with
 * the trailing full stop dropped and the first letter lowered.
 */
internal fun setOutErrorMessage(error: Throwable, gameName: String): String {
    val friendly = HumanError.forThrowable(error)
    val reason = when (friendly) {
        HumanError.BOX_NOT_ANSWERING -> "the box didn't answer"
        HumanError.NO_CONNECTION -> "the family box can't be reached"
        HumanError.NOT_A_MEMBER -> "this phone isn't part of the family yet"
        HumanError.SOMETHING_WRONG -> "something went wrong"
        else -> {
            var text = friendly
            while (text.endsWith(".")) text = text.dropLast(1)
            if (text.isNotEmpty()) text = text.first().lowercase() + text.drop(1)
            text
        }
    }
    return "$gameName didn't set out — $reason."
}
