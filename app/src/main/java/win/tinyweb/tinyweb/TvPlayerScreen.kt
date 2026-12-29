package win.tinyweb.tinyweb

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import win.tinyweb.wire.Capability
import win.tinyweb.wire.TvMath
import win.tinyweb.wire.WatchItem
import win.tinyweb.wire.WatchMath

private fun formatPlaybackRate(rate: Double): String =
    if (rate == kotlin.math.floor(rate)) "%.0f".format(rate) else rate.toString()

private fun applyTvPlaybackSpeed(
    player: androidx.media3.exoplayer.ExoPlayer,
    tv: win.tinyweb.wire.TvStateRow,
    standingBy: Boolean,
) {
    val speed = TvMath.playbackRateEffective(tv.playbackRate).toFloat()
    player.setPlaybackSpeed(if (tv.status == "playing" && !standingBy) speed else 1f)
}

private fun Context.findActivity(): Activity? {
    var ctx: Context? = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

/** One picker/shelf row: poster, progress bar + remaining time, Watched mark. */
@Composable
fun WatchPickerRow(s: UiState, item: WatchItem, onClick: (() -> Unit)?, contentColor: Color = Color.White) {
    val progress = s.watchProgress[item.itemIdHex.lowercase()]
    val watched = progress != null && (progress.watched || WatchMath.isWatched(progress.positionSeconds, item.runtimeSeconds, 0L))
    val showProgress = progress != null && !watched && progress.positionSeconds > 0 && item.runtimeSeconds > 0
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable { onClick() } else Modifier).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val poster = s.posters[item.posterBlobHex.lowercase()]
        Box(Modifier.size(width = 44.dp, height = 66.dp).clip(RoundedCornerShape(6.dp)).background(contentColor.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
            if (poster != null) {
                Image(poster.asImageBitmap(), contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Icon(if (item.kind == "episode") Icons.Filled.Tv else Icons.Filled.Movie, contentDescription = null, tint = contentColor.copy(alpha = 0.7f))
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(item.title, fontWeight = FontWeight.SemiBold, color = contentColor, maxLines = 2)
            Text(
                watchItemSubtitle(item.kind, item.showTitle, item.season, item.episode),
                style = MaterialTheme.typography.bodySmall, color = contentColor.copy(alpha = 0.7f),
            )
            if (watched) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = contentColor.copy(alpha = 0.7f), modifier = Modifier.size(14.dp))
                    Text("Watched", style = MaterialTheme.typography.bodySmall, color = contentColor.copy(alpha = 0.7f))
                }
            } else if (showProgress && progress != null) {
                Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(contentColor.copy(alpha = 0.25f))) {
                    Box(
                        Modifier.fillMaxWidth(WatchMath.progressFraction(progress.positionSeconds, item.runtimeSeconds, 0L))
                            .height(4.dp).clip(CircleShape).background(contentColor),
                    )
                }
                Text(
                    "${formatTvPosition(item.runtimeSeconds - minOf(progress.positionSeconds, item.runtimeSeconds))} left",
                    style = MaterialTheme.typography.bodySmall, color = contentColor.copy(alpha = 0.7f),
                )
            }
        }
        Icon(Icons.Filled.PlayCircle, contentDescription = null, tint = contentColor)
    }
}

/** One transport button: a 52dp glass circle, icon only (iOS shows no text label under it). */
@Composable
private fun PlayerRoundButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit, enabled: Boolean = true, size: androidx.compose.ui.unit.Dp = 52.dp) {
    FilledIconButton(
        onClick = onClick, enabled = enabled, modifier = Modifier.size(size),
        colors = IconButtonDefaults.filledIconButtonColors(
            containerColor = Color.White.copy(alpha = 0.18f), contentColor = Color.White,
            disabledContainerColor = Color.White.copy(alpha = 0.08f), disabledContentColor = Color.White.copy(alpha = 0.4f),
        ),
    ) { Icon(icon, contentDescription = label, modifier = Modifier.size(26.dp)) }
}

/** A 36dp glass-circle chrome button, as in the iOS top bar. */
@Composable
private fun ChromeRoundButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    FilledIconButton(
        onClick = onClick, modifier = Modifier.size(36.dp),
        colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color.White.copy(alpha = 0.18f), contentColor = Color.White),
    ) { Icon(icon, contentDescription = label, modifier = Modifier.size(20.dp)) }
}

/** A glass pill with an icon and a few words. */
@Composable
private fun ChromePill(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.18f)).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = Color.White)
    }
}

/** Capsule seek track: buffered segment behind, played segment + thumb, one publish on release. */
@Composable
private fun CapsuleSeekBar(
    valueSeconds: Double,
    runtimeSeconds: Double,
    bufferedSeconds: Double,
    enabled: Boolean,
    onScrubbing: (Double) -> Unit,
    onScrubFinished: (Double) -> Unit,
) {
    val runtime = if (runtimeSeconds.isFinite() && runtimeSeconds > 0) runtimeSeconds else 1.0
    val fraction = (valueSeconds / runtime).coerceIn(0.0, 1.0).toFloat()
    val bufferedFraction = (bufferedSeconds / runtime).coerceIn(0.0, 1.0).toFloat()
    BoxWithConstraints(Modifier.fillMaxWidth().height(28.dp), contentAlignment = Alignment.CenterStart) {
        val widthPx = constraints.maxWidth.toFloat()
        fun targetFor(x: Float): Double = ((x / widthPx).coerceIn(0f, 1f) * runtime)
        Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.18f)))
        Box(Modifier.fillMaxWidth(bufferedFraction).height(6.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.4f)))
        Box(Modifier.fillMaxWidth(fraction).height(6.dp).clip(CircleShape).background(Color.White))
        Box(
            Modifier.padding(start = seekThumbStartDp(maxWidth.value, fraction).dp).size(14.dp).clip(CircleShape)
                .background(if (enabled) Color.White else Color.White.copy(alpha = 0.5f)),
        )
        if (enabled) {
            var lastTarget by remember { mutableStateOf(valueSeconds) }
            Box(
                Modifier.fillMaxSize()
                    .pointerInput(runtime) {
                        detectTapGestures { offset -> onScrubFinished(targetFor(offset.x)) }
                    }
                    .pointerInput(runtime) {
                        detectHorizontalDragGestures(
                            onDragStart = { offset -> lastTarget = targetFor(offset.x); onScrubbing(lastTarget) },
                            onDragEnd = { onScrubFinished(lastTarget) },
                            onHorizontalDrag = { change, _ -> lastTarget = targetFor(change.position.x); onScrubbing(lastTarget) },
                        )
                    },
            )
        }
    }
}

private class TrackOption(val group: androidx.media3.common.TrackGroup, val indexInGroup: Int, val name: String)

private fun trackOptions(player: androidx.media3.exoplayer.ExoPlayer, type: Int): Pair<List<TrackOption>, Int?> {
    val options = mutableListOf<TrackOption>()
    var selected: Int? = null
    for (group in player.currentTracks.groups) {
        if (group.type != type) continue
        for (i in 0 until group.length) {
            val format = group.getTrackFormat(i)
            val name = format.label ?: format.language ?: "Track ${options.size + 1}"
            if (group.isTrackSelected(i)) selected = options.size
            options += TrackOption(group.mediaTrackGroup, i, name)
        }
    }
    return options to selected
}

private fun applyTrackSelection(player: androidx.media3.exoplayer.ExoPlayer, type: Int, options: List<TrackOption>, selectedIndex: Int?) {
    val builder = player.trackSelectionParameters.buildUpon()
    if (selectedIndex == null) {
        builder.setTrackTypeDisabled(type, true)
    } else {
        val option = options.getOrNull(selectedIndex) ?: return
        builder.setTrackTypeDisabled(type, false)
        builder.setOverrideForType(androidx.media3.common.TrackSelectionOverride(option.group, option.indexInGroup))
    }
    player.trackSelectionParameters = builder.build()
}

/**
 * Synced TV player with Jellyfin-style chrome over a control-less
 * ExoPlayer surface. All transport goes through the existing
 * AppViewModel funnels; track selection, volume and brightness are
 * per-device and never published.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun TvPlayerScreen(vm: AppViewModel, s: UiState) {
    val item = s.tvPlayerItem
    val tv = s.tvState
    if (item == null || tv == null || !tv.isOn) {
        Column(Modifier.fillMaxSize().background(Color.Black).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { vm.goBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White) }
                Text(AppTab.GAMES.title, style = MaterialTheme.typography.titleLarge, color = Color.White)
            }
            Text("The TV is off.", color = Color.White)
        }
        return
    }
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val scope = rememberCoroutineScope()
    val player = remember(item.itemIdHex) { androidx.media3.exoplayer.ExoPlayer.Builder(context).build() }
    var joined by remember(item.itemIdHex) { mutableStateOf(false) }
    var lastProgressSaveSeconds by remember(item.itemIdHex) { mutableStateOf(0L) }
    val latestJoined = androidx.compose.runtime.rememberUpdatedState(joined)
    var chrome by remember(item.itemIdHex) { mutableStateOf(PlayerChromeState(lastInteractionMs = System.currentTimeMillis())) }
    var isSeeking by remember { mutableStateOf(false) }
    var isScrubbing by remember { mutableStateOf(false) }
    var seekSeconds by remember { mutableStateOf(0.0) }
    var bufferedSeconds by remember { mutableStateOf(0.0) }
    var trackTick by remember { mutableStateOf(0) }
    var skipFlash by remember { mutableStateOf<String?>(null) }
    var skipFlashForward by remember { mutableStateOf(true) }
    var levelLabel by remember { mutableStateOf<String?>(null) }
    var levelValue by remember { mutableStateOf(0f) }
    var showUnlocked by remember { mutableStateOf(false) }
    var showPicker by remember { mutableStateOf(false) }
    var captionsOpen by remember { mutableStateOf(false) }
    var audioOpen by remember { mutableStateOf(false) }
    var speedOpen by remember { mutableStateOf(false) }
    var overflowOpen by remember { mutableStateOf(false) }
    var chatText by remember { mutableStateOf("") }
    var gestureSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }

    val meHex = s.identity?.memberHex() ?: ""
    val meDevice = s.identity?.deviceHex() ?: ""
    val iHoldRemote = TvMath.isRemoteHolder(tv, meHex, meDevice)
    val runtimeSeconds = maxOf(item.runtimeSeconds, 1L)
    val runtimeDouble = runtimeSeconds.toDouble()
    val names = remember(s.members) { s.members.associate { it.pubkeyHex.lowercase() to it.username } }
    fun nameOf(hex: String) = names[hex.lowercase()] ?: hex.take(8)
    fun note() { chrome = chrome.noteInteraction(System.currentTimeMillis()) }

    // Load the stream-token URL; joining syncs to the live position once ready.
    LaunchedEffect(player, s.tvPlayerUrl) {
        val url = s.tvPlayerUrl ?: return@LaunchedEffect
        joined = false
        player.setMediaItem(androidx.media3.common.MediaItem.fromUri(url))
        player.prepare()
    }
    DisposableEffect(player) {
        val listener = object : androidx.media3.common.Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == androidx.media3.common.Player.STATE_READY && !joined) {
                    joined = true
                    trackTick++
                    val cur = s.tvState ?: tv
                    val live = TvMath.displayPositionSeconds(cur, item.runtimeSeconds, System.currentTimeMillis() / 1000)
                    val standingByNow = TvMath.isStandingBy(cur, item.runtimeSeconds, System.currentTimeMillis() / 1000)
                    player.seekTo(live * 1000)
                    applyTvPlaybackSpeed(player, cur, standingByNow)
                    player.playWhenReady = cur.status == "playing" && !standingByNow
                }
                if (state == androidx.media3.common.Player.STATE_ENDED) {
                    player.pause()
                    vm.watch.loadTv()
                }
            }

            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) { trackTick++ }
        }
        player.addListener(listener)
        onDispose {
            // Stop/close saves progress (167), but only once the resume
            // seek has landed — an early save at ~0 must never overwrite it.
            if (latestJoined.value) {
                vm.watch.saveWatchProgress(item, player.currentPosition.coerceAtLeast(0L) / 1000, player.duration.coerceAtLeast(0L) / 1000)
            }
            player.removeListener(listener); player.release()
        }
    }
    // Follow holder publishes: play/pause, standing-by park. Holder never follows itself.
    LaunchedEffect(player, tv.updatedAt, tv.status, tv.playbackRate, tv.itemIdHex, joined) {
        if (joined) {
            val standingByNow = TvMath.isStandingBy(tv, item.runtimeSeconds, System.currentTimeMillis() / 1000)
            applyTvPlaybackSpeed(player, tv, standingByNow)
            if (!iHoldRemote) {
                if (standingByNow && player.isPlaying) player.pause()
                else if (tv.status == "paused" && player.isPlaying) player.pause()
                else if (tv.status == "playing" && !standingByNow && !player.isPlaying) player.play()
            }
        }
    }
    // 2s drift-correction loop for followers.
    LaunchedEffect(player) {
        while (true) {
            delay(2000)
            val cur = vm.state.value.tvState ?: continue
            if (!joined || iHoldRemote) continue
            if (cur.status == "playing") {
                val nowSec = System.currentTimeMillis() / 1000
                if (TvMath.isStandingBy(cur, item.runtimeSeconds, nowSec)) {
                    if (player.isPlaying) player.pause()
                    continue
                }
                val live = TvMath.livePositionSeconds(cur, nowSec)
                val local = player.currentPosition / 1000
                if (TvMath.shouldResync(local, live)) player.seekTo(live * 1000)
            }
        }
    }
    // Position/buffered ticker for the seek row.
    LaunchedEffect(player) {
        while (true) {
            if (!isSeeking && !isScrubbing) seekSeconds = player.currentPosition.coerceAtLeast(0L) / 1000.0
            bufferedSeconds = player.bufferedPosition.coerceAtLeast(0L) / 1000.0
            // Periodic progress save (167) while playing, at the iOS interval.
            val nowSeconds = System.currentTimeMillis() / 1000
            if (joined && player.isPlaying && WatchMath.isProgressSaveDue(lastProgressSaveSeconds, nowSeconds)) {
                lastProgressSaveSeconds = nowSeconds
                vm.watch.saveWatchProgress(item, player.currentPosition.coerceAtLeast(0L) / 1000, player.duration.coerceAtLeast(0L) / 1000)
            }
            delay(500)
        }
    }
    // One-shot notice clears itself.
    LaunchedEffect(s.tvNotice) {
        if (s.tvNotice != null) { delay(3000); vm.watch.clearTvNotice() }
    }

    val standingBy = TvMath.isStandingBy(tv, item.runtimeSeconds, System.currentTimeMillis() / 1000)
    // Auto-hide: only while playing, unlocked, chat closed, not scrubbing.
    LaunchedEffect(chrome, tv.status, standingBy, isSeeking, isScrubbing) {
        while (true) {
            delay(500)
            val playing = tv.status == "playing" && !standingBy
            if (chrome.shouldAutoHide(isPlaying = playing, isSeeking = isSeeking || isScrubbing, nowMs = System.currentTimeMillis())) {
                chrome = chrome.copy(isChromeVisible = false)
                break
            }
            if (!chrome.isChromeVisible) break
        }
    }

    fun skipBy(deltaSeconds: Long, forward: Boolean) {
        note()
        if (!iHoldRemote) {
            vm.watch.showTvNotice("Ask for the remote to control playback.")
            return
        }
        val target = TvMath.clampedSkipSeconds(player.currentPosition / 1000, deltaSeconds, runtimeSeconds)
        player.seekTo(target * 1000)
        seekSeconds = target.toDouble()
        skipFlashForward = forward
        skipFlash = if (forward) "+30s" else "−10s"
        vm.watch.tvSeekTo(target)
        scope.launch { delay(700); skipFlash = null }
    }

    fun publishSeek(targetSeconds: Double) {
        val target = TvMath.clampedSkip(targetSeconds, 0.0, runtimeDouble).toLong()
        player.seekTo(target * 1000)
        seekSeconds = target.toDouble()
        if (iHoldRemote) vm.watch.tvSeekTo(target)
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (s.tvPlayerUrl == null) {
            Text("Joining the TV…", color = Color.White, modifier = Modifier.align(Alignment.Center))
        } else {
            androidx.compose.ui.viewinterop.AndroidView(
                factory = { ctx -> androidx.media3.ui.PlayerView(ctx).apply { this.player = player; useController = false } },
                update = { view -> view.player = player },
                modifier = Modifier.fillMaxSize(),
            )
        }
        // Gesture layer (video area only; chrome controls above keep their own hits).
        Box(
            Modifier.fillMaxSize()
                .onSizeChanged { gestureSize = it }
                .pointerInput(chrome.isLocked, iHoldRemote) {
                    detectTapGestures(
                        onTap = {
                            if (!chrome.isLocked) chrome = chrome.toggleChrome()
                        },
                        onDoubleTap = { offset ->
                            if (!chrome.isLocked) {
                                note()
                                val fraction = if (gestureSize.width > 0) offset.x / gestureSize.width else 0.5f
                                when {
                                    fraction < 1f / 3f -> skipBy(-10L, forward = false)
                                    fraction > 2f / 3f -> skipBy(30L, forward = true)
                                }
                            }
                        },
                    )
                }
                .pointerInput(chrome.isLocked, iHoldRemote, runtimeDouble) {
                    var axis: Int? = null
                    var total = Offset.Zero
                    var startSeconds = 0.0
                    var startLevel = 0f
                    var levelIsVolume = true
                    detectDragGestures(
                        onDragStart = { offset ->
                            axis = null; total = Offset.Zero; startSeconds = seekSeconds
                            levelIsVolume = gestureSize.width > 0 && offset.x >= gestureSize.width / 2f
                            startLevel = if (levelIsVolume) player.volume else {
                                val b = activity?.window?.attributes?.screenBrightness ?: -1f
                                if (b >= 0f) b else 0.5f
                            }
                        },
                        onDragEnd = {
                            if (!chrome.isLocked) {
                                if (axis == 1) {
                                    isScrubbing = false
                                    if (iHoldRemote) publishSeek(seekSeconds)
                                } else if (axis == 2) {
                                    scope.launch { delay(800); levelLabel = null }
                                }
                            }
                            axis = null
                        },
                        onDragCancel = { axis = null; isScrubbing = false; levelLabel = null },
                        onDrag = { change, dragAmount ->
                            if (chrome.isLocked) return@detectDragGestures
                            note()
                            total += dragAmount
                            if (axis == null && maxOf(kotlin.math.abs(total.x), kotlin.math.abs(total.y)) > 24f) {
                                axis = if (kotlin.math.abs(total.x) >= kotlin.math.abs(total.y)) 1 else 2
                            }
                            when (axis) {
                                1 -> {
                                    if (iHoldRemote && gestureSize.width > 0) {
                                        isScrubbing = true
                                        seekSeconds = TvMath.clampedSkip(startSeconds, (total.x / gestureSize.width) * runtimeDouble, runtimeDouble)
                                    }
                                }
                                2 -> {
                                    if (gestureSize.height > 0) {
                                        val value = (startLevel + (-total.y / gestureSize.height)).coerceIn(0f, 1f)
                                        if (levelIsVolume) {
                                            player.volume = value; levelLabel = "Volume"
                                        } else {
                                            val attrs = activity?.window?.attributes
                                            if (attrs != null) {
                                                attrs.screenBrightness = value
                                                activity?.window?.attributes = attrs
                                            }
                                            levelLabel = "Brightness"
                                        }
                                        levelValue = value
                                    }
                                }
                            }
                            change.consume()
                        },
                    )
                }
                .pointerInput(chrome.isLocked, iHoldRemote) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        var sawTwoFingers = false
                        var unlocked = false
                        var stillDown = true
                        while (stillDown) {
                            val event = withTimeoutOrNull(900L) { awaitPointerEvent() }
                            if (event == null) {
                                if (chrome.isLocked && !unlocked) {
                                    unlocked = true
                                    chrome = chrome.setLocked(false, System.currentTimeMillis())
                                    showUnlocked = true
                                    scope.launch { delay(1500); showUnlocked = false }
                                }
                                // Keep waiting for the fingers to lift.
                                val upEvent = awaitPointerEvent()
                                stillDown = upEvent.changes.any { it.pressed }
                                continue
                            }
                            if (event.changes.count { it.pressed } >= 2) sawTwoFingers = true
                            stillDown = event.changes.any { it.pressed }
                        }
                        if (sawTwoFingers && !chrome.isLocked) {
                            note()
                            if (iHoldRemote) vm.watch.tvPlayPause(player.currentPosition / 1000)
                        }
                    }
                },
        )
        // Skip flash + level + unlocked indicators (non-interactive).
        if (skipFlash != null) {
            Box(
                Modifier.align(if (skipFlashForward) Alignment.CenterEnd else Alignment.CenterStart).padding(horizontal = 36.dp)
                    .size(84.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(if (skipFlashForward) Icons.Filled.Forward30 else Icons.Filled.Replay10, contentDescription = null, tint = Color.White)
                    Text(skipFlash ?: "", fontWeight = FontWeight.Bold, color = Color.White)
                }
            }
        }
        if (levelLabel != null) {
            Row(
                Modifier.align(Alignment.TopCenter).padding(top = 64.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 12.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(levelLabel ?: "", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = Color.White)
                Box(Modifier.width(110.dp).height(5.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.25f))) {
                    Box(Modifier.fillMaxWidth(levelValue).height(5.dp).clip(CircleShape).background(Color.White))
                }
            }
        }
        if (showUnlocked) {
            Text(
                "Gestures unlocked", fontWeight = FontWeight.Bold, color = Color.White,
                modifier = Modifier.align(Alignment.Center).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
        if (chrome.isLocked) {
            Icon(
                Icons.Filled.Lock, contentDescription = "Locked", tint = Color.White,
                modifier = Modifier.align(Alignment.TopEnd).padding(14.dp).size(30.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)).padding(6.dp),
            )
        }
        // Chrome overlay.
        if (chrome.isChromeVisible && !chrome.isLocked) {
            Column(Modifier.fillMaxSize()) {
                // Top bar.
                Column(Modifier.background(Color.Black.copy(alpha = 0.55f))) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ChromeRoundButton(Icons.Filled.Close, "Close") { vm.watch.closeTvPlayer() }
                        Column(Modifier.weight(1f)) {
                            Text(item.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 3)
                            if (item.kind == "episode") {
                                Text(watchEpisodeLine(item.showTitle, item.season, item.episode), style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.7f), maxLines = 3)
                            }
                            Text(
                                if (standingBy) tvStandingByText(item.title) else tvStatusLabel(standingBy, tv.status),
                                style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.7f),
                            )
                        }
                        ChromeRoundButton(Icons.Filled.Chat, "Chat") { note(); chrome = chrome.setChatOpen(!chrome.isChatOpen, System.currentTimeMillis()) }
                        ChromeRoundButton(Icons.Filled.LockOpen, "Lock gestures") { chrome = chrome.setLocked(true, System.currentTimeMillis()) }
                    }
                    // Pending remote request banner, under the top bar.
                    val pending = if (iHoldRemote) s.couchChat.lastOrNull { it.kind == "remote_request" && !it.memberHex.equals(meHex, ignoreCase = true) } else null
                    if (pending != null) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp).clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.14f)).padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("${nameOf(pending.memberHex)} asked for the remote", style = MaterialTheme.typography.bodySmall, color = Color.White, modifier = Modifier.weight(1f))
                            val requester = s.members.firstOrNull { it.pubkeyHex.equals(pending.memberHex, ignoreCase = true) }
                            if (requester != null) {
                                TextButton(onClick = { note(); vm.watch.passRemoteTo(requester) }) { Text("Pass", color = Color.White, fontWeight = FontWeight.Bold) }
                            }
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                // Bottom chrome.
                Column(
                    Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.72f)).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    s.tvNotice?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Color(0xFFFFB74D)) }
                    s.tvRefusal?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                    if (standingBy) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(tvStandingByText(item.title), fontWeight = FontWeight.SemiBold, color = Color.White, modifier = Modifier.weight(1f))
                            if (iHoldRemote) {
                                Row(
                                    Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.2f)).clickable {
                                        note(); player.seekTo(0); seekSeconds = 0.0
                                        // TV status is "playing": publishing playing at 0 via the seek funnel clears standing-by.
                                        vm.watch.tvSeekTo(0)
                                    }.padding(horizontal = 12.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Filled.Replay, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                    Text("Replay", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = Color.White)
                                }
                            }
                        }
                    }
                    // Seek row.
                    if (isSeeking || isScrubbing) {
                        Text(
                            formatTvPosition(seekSeconds.toLong()), fontWeight = FontWeight.Bold, color = Color.White,
                            modifier = Modifier.align(Alignment.CenterHorizontally).clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(formatTvPosition(seekSeconds.toLong()), style = MaterialTheme.typography.bodySmall, color = Color.White, modifier = Modifier.widthIn(min = 52.dp))
                        Box(Modifier.weight(1f)) {
                            CapsuleSeekBar(
                                valueSeconds = seekSeconds, runtimeSeconds = runtimeDouble, bufferedSeconds = bufferedSeconds,
                                enabled = iHoldRemote,
                                onScrubbing = { target -> note(); isSeeking = true; seekSeconds = target },
                                onScrubFinished = { target -> note(); isSeeking = false; publishSeek(target) },
                            )
                        }
                        Text(formatTvRemaining(seekSeconds.toLong(), runtimeSeconds), style = MaterialTheme.typography.bodySmall, color = Color.White)
                    }
                    // The playing buttons and the menus: at the two ends of
                    // one line on a phone held sideways, else one under the
                    // other. Side by side they are wider than a phone.
                    if (iHoldRemote) FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            IconButton(onClick = { skipBy(-10L, forward = false) }) { Icon(Icons.Filled.Replay10, contentDescription = "-10s", tint = Color.White, modifier = Modifier.size(30.dp)) }
                            PlayerRoundButton(
                                if (tv.status == "playing") Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                if (tv.status == "playing") "Pause" else "Play",
                                onClick = { note(); vm.watch.tvPlayPause(player.currentPosition / 1000) },
                            )
                            IconButton(onClick = { skipBy(30L, forward = true) }) { Icon(Icons.Filled.Forward30, contentDescription = "+30s", tint = Color.White, modifier = Modifier.size(30.dp)) }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val currentSpeed = TvMath.playbackRateEffective(tv.playbackRate)
                            Box {
                                TextButton(onClick = { note(); speedOpen = true }) {
                                    Text("${formatPlaybackRate(currentSpeed)}×", fontWeight = FontWeight.Bold, color = Color.White)
                                }
                                DropdownMenu(expanded = speedOpen, onDismissRequest = { speedOpen = false }) {
                                    win.tinyweb.wire.Tv.PLAYBACK_RATES.forEach { rate ->
                                        DropdownMenuItem(
                                            text = { Text("${formatPlaybackRate(rate)}×") },
                                            trailingIcon = if (rate == currentSpeed) ({ Icon(Icons.Filled.Done, contentDescription = null) }) else null,
                                            onClick = {
                                                note(); speedOpen = false
                                                vm.watch.tvSetPlaybackRate(rate)
                                            },
                                        )
                                    }
                                }
                            }
                            // Track menus (per-viewer, local only).
                            val textOptions = remember(trackTick, player) { trackOptions(player, androidx.media3.common.C.TRACK_TYPE_TEXT) }
                            val audioOptions = remember(trackTick, player) { trackOptions(player, androidx.media3.common.C.TRACK_TYPE_AUDIO) }
                            if (textOptions.first.isNotEmpty()) {
                                Box {
                                    IconButton(onClick = { note(); captionsOpen = true }) { Icon(Icons.Filled.ClosedCaption, contentDescription = "Captions", tint = Color.White) }
                                    DropdownMenu(expanded = captionsOpen, onDismissRequest = { captionsOpen = false }) {
                                        TrackMenuModel.entries(TrackMenuKind.CAPTIONS, textOptions.first.map { it.name }, textOptions.second).forEach { entry ->
                                            DropdownMenuItem(
                                                text = { Text(entry.title) },
                                                trailingIcon = if (entry.isSelected) ({ Icon(Icons.Filled.Done, contentDescription = null) }) else null,
                                                onClick = {
                                                    note(); applyTrackSelection(player, androidx.media3.common.C.TRACK_TYPE_TEXT, textOptions.first, TrackMenuModel.selection(entry))
                                                    trackTick++; captionsOpen = false
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                            if (audioOptions.first.isNotEmpty()) {
                                Box {
                                    IconButton(onClick = { note(); audioOpen = true }) { Icon(Icons.Filled.Audiotrack, contentDescription = "Audio", tint = Color.White) }
                                    DropdownMenu(expanded = audioOpen, onDismissRequest = { audioOpen = false }) {
                                        TrackMenuModel.entries(TrackMenuKind.AUDIO, audioOptions.first.map { it.name }, audioOptions.second).forEach { entry ->
                                            DropdownMenuItem(
                                                text = { Text(entry.title) },
                                                trailingIcon = if (entry.isSelected) ({ Icon(Icons.Filled.Done, contentDescription = null) }) else null,
                                                onClick = {
                                                    note(); applyTrackSelection(player, androidx.media3.common.C.TRACK_TYPE_AUDIO, audioOptions.first, TrackMenuModel.selection(entry))
                                                    trackTick++; audioOpen = false
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                            IconButton(onClick = { note(); showPicker = true }) { Icon(Icons.Filled.SwapHoriz, contentDescription = "Change what's on", tint = Color.White) }
                            Box {
                                IconButton(onClick = { note(); overflowOpen = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "More", tint = Color.White) }
                                DropdownMenu(expanded = overflowOpen, onDismissRequest = { overflowOpen = false }) {
                                    DropdownMenuItem(text = { Text("Change what's on") }, onClick = { overflowOpen = false; showPicker = true })
                                    DropdownMenuItem(
                                        text = { Text("Turn TV off") },
                                        onClick = { overflowOpen = false; vm.watch.turnOffTv() },
                                    )
                                }
                            }
                        }
                    } else {
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Remote: ${nameOf(tv.remoteMemberHex)}", style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.85f), modifier = Modifier.align(Alignment.CenterVertically))
                            if (Capability.TAKE_REMOTE in tv.can) Row(verticalAlignment = Alignment.CenterVertically) {
                                ChromePill(Icons.Filled.SwapHoriz, "Take the remote") { note(); vm.watch.takeRemote() }
                                Box {
                                    IconButton(onClick = { note(); overflowOpen = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "More", tint = Color.White) }
                                    DropdownMenu(expanded = overflowOpen, onDismissRequest = { overflowOpen = false }) {
                                        DropdownMenuItem(text = { Text("Ask for the remote") }, onClick = { overflowOpen = false; vm.watch.askForRemote() })
                                    }
                                }
                            } else {
                                ChromePill(Icons.Filled.PanTool, "Ask for the remote") { note(); vm.watch.askForRemote() }
                            }
                        }
                    }
                    // Compact couch row.
                    if (s.couchSeats.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            s.couchSeats.forEach { seat ->
                                Row(
                                    Modifier.clip(RoundedCornerShape(16.dp)).background(Color.White.copy(alpha = 0.14f)).padding(horizontal = 9.dp, vertical = 5.dp),
                                    horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(nameOf(seat.memberHex), style = MaterialTheme.typography.bodySmall, color = Color.White, modifier = Modifier.weight(1f, fill = false))
                                    if (seat.memberHex.equals(tv.remoteMemberHex, ignoreCase = true)) {
                                        Text("remote", style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.65f))
                                    }
                                    if (iHoldRemote && !seat.memberHex.equals(meHex, ignoreCase = true)) {
                                        val member = s.members.firstOrNull { it.pubkeyHex.equals(seat.memberHex, ignoreCase = true) }
                                        if (member != null) {
                                            Text(
                                                "Pass", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = Color.White,
                                                modifier = Modifier.clickable { note(); vm.watch.passRemoteTo(member) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        // Couch chat overlay sheet (video keeps playing behind it).
        if (chrome.isChatOpen && !chrome.isLocked) {
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max = 320.dp)
                    .padding(horizontal = 12.dp, vertical = 12.dp)
                    .clip(RoundedCornerShape(16.dp)).background(Color.Black.copy(alpha = 0.88f)).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Chat", fontWeight = FontWeight.SemiBold, color = Color.White, modifier = Modifier.weight(1f))
                    IconButton(onClick = { chrome = chrome.setChatOpen(false, System.currentTimeMillis()) }) {
                        Icon(Icons.Filled.Close, contentDescription = "Close chat", tint = Color.White)
                    }
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (s.couchChat.isEmpty()) Text("Nothing said yet.", style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.6f))
                    s.couchChat.forEach { line ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
                            Text(nameOf(line.memberHex), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = Color.White)
                            Text(
                                couchChatDisplayText(line.kind, line.text, nameOf(line.memberHex)),
                                style = MaterialTheme.typography.bodySmall, color = Color.White,
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        chatText, { if (it.length <= 500) chatText = it },
                        label = { Text("Say something…") },
                        modifier = Modifier.weight(1f), singleLine = true,
                    )
                    FilledIconButton(
                        onClick = { val sent = chatText; vm.watch.sendCouchChat(sent) { if (chatText == sent) chatText = "" } },
                        enabled = !s.couchChatSending && chatText.isNotBlank(), shape = CircleShape,
                    ) { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send") }
                }
            }
        }
        // "Change what's on" picker.
        if (showPicker) {
            Column(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.94f)).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { showPicker = false }) { Text("Cancel", color = Color.White) }
                    Text("Change what's on", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.weight(1f))
                }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(s.watchItems, key = { it.itemIdHex }) { pickerItem ->
                        WatchPickerRow(s, pickerItem, onClick = {
                            note(); showPicker = false; vm.watch.turnOnTv(pickerItem)
                        })
                    }
                }
            }
        }
    }
}

