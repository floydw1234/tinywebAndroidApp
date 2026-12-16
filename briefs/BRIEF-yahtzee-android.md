# Brief: Android Yahtzee (mirror iPhone, which is merged to iOS main a54d654)

Backlog: yahtzee-android. Work ONLY in ~/wt-yahtzee-android (branch
wt-yahtzee-android, off Android main 2d915f1 in ~/tinyweb-android).
Mirror iPhone where it exists; the BOX is ground truth where it does
not. Do NOT merge, do NOT install, no APK install, no Mac simulator,
never touch floyd/prod.

## Read first

1. Bench Yahtzee implementation: ~/TinywebRust webui on branch
   origin/feat/yahtzee-webui (commit 49853a2) — webui/src/utils/games.ts
   Yahtzee section (engine, wire v1, foldYahtzee) and
   webui/src/utils/yahtzee.test.ts (19 tests).
2. iPhone implementation (the reference for layout, room contents and
   wording — mirror it, do not design from memory): spark iOS checkout
   ~/tinywebIosApp at a54d654 "Add Yahtzee to the iPhone game room,
   mirroring the bench":
   - TinyWeb/Protocol/Yahtzee.swift — engine + wire v1 + YahtzeeState fold
   - TinyWeb/Protocol/GameFold.swift — yahtzee dispatch, decided winner/draw
   - TinyWeb/UI/YahtzeeBoardView.swift — dice, holds, score choices, cards
   - TinyWeb/UI/GameViews.swift — shelf tile, picker, gameKindTitle, match
   - TinyWeb/UI/AppModel.swift — setOutYahtzee / rollYahtzee / scoreYahtzee
   - TinyWebTests/YahtzeeTests.swift — the cases to port

## ROUTES (copied verbatim from the box parser ~/TinywebRust/rust/src/api.rs game/Yahtzee rows)

Yahtzee has no dedicated HTTP route: it rides the generic game chain.
The rows below are copied verbatim from ~/TinywebRust/rust/src/api.rs
(route table, dispatch and pin test) and ~/TinywebRust/rust/src/games.rs
(content types). Line numbers are from the checkout read Dec 15.

Route enum (api.rs, Route::Games / Route::GameChat docs):

```
    /// `GET /games` — every game record held (the game-room tables).
    Games,
    /// `GET /game-chat` — match-chat lines for one game.
    GameChat,
```

Dispatch (api.rs route()):

```
        "/content/submit" => Route::ContentSubmit,
        "/games" => Route::Games,
        "/game-chat" => Route::GameChat,
```

Content types (games.rs:35,38; pinned in api.rs games_content_types_and_routes_pin):

```
pub const CONTENT_GAME_RECORD: u32 = 174;
pub const CONTENT_GAME_CHAT: u32 = 175;
        assert_eq!(crate::games::CONTENT_GAME_RECORD, 174);
        assert_eq!(crate::games::CONTENT_GAME_CHAT, 175);
        assert_eq!(route("/games"), Route::Games);
        assert_eq!(route("/game-chat"), Route::GameChat);
```

Handlers (api.rs handle_games / handle_game_chat docs, verbatim):

```
/// `GET /games` — every game record held, grouped by game
/// and ordered by seq: the tables in the game room. Games
/// are the family's business, visible inside the house, so
/// any enrolled member reads the whole set and replays the
/// chains locally. Submission is `POST /content/submit`
/// (content type 174).
```

```
/// `GET /game-chat?game=<hex>&since=<unix seconds>` —
/// match-chat lines for one game with `created_at > since`,
/// oldest first. Any enrolled member may read a game's chat
/// (spectating from the doorway is part of the house).
/// Submission is `POST /content/submit` (content type 175).
```

Reply shapes (api.rs game_record_json / handle_game_chat, verbatim
field names): GET /games returns {"records": [...], "count": n} where
each record is {game_id, seq, kind, game_kind, actor_member_pubkey,
actor_device_pubkey, players, payload, created_at} (hex strings);
GET /game-chat returns {"lines": [{chat_id, member_pubkey, text,
created_at}], "count": n}. Submission is POST /content/submit with a
signed type-174 GameRecord envelope (TWGAME digest) or type-175
GameChat envelope (TWGCHAT digest); the box verifies both signatures,
enrollment, and the chain rule (one setout per game, next seq only,
players only) in games.rs verify_game_record_envelope /
verify_game_chat_envelope. game_kind for this game is "yahtzee"
(bench YAHTZEE_GAME_KIND / iOS Yahtzee.gameKind).

## Scope

Android Yahtzee mirroring iPhone: wire records + game-room UI + live
play against the same box contract.

1. Wire (wire/src/main/kotlin/win/tinyweb/wire/Yahtzee.kt): port the
   bench/iOS engine field-for-field — wire v1 ([0x01,1,holdMask,d1..d5]
   roll 8B, [0x01,2,categoryId] score 3B, no claimed score, always
   recomputed), full standard scoring, upper bonus 35@63, joker /
   bonus-chip (+100) rules, chain validation (turn order, 3-roll limit,
   held dice, used category, joker MUST-upper, nothing after finish),
   winner/tie derivation. YahtzeeState mirrors iOS YahtzeeState
   (scorecards, bonusChips, scoresCompleted, rollsUsed, currentDice,
   currentSeat, totals, winnerSeats, invalidReasons).
2. GameFold: add the yahtzee fold (setout game_kind "yahtzee" ->
   YahtzeeState), applyMove per move record, resign/finish handling,
   decided winner/draw from winnerSeats, seatToMove from currentSeat —
   exactly as iOS GameFold.swift does.
3. App: AppViewModel setOutYahtzee (2-6 seats, me first then picks in
   pick order), rollYahtzee, scoreYahtzee via postGameRecord;
   gameKindTitle "yahtzee" -> "Yahtzee"; Game Room shelf tile
   ("yahtzee", "Yahtzee", "2–6 players · 20 min" — iOS shelfTiles) with
   the iOS picker wording ("Who's rolling? Pick at least one other
   player — up to six can sit at the table.", "Start Yahtzee"); match
   board mirroring YahtzeeBoardView (turn line, dice with Held toggles,
   "Roll dice"/"Roll again", "Tap dice to hold them, then roll again.",
   "Score this roll" with joker-blocked note "Joker: score the matching
   upper box", scorecards with Upper bonus / Yahtzee bonus chips /
   Total, winner/tie/resigned lines, "This game did not fold — the
   scorecards are lost, but the company is still good.").
4. Tests: port TinyWebTests/YahtzeeTests.swift to
   wire/src/test/kotlin/win/tinyweb/wire/YahtzeeTest.kt (wire encoding,
   category scoring, upper bonus 63, joker/bonus, chain validation,
   scripted 2-player replay to known totals 170/270, fold parity).
   Update GameRoomRedesignTest shelf/runSetOut counts for the new tile.
5. Run gradle wire+app tests (:wire:test :app:testDebugUnitTest) +
   :app:assembleDebug in the foreground; record exact counts.

## Rules

- Field names, payload bytes, digest inputs and version numbers come
  from games.rs / api.rs and the iOS writers — read them, do not guess.
- No merge, no push, no APK install, no Mac simulator, never touch
  floyd/prod. Commits on branch wt-yahtzee-android only.
- Write ~/worker-logs/yahtzee-android-report.md with commits, tests,
  contract check result, what is NOT live-proven, then touch
  /tmp/yahtzee-android.done ONLY when verified complete.
