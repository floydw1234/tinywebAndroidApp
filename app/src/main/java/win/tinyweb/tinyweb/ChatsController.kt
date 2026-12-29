package win.tinyweb.tinyweb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import win.tinyweb.wire.Chat
import win.tinyweb.wire.ChatHistory
import win.tinyweb.wire.ChatMedia
import win.tinyweb.wire.ChatMediaError
import win.tinyweb.wire.ChatMediaState
import win.tinyweb.wire.ChatReaders
import win.tinyweb.wire.ContentTypes
import win.tinyweb.wire.GroupMessagePayload
import win.tinyweb.wire.GroupSessions
import win.tinyweb.wire.Hex
import win.tinyweb.wire.Identity
import win.tinyweb.wire.MessageList
import win.tinyweb.wire.NodeClient
import win.tinyweb.wire.NodeHttpException
import win.tinyweb.wire.HumanError
import win.tinyweb.wire.NodeGroup
import win.tinyweb.wire.NodeUser
import win.tinyweb.wire.PayloadV2
import win.tinyweb.wire.ReactionLog
import win.tinyweb.wire.Records
import win.tinyweb.wire.SenderSession
import win.tinyweb.wire.ThreadIds
import win.tinyweb.wire.TinyMessage

/** What chats need from the rest of their family. */
internal interface BesideTheChats {
    val groupSessions: GroupSessions
    /** Writes the saved families to the phone. */
    fun save()
    /** A group's conversation was just opened. */
    fun groupOpened()
}

/**
 * The open chat as it shows: the box's lines, then this phone's texts the
 * box doesn't list yet, oldest first. "Delivered" goes beneath your newest
 * delivered message only; "Not Delivered" beneath every one that failed.
 */
fun chatLinesWithOutbox(lines: List<ChatLine>, outbox: List<OutgoingText>, context: String): List<ChatLine> {
    val listed = lines.map { it.id }.toSet()
    val waiting = outbox
        .filter { it.context == context && (it.itemId == null || it.itemId !in listed) }
        .sortedBy { it.createdAt }
        .map {
            ChatLine(
                id = "local:${it.localId}", text = it.text, mine = true, senderName = "You", timestamp = it.createdAt,
                delivery = when (it.status) {
                    OutgoingStatus.SENDING -> Delivery.SENDING
                    OutgoingStatus.SENT -> Delivery.DELIVERED
                    OutgoingStatus.FAILED -> Delivery.NOT_DELIVERED
                },
                localId = it.localId,
            )
        }
    val all = lines.map { if (it.mine) it.copy(delivery = Delivery.DELIVERED) else it } + waiting
    val newestDelivered = all.indexOfLast { it.delivery == Delivery.DELIVERED }
    return all.mapIndexed { i, l -> if (l.delivery == Delivery.DELIVERED && i != newestDelivered) l.copy(delivery = null) else l }
}

/**
 * One quiet line stands for a run of messages this phone has no key for,
 * under the last one's id: a page added on top never changes it.
 */
fun withoutRunsLackingKeys(lines: List<ChatLine>): List<ChatLine> =
    lines.filterIndexed { i, line -> !line.lacksKey || lines.getOrNull(i + 1)?.lacksKey != true }

/** What was read of one chat since it was opened. */
private class OpenChat(val context: String) {
    val history = ChatHistory()
    val reactions = ReactionLog()
    /** Direct messages as opened, so a long chat is not opened again every few seconds. */
    val opened = java.util.concurrent.ConcurrentHashMap<String, Chat.DecodedDirect>()
    /** The box is from before a group had pages of its own. */
    @Volatile var withoutPages = false
    /** The past was scrolled into: reactions on all of it are wanted. */
    @Volatile var wantsThePast = false
}

/** The open conversation, one to one or a group: its messages, pictures, reactions and members. */
class ChatsController internal constructor(private val host: FeatureHost, private val beside: BesideTheChats) {

    private val state: UiState get() = host.state.value

    private var openChat = OpenChat("")

    /** What was read of the chat on screen, or a new start for another one. */
    @Synchronized
    private fun readSoFar(context: String): OpenChat {
        if (openChat.context != context) openChat = OpenChat(context)
        return openChat
    }

    /** A chat opens with its newest messages, however far back it was read before. */
    @Synchronized
    private fun startOver(context: String) {
        openChat = OpenChat(context)
    }

    private fun markEntered(key: String) {
        host.updateFamily { it.lastEntered[key.lowercase()] = System.currentTimeMillis() / 1000; it }
        host.update { it.copy(badges = it.badges - key.lowercase()) }
    }

    /**
     * The open chat is in front of this person: everything in it up to now
     * is seen. Called when the chat is left and after a reload while it is
     * open, so messages read in the chat never come back as new.
     */
    fun markOpenChatSeen() {
        val key = state.chatGroup?.groupIdHex ?: state.chatPartner?.pubkeyHex ?: return
        markEntered(key)
    }

    fun openDirectChat(partner: NodeUser) {
        markEntered(partner.pubkeyHex)
        startOver(ThreadIds.dmContext(partner.pubkeyHex))
        host.update { it.copy(chatPartner = partner, chatGroup = null, chatTitle = partner.username, chatContext = ThreadIds.dmContext(partner.pubkeyHex), chatOlder = "", chatOlderLoad = OlderLoad.IDLE, screen = Screen.CHAT, replyTo = null) }
        loadChat()
    }

    /** Opens a direct thread from a conversations() row (partner member hex). */
    fun openDirectChatByHex(partnerHex: String) {
        val partner = memberForDirectChat(state.members, partnerHex)
        if (partner == null) {
            host.update {
                it.copy(notice = "Couldn't open that chat — refresh the family list and try again.")
            }
            return
        }
        openDirectChat(partner)
    }

    fun openGroupChat(group: NodeGroup) {
        markEntered(group.groupIdHex)
        startOver(ThreadIds.groupContext(group.groupIdHex))
        host.update { it.copy(chatGroup = group, chatPartner = null, chatTitle = ClanSpaces.groupChatName(it.isClanSpace(), group), chatContext = ThreadIds.groupContext(group.groupIdHex), chatOlder = "", chatOlderLoad = OlderLoad.IDLE, screen = Screen.CHAT, replyTo = null) }
        loadChat()
        beside.groupOpened()
    }

    /** Opens a chat from the list. */
    fun open(row: ChatRow) {
        if (row.kind == ChatRow.Kind.PERSON) openDirectChatByHex(row.key)
        else (state.groups + listOfNotNull(state.bulletin)).firstOrNull { it.groupIdHex.equals(row.key, ignoreCase = true) }?.let { openGroupChat(it) }
    }

    /**
     * Makes a group with these people and this phone's own person in it,
     * and opens it. [failed] gets the reason in plain words when it could
     * not, so the form can say it with everything still filled in.
     */
    fun createGroup(name: String, memberHexes: List<String>, made: () -> Unit, failed: (String) -> Unit) =
        host.request(failing = { e -> failed(HumanError.forThrowable(e)) }) { id ->
            val group = withContext(Dispatchers.IO) { host.client().createGroup(id, name, memberHexes) }
            host.update { it.copy(groups = it.groups.filter { g -> !g.groupIdHex.equals(group.groupIdHex, ignoreCase = true) } + group) }
            made()
            openGroupChat(group)
        }

    /**
     * The newest message of each chat in [recent], opened on this phone,
     * for the list of chats: by the group's id or the other person's key.
     * Messages between two other people, which a parent may be able to
     * read, are in no chat of this person's.
     */
    internal fun newestLines(id: Identity, recent: List<TinyMessage>): Map<String, NewestLine> {
        val me = id.memberHex()
        val newest = mutableMapOf<String, TinyMessage>()
        for (msg in recent) {
            val sender = Hex.encode(msg.header.senderPubkey)
            val key = when {
                msg.sessionId.isNotEmpty() -> Hex.encode(msg.header.groupId)
                sender.equals(me, ignoreCase = true) -> msg.header.recipientsPubkey.map { Hex.encode(it) }.firstOrNull { !it.equals(me, ignoreCase = true) }
                msg.header.recipientsPubkey.any { it.contentEquals(id.memberPubkey) } -> sender
                else -> null
            }?.lowercase() ?: continue
            val kept = newest[key]
            if (kept == null || kept.header.timestamp < msg.header.timestamp) newest[key] = msg
        }
        // A group's keys are forgotten with the app. Ask for them here too,
        // or every group would say only who wrote.
        val locked = newest.values.filter { it.sessionId.isNotEmpty() && beside.groupSessions.decryptPayload(it) == null }
        if (locked.isNotEmpty()) {
            try { beside.groupSessions.fetchKeys(host.client(), locked) } catch (e: Exception) { /* The list says who wrote. */ }
        }
        return newest.mapValues { (_, msg) ->
            NewestLine(Hex.encode(msg.header.senderPubkey), msg.header.timestamp, if (msg.sessionId.isNotEmpty()) groupText(msg) else directText(msg, id))
        }
    }

    private fun directText(msg: TinyMessage, id: Identity): String? {
        val decoded = Chat.decodeDirect(msg, id)
        return decoded.text?.takeIf { it.isNotBlank() } ?: ChatList.PICTURE.takeIf { decoded.mediaRef != null }
    }

    private fun groupText(msg: TinyMessage): String? {
        val payload = beside.groupSessions.decryptPayload(msg) ?: return host.family()?.ownTexts?.get(ThreadIds.itemId(msg))
        return PayloadV2.parse(payload.text).text.takeIf { it.isNotBlank() } ?: ChatList.PICTURE.takeIf { payload.mediaRef.isNotEmpty() }
    }

    /**
     * Adds an enrolled member to a group (any member may; the box is the
     * gate). Refreshes the group list and the open conversation the way
     * group creation in loadHouse does; failures land in plain words.
     */
    fun addGroupMember(group: NodeGroup, memberHex: String) = host.run {
        val id = host.signedIn()
        val updated = host.client().addGroupMember(id, group.groupIdHex, memberHex)
        refreshGroupsAfterMembership(id, updated)
        host.update { it.copy(notice = "Added to ${updated.name}.") }
    }

    /**
     * Removes a member from a group. Removing yourself is leaving: the
     * conversation closes and the list of chats comes back.
     */
    fun removeGroupMember(group: NodeGroup, memberHex: String) = host.run {
        val id = host.signedIn()
        val leaving = memberHex.equals(id.memberHex(), ignoreCase = true)
        val updated = host.client().removeGroupMember(id, group.groupIdHex, memberHex)
        if (leaving) {
            val fresh = try { host.client().groups(id) } catch (e: Exception) { state.groups.filter { !it.groupIdHex.equals(group.groupIdHex, ignoreCase = true) } }
            val bulletin = fresh.firstOrNull { it.groupIdHex.equals(state.bulletin?.groupIdHex, ignoreCase = true) } ?: state.bulletin
            host.update { leftGroupState(it, fresh, bulletin).copy(notice = "You left ${group.name}.") }
        } else {
            refreshGroupsAfterMembership(id, updated)
            host.update { it.copy(notice = "Removed from ${updated.name}.") }
        }
    }

    /** Reloads the group list after a membership change and reopens the refreshed conversation. */
    private suspend fun refreshGroupsAfterMembership(id: Identity, updated: NodeGroup) {
        val fresh = try { host.client().groups(id) } catch (e: Exception) { listOf(updated) }
        val groups = if (fresh.any { it.groupIdHex.equals(updated.groupIdHex, ignoreCase = true) }) fresh else fresh + updated
        val bulletin = groups.firstOrNull { it.groupIdHex.equals(state.bulletin?.groupIdHex, ignoreCase = true) } ?: state.bulletin
        val open = groups.firstOrNull { it.groupIdHex.equals(updated.groupIdHex, ignoreCase = true) } ?: updated
        host.update {
            it.copy(
                groups = groups, bulletin = bulletin,
                chatGroup = if (it.chatGroup?.groupIdHex?.equals(open.groupIdHex, ignoreCase = true) == true) open else it.chatGroup,
                chatTitle = if (it.chatGroup?.groupIdHex?.equals(open.groupIdHex, ignoreCase = true) == true) ClanSpaces.groupChatName(it.isClanSpace(), open) else it.chatTitle,
            )
        }
        if (state.chatGroup?.groupIdHex?.equals(open.groupIdHex, ignoreCase = true) == true) loadChatInternal()
    }

    fun setReply(line: ChatLine?) = host.update { it.copy(replyTo = line) }

    fun loadChat() = host.run { loadChatInternal() }

    /**
     * Chat auto-refresh (William, Nov 20, 2026): reload the
     * open thread quietly - no busy flag, so typing and the
     * Send button never flicker while it polls, and a failed
     * poll stays silent until the next one.
     */
    fun pollChat() {
        host.scope.launch {
            try { withContext(Dispatchers.IO) { loadChatInternal() } } catch (e: Exception) { }
        }
    }

    /**
     * Reloads the open chat off the main thread, whoever calls: after a
     * photo or video was sent this ran on the main thread, Android refused
     * the network call, and the chat did not show the new message until the
     * next refresh (main-thread audit, Dec 26).
     */
    private suspend fun loadChatInternal() = withContext(Dispatchers.IO) { readOpenChat() }

    private fun readOpenChat() {
        val id = host.identity() ?: return; val s = state; val c = host.client()
        val group = s.chatGroup
        val chat = readSoFar(s.chatContext)
        val page = if (group != null) {
            newestOf(group.groupIdHex, id, c, chat)
        } else {
            val partner = s.chatPartner ?: return
            val listed = c.conversation(id, id.memberHex(), partner.pubkeyHex)
            keepReaders(partner.pubkeyHex, listed.readers)
            oneOnOne(listed)
        }
        chat.history.lay(page)
        show(chat, s, id, c)
        if (group != null) {
            try { beside.groupSessions.saveKeys(c) } catch (e: Exception) { /* Again at the next look. */ }
        }
    }

    /** Only what is between the two: a group's posts belong in the group. */
    private fun oneOnOne(page: MessageList) = MessageList(page.messages.filter { it.sessionId.isEmpty() }, page.readers, page.older)

    /** A group's newest messages. An older box gives only those among the newest of all chats. */
    private fun newestOf(groupIdHex: String, id: Identity, c: NodeClient, chat: OpenChat?): MessageList {
        if (chat?.withoutPages != true) c.groupMessages(id, id.memberHex(), groupIdHex)?.let { return it }
        chat?.withoutPages = true
        return MessageList(c.recentMessages(id, id.memberHex(), 100).filter { it.sessionId.isNotEmpty() && Hex.encode(it.header.groupId).equals(groupIdHex, true) })
    }

    /** Reads the page before the messages on screen. The screen asks when its top comes near. */
    fun loadOlderMessages() {
        val asked = state
        if (asked.chatOlder.isEmpty() || asked.chatOlderLoad == OlderLoad.LOADING) return
        host.update { it.copy(chatOlderLoad = OlderLoad.LOADING) }
        host.scope.launch {
            val done = try {
                withContext(Dispatchers.IO) { readOlder(asked) }
                OlderLoad.IDLE
            } catch (e: Exception) {
                android.util.Log.w("TinyWeb", "older messages: ${HumanError.detail(e)}")
                OlderLoad.FAILED
            }
            host.update { if (it.chatContext == asked.chatContext) it.copy(chatOlderLoad = done) else it }
        }
    }

    private fun readOlder(s: UiState) {
        val id = host.signedIn(); val c = host.client()
        val chat = readSoFar(s.chatContext)
        val group = s.chatGroup; val partner = s.chatPartner
        val page = when {
            group != null -> c.groupMessages(id, id.memberHex(), group.groupIdHex, s.chatOlder)
            partner != null -> oneOnOne(c.conversation(id, id.memberHex(), partner.pubkeyHex, s.chatOlder))
            else -> null
        } ?: return
        chat.wantsThePast = true
        if (chat.history.addOlder(page, s.chatOlder)) show(chat, s, id, c)
    }

    /** Puts what was read of a chat on the screen, unless another one is there by now. */
    private fun show(chat: OpenChat, s: UiState, id: Identity, c: NodeClient) {
        val group = s.chatGroup
        val sorted: List<TinyMessage>; val older: String; val onTop: Int
        synchronized(chat.history) { sorted = chat.history.messages; older = chat.history.older; onTop = chat.history.addedOnTop }
        if (group != null) {
            try { beside.groupSessions.fetchKeys(c, sorted) } catch (e: Exception) { /* They show as lacking a key. */ }
        }
        val tsToItemId = sorted.associate { it.header.timestamp to ThreadIds.itemId(it) }
        val names = state.members.associate { it.pubkeyHex.lowercase() to it.username }
        val byId = mutableMapOf<String, ChatLine>()
        val lines = sorted.map { msg ->
            val mine = msg.header.senderPubkey.contentEquals(id.memberPubkey)
            val line = if (group != null) {
                val groupIdBytes = Hex.decode(group.groupIdHex)
                val payload: GroupMessagePayload? = beside.groupSessions.decryptPayload(msg)
                    ?: if (mine) host.family()?.ownTexts?.get(ThreadIds.itemId(msg))?.let {
                        GroupMessagePayload(it, groupIdBytes)
                    } else null
                val legacy = payload?.text?.let { PayloadV2.parse(it) }
                val displayText = legacy?.text ?: payload?.text
                val replyToId = when {
                    (payload?.replyToTimestamp ?: 0L) > 0L -> tsToItemId[payload!!.replyToTimestamp]
                    else -> legacy?.replyTo
                }
                val mediaRefHex = payload?.mediaRef?.takeIf { it.isNotEmpty() }?.let { Hex.encode(it) }
                ChatLine(
                    id = ThreadIds.itemId(msg), text = displayText, mine = mine,
                    senderName = if (mine) "You" else names[Hex.encode(msg.header.senderPubkey).lowercase()] ?: Hex.encode(msg.header.senderPubkey).take(8),
                    timestamp = msg.header.timestamp, undecryptable = payload == null,
                    replyToId = replyToId, mediaRefHex = mediaRefHex,
                    lacksKey = payload == null && beside.groupSessions.lacksKey(msg),
                )
            } else {
                // Media payloads are DirectMessage protobuf (caption
                // + media_ref); legacy payloads are PayloadV2 text.
                val decoded = chat.opened.getOrPut(ThreadIds.itemId(msg)) { Chat.decodeDirect(msg, id) }
                ChatLine(
                    id = ThreadIds.itemId(msg), text = decoded.text, mine = mine,
                    senderName = if (mine) "You" else names[Hex.encode(msg.header.senderPubkey).lowercase()] ?: Hex.encode(msg.header.senderPubkey).take(8),
                    timestamp = msg.header.timestamp, undecryptable = decoded.text == null && decoded.mediaRef == null,
                    replyToId = decoded.replyTo,
                    mediaRefHex = decoded.mediaRef?.let { Hex.encode(it) },
                )
            }
            byId[line.id] = line; line
        }.map { line -> line.copy(replyPreview = line.replyToId?.let { byId[it]?.let { q -> "${q.senderName}: ${q.text?.take(60) ?: "…"}" } }) }
        // Reactions for this context.
        try {
            val oldest = if (chat.wantsThePast) 0L else sorted.firstOrNull()?.header?.timestamp ?: 0L
            val since = chat.reactions.since(oldest)
            chat.reactions.take(c.reactions(id, s.chatContext, since = since), since)
        } catch (e: Exception) { }
        val badgesByTarget = chat.reactions.standing.groupBy { it.targetId }.mapValues { (_, rs) ->
            rs.groupBy { it.emoji }.map { (emoji, rs2) ->
                ReactionBadge(emoji, rs2.size, rs2.any { it.actorHex.equals(id.memberHex(), true) }, rs2.map { it.actorHex })
            }
        }
        val listed = lines.map { it.id }.toSet()
        host.update { st ->
            if (st.chatContext != s.chatContext) return@update st
            st.copy(
                chatLines = lines.map { l -> l.copy(reactions = badgesByTarget[l.id] ?: emptyList()) },
                chatOlder = older, chatLinesOnTop = onTop,
                // A sent text the box now lists is that line from here on.
                outbox = st.outbox.filterNot { it.status == OutgoingStatus.SENT && it.itemId in listed },
            )
        }
    }

    private fun keepReaders(partnerHex: String, readers: ChatReaders) =
        host.update { it.copy(chatReaders = it.chatReaders + (partnerHex.lowercase() to readers)) }

    /** Who a message to this person is sealed for besides the two of you. */
    private fun readersOf(partnerHex: String): ChatReaders = state.chatReaders[partnerHex.lowercase()] ?: ChatReaders()

    /**
     * The box refused a message because it was sealed for other readers
     * than the chat has now. Asks who reads it. True when one of them was
     * not among [sealedFor]: the person who wrote it sees who, before it
     * goes to them.
     */
    private fun someoneNewReads(partnerHex: String, sealedFor: ChatReaders, id: Identity, c: NodeClient): Boolean {
        val now = c.conversation(id, id.memberHex(), partnerHex).readers
        keepReaders(partnerHex, now)
        val known = sealedFor.readers.map { it.pubkeyHex }.toSet()
        return now.readers.any { it.pubkeyHex !in known }
    }

    /**
     * Own sender session for a group send: fetch B4 distribution first (iOS
     * `ensureSession` order), refuse an empty audience, then create the
     * session and distribute shares.
     */
    private fun ensureOwnGroupSessionForSend(
        gs: GroupSessions,
        c: NodeClient,
        id: Identity,
        groupIdHex: String,
    ): SenderSession {
        gs.ownSession(groupIdHex)?.let { return it }
        val recipients = Chat.fetchGroupShareRecipientsForNewSession(c, id, groupIdHex)
        noteNewReaders(id, groupIdHex, recipients)
        val groupIdBytes = Hex.decode(groupIdHex)
        val now = System.currentTimeMillis() / 1000
        val (created, root) = gs.createOwn(groupIdBytes)
        val shareWarnings = Chat.distributeSessionShares(
            id, recipients, groupIdBytes, created.sessionId, root, now,
        ) { env -> c.submitContent(id, env) }
        for (warning in shareWarnings) android.util.Log.w("TinyWeb", warning)
        return created
    }

    /** Says so when the box hands the chat's keys to a person or a phone that this phone has not seen, or tried to with one that is not theirs. */
    private fun noteNewReaders(me: Identity, groupIdHex: String, recipients: win.tinyweb.wire.ShareRecipientSet) {
        val familyId = host.family()?.id ?: return
        val names = state.members.associate { it.pubkeyHex.lowercase() to it.username }
        try {
            val known = KnownPhones(PrefsKnownPhones(host.app.getSharedPreferences(FamilyStateManifest.KNOWN_PHONES_PREFS, android.content.Context.MODE_PRIVATE)))
            val said = KnownPhones.notice(
                phonesOf = known.newPhonesOf(familyId, recipients.devices, me.memberHex()),
                people = known.newPeopleIn(familyId, groupIdHex, recipients.devices.map { it.first }, me.memberHex()),
                refused = recipients.refused, me = me.memberHex(),
            ) { names[it] ?: "Someone new" }
            if (said != null) host.update { it.copy(notice = said) }
        } catch (e: Exception) {
            // Never in the way of a message.
            android.util.Log.w("TinyWeb", "could not check for new phones: ${e.message}")
        }
    }

    /**
     * Sends one group message. When the box answers that its session is
     * retired, this phone's session for the group is dropped, so pressing
     * Send again starts one shared with every device; the message is not
     * resent on its own and the composer keeps its text (iOS wording).
     */
    private fun submitGroupMessage(gs: GroupSessions, c: NodeClient, id: Identity, groupIdHex: String, msg: TinyMessage) {
        try {
            c.submitMessage(id, msg)
        } catch (e: NodeHttpException) {
            if (!GroupSessions.isSessionRetired(e)) throw e
            gs.dropOwn(groupIdHex)
            android.util.Log.i("TinyWeb", "group send: the box retired this phone's session for ${groupIdHex.take(8)}; it rotates on the next send (${e.serverError})")
            // No cause attached: the screen shows these words, not the 403 under them.
            throw IllegalStateException(GROUP_KEYS_ROTATED)
        }
    }

    /**
     * Sends one text the way iOS Messages does: it goes into the open
     * chat at once (the composer empties at the tap, so a second tap has
     * nothing to send), "Delivered" shows beneath it once the box has it,
     * and "Not Delivered" if it didn't land; [retrySend] tries again.
     */
    fun sendMessage(text: String) {
        val trimmed = text.trim(); if (trimmed.isEmpty()) return
        val s = state
        val group = s.chatGroup; val partner = s.chatPartner
        if (group == null && partner == null) return
        val out = OutgoingText(
            localId = java.util.UUID.randomUUID().toString(), context = s.chatContext, text = trimmed,
            createdAt = System.currentTimeMillis() / 1000,
            partnerHex = partner?.pubkeyHex, groupIdHex = group?.groupIdHex, groupMembersHex = group?.membersHex.orEmpty(),
            replyId = s.replyTo?.id, replyTimestamp = s.replyTo?.timestamp ?: 0L,
        )
        host.update { it.copy(outbox = it.outbox + out, replyTo = null) }
        attemptSend(out.localId)
    }

    /**
     * Tapping "Not Delivered": the same bytes again when the last try may
     * have landed. If the box refuses them as too old (after a minute), the
     * app looks in the chat for that copy and sends a new one only if it
     * isn't there; if it can't look, the text stays "Not Delivered".
     */
    fun retrySend(localId: String) {
        if (state.outbox.none { it.localId == localId && it.status == OutgoingStatus.FAILED }) return
        changeOutgoing(localId) { it.copy(status = OutgoingStatus.SENDING) }
        attemptSend(localId)
    }

    private fun changeOutgoing(localId: String, change: (OutgoingText) -> OutgoingText) =
        host.update { s -> s.copy(outbox = s.outbox.map { if (it.localId == localId) change(it) else it }) }

    private fun attemptSend(localId: String) {
        host.scope.launch {
            withContext(Dispatchers.IO) {
                // At most two copies a tap: a stale one the box refuses, then a new one.
                repeat(2) {
                    val out = state.outbox.firstOrNull { it.localId == localId } ?: return@withContext
                    when (sendOnce(out)) {
                        TryResult.SENT -> {
                            try { readOpenChat() } catch (e: Exception) { }
                            return@withContext
                        }
                        TryResult.FAILED -> return@withContext
                        TryResult.BUILD_AGAIN -> Unit
                    }
                }
                changeOutgoing(localId) { it.copy(status = OutgoingStatus.FAILED) }
            }
        }
    }

    private enum class TryResult { SENT, FAILED, BUILD_AGAIN }

    /**
     * One copy of [out] to the box. The same bytes again are safe within a
     * minute (the box answers "duplicate"); after that it refuses them as
     * too old. So a new copy is built only after a refusal, and only once
     * the app has looked in the chat and found no copy that may have
     * landed; if it can't look, the text stays "Not Delivered".
     */
    private fun sendOnce(out: OutgoingText): TryResult {
        val localId = out.localId
        val id: Identity; val c: NodeClient
        try { id = host.signedIn(); c = host.client() } catch (e: Exception) {
            changeOutgoing(localId) { it.copy(status = OutgoingStatus.FAILED) }
            return TryResult.FAILED
        }
        if (out.message == null && out.maybeLandedIds.isNotEmpty()) {
            val found = try { landedCopy(out, id, c) } catch (e: Exception) {
                android.util.Log.w("TinyWeb", "send: couldn't look for an earlier copy, so no new one: ${HumanError.detail(e)}")
                changeOutgoing(localId) { it.copy(status = OutgoingStatus.FAILED) }
                return TryResult.FAILED
            }
            if (found != null) {
                changeOutgoing(localId) { it.copy(status = OutgoingStatus.SENT, itemId = found, maybeLandedIds = emptyList()) }
                return TryResult.SENT
            }
            changeOutgoing(localId) { it.copy(maybeLandedIds = emptyList()) }
        }
        val msg: TinyMessage
        try {
            msg = out.message ?: buildOutgoing(out, id, c).also { built ->
                changeOutgoing(localId) { it.copy(message = built, itemId = ThreadIds.itemId(built)) }
            }
        } catch (e: Exception) {
            android.util.Log.w("TinyWeb", "send: couldn't build the message: ${HumanError.detail(e)}")
            changeOutgoing(localId) { it.copy(status = OutgoingStatus.FAILED) }
            return TryResult.FAILED
        }
        val msgId = ThreadIds.itemId(msg)
        try {
            if (out.groupIdHex != null) {
                submitGroupMessage(beside.groupSessions, c, id, out.groupIdHex, msg)
                beside.save()
            } else {
                c.submitMessage(id, msg)
            }
            changeOutgoing(localId) { it.copy(status = OutgoingStatus.SENT, maybeLandedIds = emptyList()) }
            return TryResult.SENT
        } catch (e: Exception) {
            if (out.partnerHex != null && e is NodeHttpException && e.statusCode == READERS_CHANGED) return resealForReaders(out, msg, id, c)
            val refused = (e is NodeHttpException && e.statusCode in 400..499) || e.message == GROUP_KEYS_ROTATED
            android.util.Log.w("TinyWeb", "send failed (${if (refused) "refused" else "not known to have landed"}): ${HumanError.detail(e)}")
            if (!refused) {
                // Maybe on the box: keep the bytes, and remember the copy.
                changeOutgoing(localId) { it.copy(status = OutgoingStatus.FAILED, maybeLandedIds = (it.maybeLandedIds + msgId).distinct()) }
                return TryResult.FAILED
            }
            // The box kept nothing of this copy. An earlier one may have
            // landed, though (the box refuses the same bytes as too old
            // after a minute), so look for it before building again.
            val earlier = state.outbox.firstOrNull { it.localId == localId }?.maybeLandedIds.orEmpty()
            if (earlier.isNotEmpty()) {
                changeOutgoing(localId) { it.copy(message = null) }
                return TryResult.BUILD_AGAIN
            }
            // Nothing of this text is on the box: the next tap builds anew
            // (a retired group session needs that).
            changeOutgoing(localId) { it.copy(status = OutgoingStatus.FAILED, message = null) }
            return TryResult.FAILED
        }
    }

    /**
     * The box kept nothing of [refused]. It goes out again on its own for
     * the readers the chat has now, unless one of them is new.
     */
    private fun resealForReaders(out: OutgoingText, refused: TinyMessage, id: Identity, c: NodeClient): TryResult {
        val sealedFor = ChatReaders(refused.oversight.orEmpty().map { ChatReaders.Reader(Hex.encode(it.recipientPubkey)) })
        val held = try { someoneNewReads(checkNotNull(out.partnerHex), sealedFor, id, c) } catch (e: Exception) {
            android.util.Log.w("TinyWeb", "send: couldn't ask who reads the chat: ${HumanError.detail(e)}")
            changeOutgoing(out.localId) { it.copy(status = OutgoingStatus.FAILED, message = null) }
            return TryResult.FAILED
        }
        if (!held) {
            changeOutgoing(out.localId) { it.copy(message = null) }
            return TryResult.BUILD_AGAIN
        }
        changeOutgoing(out.localId) { it.copy(status = OutgoingStatus.FAILED, message = null) }
        host.update { it.copy(error = ChatReaders.CHANGED) }
        return TryResult.FAILED
    }

    /**
     * The id of a copy of [out] that may have landed and is in the chat on
     * the box, or null if none is. Throws when the box can't be asked.
     */
    private fun landedCopy(out: OutgoingText, id: Identity, c: NodeClient): String? {
        val listed = if (out.groupIdHex != null) {
            newestOf(out.groupIdHex, id, c, null).messages
        } else {
            c.conversation(id, id.memberHex(), checkNotNull(out.partnerHex)).messages
        }
        val ids = listed.map { ThreadIds.itemId(it) }.toSet()
        return out.maybeLandedIds.firstOrNull { it in ids }
    }

    /** Builds a signed copy of [out]; a group's own session is made first if needed. */
    private fun buildOutgoing(out: OutgoingText, id: Identity, c: NodeClient): TinyMessage {
        // Stamped now, not at the tap: the box takes a new message only
        // within a minute of its stamp.
        val now = System.currentTimeMillis() / 1000
        val groupIdHex = out.groupIdHex
        if (groupIdHex != null) {
            val gs = beside.groupSessions
            val session = ensureOwnGroupSessionForSend(gs, c, id, groupIdHex)
            val groupIdBytes = Hex.decode(groupIdHex)
            val msg = Chat.buildSessionMessage(
                id, session, out.groupMembersHex.map { Hex.decode(it) }, out.text, now,
                replyToTimestamp = out.replyTimestamp,
            )
            gs.rememberPayload(msg, GroupMessagePayload(out.text, groupIdBytes, replyToTimestamp = out.replyTimestamp))
            host.updateFamily { it.ownTexts[ThreadIds.itemId(msg)] = out.text; it }
            return msg
        }
        val partnerHex = checkNotNull(out.partnerHex) { "Open a chat first, then send your message." }
        return Chat.buildDirectMessage(id, Hex.decode(partnerHex), PayloadV2.encode(out.text, out.replyId), now, readersOf(partnerHex))
    }

    /** Decrypted chat-media bytes in memory only, keyed by owning
     *  family id + blob id hex (FamilyStateManifest.chatMediaCacheKey). */
    private val chatMediaCache = mutableMapOf<String, ByteArray>()

    /** A pick that could not even be loaded: visible, and nothing was sent (iOS wording). */
    fun noteChatAttachmentLoadFailed() {
        host.update { it.copy(error = "That photo or video couldn't be loaded. It was not sent.") }
    }

    /**
     * Sends one picked photo/video in the open direct thread. A refused
     * pick (type/size/duration) surfaces a visible reason and sends
     * nothing — never a silent drop. [onSent] runs only after the
     * message landed, so the composer keeps its caption on failure.
     */
    fun sendDirectMedia(
        mediaData: ByteArray, mimeType: String, filename: String,
        caption: String, videoDurationSeconds: Double? = null,
        onSent: () -> Unit = {},
    ) {
        val partner = state.chatPartner ?: return
        if (state.isSendingChatMedia) return
        host.update { it.copy(isSendingChatMedia = true, error = null) }
        host.request(
            failing = { e ->
                android.util.Log.e("TinyWebChatMedia", "chat media send failed: ${HumanError.detail(e)}", e)
                host.update { it.copy(error = if (e is ChatMediaError) e.plainMessage else HumanError.forThrowable(e)) }
            },
            always = {
                host.update { it.copy(isSendingChatMedia = false) }
            },
        ) { id ->
            withContext(Dispatchers.IO) {
                val kind = ChatMedia.validate(mimeType, mediaData.size)
                val prepared: ByteArray = if (kind == "photo") {
                    try {
                        PhotoWallImagePrep.prepareJPEG(mediaData)
                    } catch (e: PhotoWallImagePrep.PrepException) {
                        throw ChatMediaError.UndecodablePhoto()
                    }
                } else {
                    if (videoDurationSeconds != null && videoDurationSeconds.isFinite() &&
                        videoDurationSeconds > ChatMedia.MAX_VIDEO_SECONDS.toDouble()
                    ) {
                        throw ChatMediaError.VideoTooLong(
                            kotlin.math.round(videoDurationSeconds).toInt(), ChatMedia.MAX_VIDEO_SECONDS,
                        )
                    }
                    mediaData
                }
                ChatMedia.assertCiphertextWithinCap(
                    kind, prepared.size + ChatMedia.BLOB_NONCE_BYTES + ChatMedia.SECRETBOX_MAC_BYTES,
                )
                val encrypted = ChatMedia.encryptBlob(prepared)
                ChatMedia.assertCiphertextWithinCap(kind, encrypted.blobBytes.size)
                val partnerPubkey = Hex.decode(partner.pubkeyHex)
                val c = host.client()
                val readers = readersOf(partner.pubkeyHex)
                val wrapRecipients = mutableListOf(partnerPubkey)
                if (!partnerPubkey.contentEquals(id.memberPubkey)) wrapRecipients.add(id.memberPubkey)
                val wraps = ChatMedia.wrapBlobKey(encrypted.blobKey, wrapRecipients + readers.keys)
                val now = System.currentTimeMillis() / 1000
                val envelope = ChatMedia.buildAnnouncementEnvelope(
                    encrypted.blobId, encrypted.blobBytes.size, kind, filename, wraps, id, now,
                )
                c.submitContent(id, envelope)
                c.putBlob(id, Hex.encode(encrypted.blobId), encrypted.blobBytes)
                val message = Chat.buildDirectMessageWithMedia(
                    id, partnerPubkey, caption.trim(), encrypted.blobId, System.currentTimeMillis() / 1000, readers,
                )
                try {
                    c.submitMessage(id, message)
                } catch (e: NodeHttpException) {
                    if (e.statusCode != READERS_CHANGED) throw e
                    // The pick stays, and Send seals it for the readers there are now.
                    throw if (someoneNewReads(partner.pubkeyHex, readers, id, c)) ChatMediaError.MoreReaders() else ChatMediaError.FewerReaders()
                }
            }
            loadChatInternal()
            onSent()
        }
    }

    /** Sends photo/video in the open group thread (GroupMessage field 3 media_ref). */
    fun sendGroupMedia(
        mediaData: ByteArray, mimeType: String, filename: String,
        caption: String, videoDurationSeconds: Double? = null,
        onSent: () -> Unit = {},
    ) {
        val group = state.chatGroup ?: return
        if (state.isSendingChatMedia) return
        host.update { it.copy(isSendingChatMedia = true, error = null) }
        host.request(
            failing = { e ->
                android.util.Log.e("TinyWebChatMedia", "group chat media send failed: ${HumanError.detail(e)}", e)
                host.update { it.copy(error = if (e is ChatMediaError) e.plainMessage else HumanError.forThrowable(e)) }
            },
            always = {
                host.update { it.copy(isSendingChatMedia = false) }
            },
        ) { id ->
            withContext(Dispatchers.IO) {
                val kind = ChatMedia.validate(mimeType, mediaData.size)
                val prepared: ByteArray = if (kind == "photo") {
                    try {
                        PhotoWallImagePrep.prepareJPEG(mediaData)
                    } catch (e: PhotoWallImagePrep.PrepException) {
                        throw ChatMediaError.UndecodablePhoto()
                    }
                } else {
                    if (videoDurationSeconds != null && videoDurationSeconds.isFinite() &&
                        videoDurationSeconds > ChatMedia.MAX_VIDEO_SECONDS.toDouble()
                    ) {
                        throw ChatMediaError.VideoTooLong(
                            kotlin.math.round(videoDurationSeconds).toInt(), ChatMedia.MAX_VIDEO_SECONDS,
                        )
                    }
                    mediaData
                }
                ChatMedia.assertCiphertextWithinCap(
                    kind, prepared.size + ChatMedia.BLOB_NONCE_BYTES + ChatMedia.SECRETBOX_MAC_BYTES,
                )
                val encrypted = ChatMedia.encryptBlob(prepared)
                ChatMedia.assertCiphertextWithinCap(kind, encrypted.blobBytes.size)
                val wrapRecipients = group.membersHex.map { Hex.decode(it) }
                val wraps = ChatMedia.wrapBlobKey(encrypted.blobKey, wrapRecipients)
                val now = System.currentTimeMillis() / 1000
                val envelope = ChatMedia.buildAnnouncementEnvelope(
                    encrypted.blobId, encrypted.blobBytes.size, kind, filename, wraps, id, now,
                )
                val c = host.client()
                c.submitContent(id, envelope)
                c.putBlob(id, Hex.encode(encrypted.blobId), encrypted.blobBytes)
                val gs = beside.groupSessions
                val session = ensureOwnGroupSessionForSend(gs, c, id, group.groupIdHex)
                val replyTs = state.replyTo?.timestamp ?: 0L
                val groupIdBytes = Hex.decode(group.groupIdHex)
                val trimmed = caption.trim()
                val msg = Chat.buildSessionMessage(
                    id, session, wrapRecipients, trimmed, now,
                    mediaRef = encrypted.blobId, replyToTimestamp = replyTs,
                )
                gs.rememberPayload(
                    msg, GroupMessagePayload(trimmed, groupIdBytes, encrypted.blobId, replyTs),
                )
                host.updateFamily { it.ownTexts[ThreadIds.itemId(msg)] = trimmed; it }
                submitGroupMessage(gs, c, id, group.groupIdHex, msg)
                beside.save()
            }
            host.update { it.copy(replyTo = null) }
            loadChatInternal()
            onSent()
        }
    }

    /** Fetches + decrypts one message's blob into one of the four bench states. Cached successes are not refetched. */
    fun resolveChatMedia(blobIdHex: String) {
        val blobId = blobIdHex.lowercase()
        val id = host.identity() ?: return
        val familyId = id.memberHex()
        val cacheKey = FamilyStateManifest.chatMediaCacheKey(familyId, blobId)
        if (chatMediaCache.containsKey(cacheKey)) {
            host.update {
                it.copy(chatMediaByBlob = it.chatMediaByBlob + (blobId to ChatMediaResolutionUi(ChatMediaState.READY, it.chatMediaByBlob[blobId]?.kind)))
            }
            return
        }
        host.scope.launch {
            // A switch/forget mid-fetch must not repaint the old
            // family's media into the new family's chat (manifest
            // cleared the projection); the keyed byte cache keeps the
            // result under its owning family either way.
            val stillActiveFamily = { host.family()?.id?.equals(familyId, ignoreCase = true) == true }
            try {
                // (announcement, plaintext, pending404): a 404 fetch is the pending state, never thrown.
                val (announcement, plaintext, pending404) = withContext(Dispatchers.IO) {
                    val c = host.client()
                    val announcements = c.blobAnnouncements(id)
                    val ann = announcements.firstOrNull { Hex.encode(it.blobId) == blobId }
                    if (ann != null && ann.deleted) {
                        return@withContext Triple(ann, null, false)
                    }
                    val (status, bytes) = c.fetchChatBlob(id, blobId)
                    if (status == 404) {
                        return@withContext Triple(ann, null, true)
                    }
                    if (ann == null) throw ChatMediaError.NoKeyWrap()
                    if (bytes == null) throw ChatMediaError.DecryptFailed()
                    val blobKey = ChatMedia.unwrapBlobKey(ann.keyWraps, id.memberPubkey, id.memberSecret)
                    Triple(ann, ChatMedia.decryptBlob(bytes, blobKey), false)
                }
                val kind = announcement?.kind
                if (pending404) {
                    if (stillActiveFamily()) host.update {
                        it.copy(chatMediaByBlob = it.chatMediaByBlob + (blobId to ChatMediaResolutionUi(
                            ChatMedia.resolveMediaState(announcement, 404, false), kind,
                        )))
                    }
                    return@launch
                }
                if (announcement != null && announcement.deleted) {
                    if (stillActiveFamily()) host.update {
                        it.copy(chatMediaByBlob = it.chatMediaByBlob + (blobId to ChatMediaResolutionUi(ChatMediaState.REMOVED, announcement.kind)))
                    }
                    return@launch
                }
                if (plaintext == null) throw ChatMediaError.DecryptFailed()
                chatMediaCache[cacheKey] = plaintext
                if (kind == "video") {
                    val file = withContext(Dispatchers.IO) {
                        val ext = if ((announcement?.filename ?: "").lowercase().endsWith(".webm")) "webm" else "mp4"
                        val f = java.io.File(host.app.cacheDir, FamilyStateManifest.chatMediaFileName(familyId, blobId, ext))
                        if (!f.exists()) f.writeBytes(plaintext)
                        f
                    }
                    if (!stillActiveFamily()) return@launch
                    host.update {
                        it.copy(
                            chatMediaByBlob = it.chatMediaByBlob + (blobId to ChatMediaResolutionUi(ChatMediaState.READY, kind)),
                            chatMediaVideoUris = it.chatMediaVideoUris + (blobId to android.net.Uri.fromFile(file).toString()),
                        )
                    }
                } else {
                    val bmp = decodeReceivedImage(plaintext)
                    if (bmp != null) {
                        if (stillActiveFamily()) host.update {
                            it.copy(
                                chatMediaByBlob = it.chatMediaByBlob + (blobId to ChatMediaResolutionUi(ChatMediaState.READY, kind)),
                                chatMediaImages = it.chatMediaImages + (blobId to bmp),
                            )
                        }
                    } else {
                        if (stillActiveFamily()) host.update {
                            it.copy(chatMediaByBlob = it.chatMediaByBlob + (blobId to ChatMediaResolutionUi(ChatMediaState.READY, kind)))
                        }
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("TinyWebChatMedia", "chat media resolve failed blob=${blobId.take(8)}: ${HumanError.detail(e)}")
                val message = (e as? ChatMediaError)?.plainMessage ?: e.message
                if (stillActiveFamily()) host.update {
                    it.copy(chatMediaByBlob = it.chatMediaByBlob + (blobId to ChatMediaResolutionUi(
                        ChatMedia.resolveMediaState(null, 200, true), null, message,
                    )))
                }
            }
        }
    }

    fun toggleReaction(line: ChatLine, emoji: String) {
        val s = state
        host.run {
            val id = host.signedIn()
            val existing = try { host.client().reactions(id, s.chatContext, line.id) } catch (e: Exception) { emptyList() }
            val mine = existing.firstOrNull { it.actorHex.equals(id.memberHex(), true) && !it.removed }
            val now = maxOf(System.currentTimeMillis() / 1000, (mine?.updatedAt ?: 0L) + 1)
            val env = if (mine != null && mine.emoji == emoji) Records.buildReactionEnvelope(id, line.id, s.chatContext, "", true, now)
                else Records.buildReactionEnvelope(id, line.id, s.chatContext, emoji, false, now)
            host.client().submitContent(id, env); loadChatInternal()
        }
    }
}

/** What the composer says when the box retired this phone's group session (iOS wording). */
internal const val GROUP_KEYS_ROTATED = "Group keys rotated. Press Send again."

/** The box's answer to a message sealed for other readers than the chat has now. */
private const val READERS_CHANGED = 409
