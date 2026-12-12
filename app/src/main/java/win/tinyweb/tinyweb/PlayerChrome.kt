package win.tinyweb.tinyweb

/**
 * Watch player slice 1 (Jellyfin-style chrome): pure view-local
 * helpers mirroring iOS PlayerChrome.swift — the chrome visibility /
 * lock reducer and the captions/audio track-menu model. No Compose,
 * no player: unit-testable on the JVM.
 */

/** View-local chrome state: visibility, lock mode, chat overlay, auto-hide clock. */
data class PlayerChromeState(
    val isLocked: Boolean = false,
    val isChromeVisible: Boolean = true,
    val isChatOpen: Boolean = false,
    val lastInteractionMs: Long = 0L,
) {
    fun noteInteraction(nowMs: Long): PlayerChromeState =
        copy(lastInteractionMs = nowMs, isChromeVisible = if (isLocked) isChromeVisible else true)

    fun toggleChrome(): PlayerChromeState =
        if (isLocked) this else copy(isChromeVisible = !isChromeVisible)

    fun setLocked(locked: Boolean, nowMs: Long): PlayerChromeState =
        copy(
            isLocked = locked,
            isChromeVisible = !locked,
            lastInteractionMs = if (locked) lastInteractionMs else nowMs,
        )

    fun setChatOpen(open: Boolean, nowMs: Long): PlayerChromeState =
        copy(isChatOpen = open, lastInteractionMs = nowMs, isChromeVisible = if (isLocked) isChromeVisible else true)

    /**
     * Chrome fades only while playing, unlocked, chat closed and not
     * scrubbing, after [AUTO_HIDE_DELAY_MS] without interaction.
     * Paused / standing-by chrome never auto-hides (callers pass
     * isPlaying == false for those states).
     */
    fun shouldAutoHide(isPlaying: Boolean, isSeeking: Boolean, nowMs: Long): Boolean {
        if (!isChromeVisible || !isPlaying || isLocked || isChatOpen || isSeeking) return false
        return nowMs - lastInteractionMs >= AUTO_HIDE_DELAY_MS
    }

    companion object {
        /** Seconds of no interaction before chrome fades while playing. */
        const val AUTO_HIDE_DELAY_MS: Long = 4_000L
    }
}

enum class TrackMenuKind { CAPTIONS, AUDIO }

/** One row of a captions/audio menu. optionIndex == null is the captions-only "Off" row. */
data class TrackMenuEntry(
    val title: String,
    val isSelected: Boolean,
    val optionIndex: Int?,
)

/** Builds menu rows from track display names and maps a chosen row back to an option index. */
object TrackMenuModel {
    fun entries(kind: TrackMenuKind, optionNames: List<String>, selectedIndex: Int?): List<TrackMenuEntry> {
        val rows = mutableListOf<TrackMenuEntry>()
        if (kind == TrackMenuKind.CAPTIONS) {
            rows += TrackMenuEntry(title = "Off", isSelected = selectedIndex == null, optionIndex = null)
        }
        optionNames.forEachIndexed { index, name ->
            rows += TrackMenuEntry(title = name, isSelected = selectedIndex == index, optionIndex = index)
        }
        return rows
    }

    /** The option index to select for [entry]; null means "select nothing" (captions Off). */
    fun selection(entry: TrackMenuEntry): Int? = entry.optionIndex
}

/**
 * Start offset (in dp) of the seek-bar thumb: centred on the played
 * fraction of the track, but never negative. At position 0 the raw
 * centred offset is -7 dp, and Compose padding must be non-negative,
 * so the unclamped value throws on the player's first composition.
 */
fun seekThumbStartDp(trackWidthDp: Float, fraction: Float): Float =
    (trackWidthDp * fraction.coerceIn(0f, 1f) - 7f).coerceAtLeast(0f)

/**
 * Position label mirroring iOS formatTVPosition (WatchViews.swift):
 * h:mm:ss at or past an hour, m:ss below it.
 */
fun formatTvPosition(totalSeconds: Long): String {
    val s = totalSeconds.coerceAtLeast(0L)
    if (s >= 3600) {
        return "${s / 3600}:${((s % 3600) / 60).toString().padStart(2, '0')}:${(s % 60).toString().padStart(2, '0')}"
    }
    return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
}

/** TV status word for the card header and player top bar (iOS: Standing by / Playing / Paused). */
fun tvStatusLabel(standingBy: Boolean, status: String): String =
    when { standingBy -> "Standing by"; status == "playing" -> "Playing"; else -> "Paused" }

/** iOS TV.standingByText: "Standing by — Goldilocks finished", plain "Standing by" without a title. */
fun tvStandingByText(itemTitle: String?): String =
    if (itemTitle.isNullOrEmpty()) "Standing by" else "Standing by — $itemTitle finished"

/** Picker/shelf subtitle (iOS TVLibraryRow): episode show/season/episode, else "Movie". */
fun watchItemSubtitle(kind: String, showTitle: String, season: Int, episode: Int): String =
    if (kind == "episode") "$showTitle · S$season E$episode" else "Movie"

/** Player top-bar episode line (iOS: show · S<season> · E<episode>). */
fun watchEpisodeLine(showTitle: String, season: Int, episode: Int): String =
    "$showTitle · S$season · E$episode"

/**
 * One couch-chat line's text, mirroring iOS TV.chatDisplayText:
 * a remote request reads "<name> asked for the remote"; anything
 * else is the line's own text (the sender name is shown separately).
 */
fun couchChatDisplayText(kind: String, text: String, senderName: String): String =
    if (kind == "remote_request") "$senderName asked for the remote" else text

/** "-m:ss" remaining label for the seek row's right side. */
fun formatTvRemaining(positionSeconds: Long, runtimeSeconds: Long): String =
    "-" + formatTvPosition(runtimeSeconds - positionSeconds.coerceIn(0L, maxOf(runtimeSeconds, 0L)))
