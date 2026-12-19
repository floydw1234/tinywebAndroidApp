package win.tinyweb.tinyweb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import win.tinyweb.wire.Crypto
import win.tinyweb.wire.Hex
import win.tinyweb.wire.Identity
import win.tinyweb.wire.NodeClient
import win.tinyweb.wire.HumanError
import win.tinyweb.wire.CALL_LOG_TAG
import win.tinyweb.wire.Calls

/** Calls that were not answered, and the voice notes left for them. */
class MissedCallsController internal constructor(private val host: FeatureHost) {

    private val state: UiState get() = host.state.value

    internal fun markMissedCall(peerMemberHex: String, isVideo: Boolean) {
        val note = MissedCallNote(peerMemberHex, System.currentTimeMillis() / 1000, isVideo)
        val key = peerMemberHex.lowercase()
        host.update { it.copy(missedCalls = it.missedCalls + (key to note)) }
        host.updateFamily { fam -> fam.missedCalls[key] = note; fam }
    }

    fun dismissMissed(memberHex: String) {
        val key = memberHex.lowercase()
        host.update { it.copy(missedCalls = it.missedCalls - key) }
        host.updateFamily { fam -> fam.missedCalls.remove(key); fam }
    }

    /** Fetches the missed-call notes addressed to me (newest first). Failures are silent: the banner falls back to the plain local note. */
    fun refreshMissedNotes() {
        val id = host.identity() ?: return
        host.scope.launch {
            try { refreshMissedNotesThrowing(id) } catch (e: Exception) { /* best-effort, like badges */ }
        }
    }

    /** Missed-notes fetch that throws on failure, for the house load's Missed-call notes step. */
    internal suspend fun refreshMissedNotesThrowing(id: Identity) {
        val notes = withContext(Dispatchers.IO) { host.client().missedNotes(id) }
        host.update { it.copy(missedNotes = notes) }
    }

    /** The voice note attached to the missed call in this person's room, if the caller left one around the time of the miss. */
    fun voiceNoteFor(memberHex: String): NodeClient.MissedNoteRow? {
        val missed = state.missedCalls[memberHex.lowercase()] ?: return null
        return state.missedNotes.firstOrNull {
            it.callerMemberPubkey.equals(memberHex, true) && it.voiceBlobId.isNotEmpty() &&
                it.createdAt + 300 >= missed.atSeconds && it.createdAt <= missed.atSeconds + 3600
        }
    }

    private var voiceNotePlayer: android.media.MediaPlayer? = null

    fun toggleVoiceNotePlayback(note: NodeClient.MissedNoteRow) {
        if (state.playingVoiceNoteCallId == note.callId) { stopVoiceNotePlayback(); return }
        host.request(
            failing = { e ->
                host.update { it.copy(callError = HumanError.forThrowable(e)) }
            },
        ) { id ->
            val bytes = withContext(Dispatchers.IO) { host.client().getBlob(id, note.voiceBlobId) }
            val file = java.io.File(host.app.cacheDir, "voice-note-play.m4a")
            withContext(Dispatchers.IO) { file.writeBytes(bytes) }
            stopVoiceNotePlayback()
            val mp = android.media.MediaPlayer()
            mp.setDataSource(file.absolutePath)
            mp.setOnCompletionListener { stopVoiceNotePlayback() }
            mp.prepare(); mp.start()
            voiceNotePlayer = mp
            host.update { it.copy(playingVoiceNoteCallId = note.callId) }
        }
    }

    fun stopVoiceNotePlayback() {
        try { voiceNotePlayer?.stop() } catch (e: Exception) { }
        voiceNotePlayer?.release(); voiceNotePlayer = null
        if (state.playingVoiceNoteCallId != null) host.update { it.copy(playingVoiceNoteCallId = null) }
    }

    /** Uploads the recording as a blob and posts the signed missed-call note that carries it. The offer clears either way. */
    fun sendVoiceNote(offer: VoiceNoteOffer, audio: ByteArray, durationSeconds: Long) {
        host.request(
            failing = { e ->
                host.update { it.copy(callError = HumanError.forThrowable(e)) }
            },
            always = {
                dismissVoiceNoteOffer()
            },
        ) { id ->
            withContext(Dispatchers.IO) {
                val blobId = win.tinyweb.wire.Hex.encode(win.tinyweb.wire.Crypto.sha256(audio))
                host.client().putBlob(id, blobId, audio)
                val env = win.tinyweb.wire.MissedNotes.buildEnvelope(id, win.tinyweb.wire.MissedCallRecord(
                    callId = win.tinyweb.wire.Hex.decode(offer.callIdHex),
                    calleeMemberPubkey = win.tinyweb.wire.Hex.decode(offer.partnerHex),
                    createdAt = System.currentTimeMillis() / 1000,
                    voiceBlobId = win.tinyweb.wire.Hex.decode(blobId),
                    voiceDurationSeconds = durationSeconds,
                    voiceFormat = "m4a",
                ))
                host.client().submitContent(id, env)
            }
            android.util.Log.i(CALL_LOG_TAG, "voice note left call=${offer.callIdHex.take(8)}")
        }
    }

    fun dismissVoiceNoteOffer() = host.update { it.copy(voiceNoteOffer = null) }
}
