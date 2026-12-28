package win.tinyweb.tinyweb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import win.tinyweb.wire.Capability
import win.tinyweb.wire.ContentTypes
import win.tinyweb.wire.GroupSessions
import win.tinyweb.wire.Identity
import win.tinyweb.wire.HumanError
import win.tinyweb.wire.Monitoring
import win.tinyweb.wire.Hex
import win.tinyweb.wire.MonitoringChat
import win.tinyweb.wire.MonitoringLogic
import win.tinyweb.wire.MonitoringRecord
import win.tinyweb.wire.NodeHttpException
import win.tinyweb.wire.VisibilityLevel
import win.tinyweb.wire.PayloadV2

/** What a parent may see of a child's messages: flags, conversations and one thread at a time. */
class MonitoringController internal constructor(private val host: FeatureHost, private val groupSessions: () -> GroupSessions, private val memberDisplayName: (String) -> String) {

    private val state: UiState get() = host.state.value

    /** Best-effort flag counts for everyone this person may monitor. */
    internal suspend fun loadMonitoringFlagCountsInternal(id: Identity) {
        if (!ClanSpaces.houseLoaderMayRun(state.isClanSpace())) return
        val counts = mutableMapOf<String, Int>()
        for (entry in state.familyRoles) {
            if (Capability.MONITOR !in entry.can) continue
            try {
                val reply = withContext(Dispatchers.IO) { host.client().monitoringFlags(id, entry.memberHex) }
                counts[entry.memberHex] = reply.flags.size
            } catch (e: Exception) { /* best effort: no badge */ }
        }
        host.update { it.copy(monitoringFlagCounts = counts) }
    }

    fun openMonitoringMember(memberHex: String) {
        if (state.isClanSpace()) return
        host.update {
            it.copy(
                monitoringMemberHex = memberHex, monitoringMemberName = memberDisplayName(memberHex),
                monitoringLevel = null, monitoringChats = emptyList(), monitoringFlags = emptyList(),
                monitoringFeed = emptyList(), monitoringTexts = emptyMap(), monitoringPreviews = emptyMap(),
                monitoringNotViewable = false, monitoringError = null, screen = Screen.MONITORING_MEMBER,
            )
        }
        loadMonitoringMember(memberHex)
    }

    fun backToPerson() { host.update { it.copy(screen = Screen.PERSON) } }

    fun backToMonitoringMember() { host.update { it.copy(screen = Screen.MONITORING_MEMBER) } }

    private fun loadMonitoringMember(memberHex: String) {
        val id = host.identity() ?: return
        if (!id.enrolled) return
        host.scope.launch {
            val conversationsReply = try {
                withContext(Dispatchers.IO) { host.client().monitoringConversations(id, memberHex) }
            } catch (e: Exception) {
                if (e is NodeHttpException && e.statusCode == 403) {
                    host.update { it.copy(monitoringNotViewable = true, monitoringError = null) }
                } else {
                    android.util.Log.w("TinyWeb", "monitoring conversations failed: ${HumanError.detail(e)}")
                    host.update { it.copy(monitoringError = HumanError.forThrowable(e)) }
                }
                return@launch
            }
            host.update {
                it.copy(
                    monitoringLevel = conversationsReply.level,
                    monitoringChats = conversationsReply.chats,
                    monitoringNotViewable = false, monitoringError = null,
                )
            }
            try {
                val flagsReply = withContext(Dispatchers.IO) { host.client().monitoringFlags(id, memberHex) }
                host.update { it.copy(monitoringFlags = flagsReply.flags) }
            } catch (e: Exception) {
                if (e is NodeHttpException && e.statusCode == 403) {
                    host.update { it.copy(monitoringNotViewable = true) }
                    return@launch
                }
                android.util.Log.w("TinyWeb", "monitoring flags failed: ${HumanError.detail(e)}")
                host.update { it.copy(monitoringError = HumanError.forThrowable(e)) }
                return@launch
            }
            if (conversationsReply.level != VisibilityLevel.FULL) return@launch
            try {
                val feedReply = withContext(Dispatchers.IO) { host.client().monitoringMessages(id, memberHex, MonitoringLogic.searchIndexLimit) }
                acceptGroupShares(id)
                val texts = mutableMapOf<Long, String>()
                for (record in feedReply.messages) openMonitoringRecord(record)?.let { texts[record.id] = it.words }
                val previews = mutableMapOf<MonitoringChat, String>()
                for ((chat, record) in MonitoringLogic.newestRecordByChat(feedReply.messages)) {
                    texts[record.id]?.let { previews[chat] = it }
                }
                host.update { it.copy(monitoringFeed = feedReply.messages, monitoringTexts = texts, monitoringPreviews = previews) }
            } catch (e: Exception) { /* feed is best-effort, like iOS try? */ }
        }
    }

    private suspend fun acceptGroupShares(id: Identity) {
        try {
            val c = host.client()
            val shares = withContext(Dispatchers.IO) { c.contentRecent(id, id.deviceHex(), win.tinyweb.wire.ContentTypes.GROUP_KEY_SHARE, 200) }
            for (f in shares) groupSessions().acceptShare(f.envelope)
        } catch (e: Exception) { }
    }

    /** What a parent reads of one message: its text, and its photo or video if it has one. */
    private class Opened(val text: String, val mediaHex: String?) {
        /** For a list, where the picture itself is not shown. */
        val words: String get() = text.ifEmpty { if (mediaHex != null) "Photo or video" else "" }
    }

    /**
     * Opens one record with this phone's keys: a one-on-one message with
     * the copy sealed for this parent, a group's with its session. Null
     * when none of them opens it.
     */
    private fun openMonitoringRecord(record: MonitoringRecord): Opened? {
        val id = host.identity() ?: return null
        return try {
            val message = Monitoring.recordToMessage(record)
            if (message.sessionId.isEmpty()) {
                val opened = Monitoring.openDirect(record, id)
                if (opened.text == null && opened.mediaRef == null) null
                else Opened(opened.text.orEmpty(), opened.mediaRef?.let { Hex.encode(it) })
            } else {
                groupSessions().decryptPayload(message)?.let { payload ->
                    Opened(PayloadV2.parse(payload.text).text, payload.mediaRef.takeIf { it.isNotEmpty() }?.let { Hex.encode(it) })
                }
            }
        } catch (e: Exception) { null }
    }

    fun openMonitoringThread(
        chat: MonitoringChat, targetMessageId: String? = null, targetRecordId: Long? = null, targetIsJumpable: Boolean = true,
    ) {
        host.update {
            it.copy(
                monitoringThreadChat = chat, monitoringThreadRecords = emptyList(),
                monitoringThreadTexts = emptyMap(), monitoringThreadMedia = emptyMap(), monitoringThreadReachedStart = false,
                monitoringThreadError = null, monitoringThreadNote = null, monitoringHighlightId = null,
                monitoringThreadTargetMessageId = targetMessageId, monitoringThreadTargetRecordId = targetRecordId,
                monitoringThreadTargetIsJumpable = targetIsJumpable, screen = Screen.MONITORING_THREAD,
            )
        }
        if (state.monitoringLevel != VisibilityLevel.FULL) return // contents-off state; never call thread
        loadMonitoringThreadInitial()
    }

    private fun loadMonitoringThreadInitial() {
        val id = host.identity() ?: return
        val memberHex = state.monitoringMemberHex
        val chat = state.monitoringThreadChat ?: return
        host.scope.launch {
            acceptGroupShares(id)
            try {
                val reply = withContext(Dispatchers.IO) { host.client().monitoringThread(id, memberHex, chat, MonitoringLogic.threadPageLimit, null) }
                showOpened(reply.messages)
                host.update {
                    it.copy(
                        monitoringThreadRecords = reply.messages,
                        monitoringThreadReachedStart = reply.messages.size < MonitoringLogic.threadPageLimit,
                    )
                }
                locateMonitoringTarget()
            } catch (e: Exception) {
                android.util.Log.w("TinyWeb", "monitoring thread failed: ${HumanError.detail(e)}")
                host.update { it.copy(monitoringThreadError = HumanError.forThrowable(e)) }
            }
        }
    }

    private fun showOpened(records: List<MonitoringRecord>) {
        val opened = records.mapNotNull { record -> openMonitoringRecord(record)?.let { record.id to it } }
        host.update {
            it.copy(
                monitoringThreadTexts = it.monitoringThreadTexts + opened.map { (id, message) -> id to message.text },
                monitoringThreadMedia = it.monitoringThreadMedia + opened.mapNotNull { (id, message) -> message.mediaHex?.let { hex -> id to hex } },
            )
        }
    }

    /** "Load older messages": page with before = smallest held id. */
    fun loadMonitoringOlder() {
        val s = state
        if (s.monitoringThreadReachedStart || s.monitoringThreadRecords.isEmpty()) return
        val id = host.identity() ?: return
        host.scope.launch { pageMonitoringOlder(id) }
    }

    private suspend fun pageMonitoringOlder(id: Identity): Boolean {
        val s = state
        val chat = s.monitoringThreadChat ?: return false
        val oldest = s.monitoringThreadRecords.minOfOrNull { it.id } ?: return false
        if (s.monitoringThreadReachedStart) return false
        return try {
            val reply = withContext(Dispatchers.IO) {
                host.client().monitoringThread(id, s.monitoringMemberHex, chat, MonitoringLogic.threadPageLimit, oldest)
            }
            showOpened(reply.messages)
            val known = state.monitoringThreadRecords.map { it.id }.toSet()
            val merged = (reply.messages.filter { it.id !in known } + state.monitoringThreadRecords).sortedBy { it.id }
            host.update {
                it.copy(
                    monitoringThreadRecords = merged,
                    monitoringThreadReachedStart = reply.messages.size < MonitoringLogic.threadPageLimit,
                )
            }
            true
        } catch (e: Exception) {
            android.util.Log.w("TinyWeb", "monitoring thread page failed: ${HumanError.detail(e)}")
            host.update { it.copy(monitoringThreadError = HumanError.forThrowable(e)) }
            false
        }
    }

    private suspend fun locateMonitoringTarget() {
        val s = state
        if (!s.monitoringThreadTargetIsJumpable) {
            host.update { it.copy(monitoringThreadNote = "This flag can't be matched to a message, so you're at the end of the conversation.") }
            return
        }
        var targetId = s.monitoringThreadTargetRecordId
        val targetMessageId = s.monitoringThreadTargetMessageId
        if (targetId == null && targetMessageId != null) {
            val id = host.identity() ?: return
            while (true) {
                val found = state.monitoringThreadRecords.firstOrNull { it.messageId == targetMessageId }
                if (found != null) { targetId = found.id; break }
                if (state.monitoringThreadReachedStart) break
                if (!pageMonitoringOlder(id)) break
                if (state.monitoringThreadRecords.isEmpty()) break
            }
        }
        if (targetId == null) {
            if (targetMessageId != null || s.monitoringThreadTargetRecordId != null) {
                host.update { it.copy(monitoringThreadNote = "Flagged message not in this thread view") }
            }
            return
        }
        host.update { it.copy(monitoringHighlightId = targetId, monitoringThreadNote = null) }
    }

    fun clearMonitoringHighlight() = host.update { it.copy(monitoringHighlightId = null) }
}
