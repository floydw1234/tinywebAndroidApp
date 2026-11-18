package win.tinyweb.tinyweb

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import win.tinyweb.wire.Chat
import win.tinyweb.wire.Crypto
import win.tinyweb.wire.GroupSessions
import win.tinyweb.wire.Hex
import win.tinyweb.wire.Identity
import win.tinyweb.wire.NodeClient
import win.tinyweb.wire.NodeGroup
import win.tinyweb.wire.NodeUser
import win.tinyweb.wire.PayloadV2
import win.tinyweb.wire.Records
import win.tinyweb.wire.ThreadIds
import win.tinyweb.wire.TinyMessage

data class ReactionBadge(val emoji: String, val count: Int, val mine: Boolean, val actors: List<String>)

data class ChatLine(
    val id: String, val text: String?, val mine: Boolean, val senderName: String,
    val timestamp: Long, val undecryptable: Boolean = false,
    val reactions: List<ReactionBadge> = emptyList(),
    val replyToId: String? = null, val replyPreview: String? = null,
)

enum class Screen { FIRST_RUN, PENDING, HOUSE, LIVING_ROOM, KITCHEN, BEDROOM, CHAT, SETTINGS, ADD_FAMILY }

data class UiState(
    val families: List<Family> = emptyList(), val activeFamily: Int = 0,
    val screen: Screen = Screen.FIRST_RUN, val nodeUrl: String = "http://10.0.2.2:8000",
    val busy: Boolean = false, val error: String? = null, val notice: String? = null,
    val pairingCode: String? = null, val enrollmentStatus: String? = null,
    val members: List<NodeUser> = emptyList(), val groups: List<NodeGroup> = emptyList(),
    val bulletin: NodeGroup? = null, val badges: Map<String, Int> = emptyMap(),
    val chatTitle: String = "", val chatContext: String = "", val chatGroup: NodeGroup? = null,
    val chatPartner: NodeUser? = null, val bedroomMember: NodeUser? = null,
    val chatLines: List<ChatLine> = emptyList(), val replyTo: ChatLine? = null,
    val events: List<NodeClient.EventRow> = emptyList(),
    val enabledApps: List<String>? = null, val configWarning: Boolean = false,
    val configRefusal: String? = null,
) {
    val identity: Identity? get() = families.getOrNull(activeFamily)?.identity
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val store = FamilyStore(app)
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state
    private var groupSessions: GroupSessions? = null
    private var configRefusalShown = false

    init {
        val fams = store.loadAll(); val active = store.activeIndex().coerceIn(0, maxOf(0, fams.size - 1))
        val enrolled = fams.getOrNull(active)?.identity?.enrolled == true
        _state.update { it.copy(families = fams, activeFamily = active, screen = if (enrolled) Screen.HOUSE else if (fams.isEmpty()) Screen.FIRST_RUN else Screen.PENDING, nodeUrl = fams.getOrNull(active)?.identity?.nodeBaseUrl?.ifEmpty { it.nodeUrl } ?: it.nodeUrl) }
        if (enrolled) loadHouse()
    }

    private fun family(): Family? = _state.value.families.getOrNull(_state.value.activeFamily)
    private fun identity(): Identity? = family()?.identity
    private fun client(): NodeClient = NodeClient(identity()?.nodeBaseUrl?.ifEmpty { _state.value.nodeUrl } ?: _state.value.nodeUrl)
    private fun persist() { val s = _state.value; store.saveAll(s.families, s.activeFamily) }
    fun setNodeUrl(url: String) = _state.update { it.copy(nodeUrl = url.trim()) }

    private fun run(block: suspend () -> Unit) {
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try { withContext(Dispatchers.IO) { block() } }
            catch (e: Exception) { _state.update { it.copy(error = e.message ?: e.toString()) } }
            finally { _state.update { it.copy(busy = false) } }
        }
    }

    // ---- first run / enrollment (K1 flow, now per-family) ----

    fun setupFounder(name: String) = run {
        val trimmed = name.trim(); require(trimmed.isNotEmpty()) { "Enter your name first." }
        val nodeUrl = _state.value.nodeUrl; val id = Identity.generate(trimmed); val c = NodeClient(nodeUrl)
        val (fresh, count) = c.setupStatus()
        check(fresh && count == 0) { "This node already has a family ($count members). Use Join instead." }
        val (recoveryPub, recoverySec) = Crypto.generateEd25519Keypair()
        c.setupFounder(id, recoveryPub)
        val fam = Family(id.copy(enrolled = true, nodeBaseUrl = nodeUrl), Hex.encode(recoverySec))
        fam.lastEntered["__init__"] = System.currentTimeMillis() / 1000
        val fams = _state.value.families + fam
        _state.update { it.copy(families = fams, activeFamily = fams.lastIndex, screen = Screen.HOUSE, notice = "Founder setup complete. You are the first member.", pairingCode = null) }
        groupSessions = GroupSessions(fam.identity); persist(); loadHouseInternal()
    }

    fun beginJoin(name: String) = run {
        val trimmed = name.trim(); require(trimmed.isNotEmpty()) { "Enter your name first." }
        val nodeUrl = _state.value.nodeUrl; val id = Identity.generate(trimmed); val c = NodeClient(nodeUrl)
        val result = c.enrollBegin(id)
        val fam = Family(id.copy(enrolled = false, nodeBaseUrl = nodeUrl), null)
        fam.lastEntered["__init__"] = System.currentTimeMillis() / 1000
        val fams = _state.value.families + fam
        _state.update { it.copy(families = fams, activeFamily = fams.lastIndex, screen = Screen.PENDING, pairingCode = result.code, enrollmentStatus = "pending", notice = "Show this pairing code to a parent member. They look it up and approve in person.") }
        groupSessions = null; persist()
    }

    fun pollEnrollment() = run {
        val code = _state.value.pairingCode ?: error("No pairing in progress.")
        val id = identity() ?: error("No identity.")
        val status = client().enrollStatus(code)
        _state.update { it.copy(enrollmentStatus = status.status) }
        if (status.status == "approved") {
            val fams = _state.value.families.toMutableList()
            fams[_state.value.activeFamily] = Family(id.copy(enrolled = true), family()?.recoverySecretHex, family()?.lastEntered ?: mutableMapOf(), family()?.ownTexts ?: mutableMapOf())
            _state.update { it.copy(families = fams, screen = Screen.HOUSE, notice = "Approved — welcome to the family.") }
            groupSessions = GroupSessions(fams[_state.value.activeFamily].identity); persist(); loadHouseInternal()
        }
    }

    // ---- House ----

    fun loadHouse() = run { loadHouseInternal() }

    private suspend fun loadHouseInternal() {
        val id = identity() ?: return; if (!id.enrolled) return
        if (groupSessions == null) groupSessions = GroupSessions(id)
        val c = client(); val users = c.users(id)
        val groups = try { c.groups(id) } catch (e: Exception) { emptyList() }
        val cfg = c.householdConfig(id)
        val fam = family()!!
        if (!fam.lastEntered.containsKey("__init__")) fam.lastEntered["__init__"] = System.currentTimeMillis() / 1000
        // Bulletin: all-member group; create it if missing.
        var bulletin = groups.firstOrNull { g -> g.membersHex.map { it.lowercase() }.sorted() == users.map { it.pubkeyHex.lowercase() }.sorted() && users.size > 1 }
        if (bulletin == null && users.size > 1) {
            try { bulletin = c.createGroup(id, "Living Room", users.map { it.pubkeyHex }) } catch (e: Exception) { /* surfaced via empty bulletin */ }
        }
        val allGroups = if (bulletin != null && groups.none { it.groupIdHex == bulletin.groupIdHex }) groups + bulletin else groups
        // Badges: items newer than last-entered per door/thread.
        val badges = mutableMapOf<String, Int>()
        try {
            val recent = c.recentMessages(id, id.memberHex(), 100)
            for (u in users) {
                if (u.pubkeyHex.equals(id.memberHex(), true)) continue
                val since = fam.lastEntered[u.pubkeyHex.lowercase()] ?: fam.lastEntered["__init__"] ?: 0L
                badges[u.pubkeyHex.lowercase()] = recent.count { it.sessionId.isEmpty() && it.header.timestamp > since && (it.header.senderPubkey.contentEquals(Hex.decode(u.pubkeyHex))) }
            }
            val b = bulletin
            if (b != null) {
                val since = fam.lastEntered[b.groupIdHex.lowercase()] ?: fam.lastEntered["__init__"] ?: 0L
                badges[b.groupIdHex.lowercase()] = recent.count { it.sessionId.isNotEmpty() && Hex.encode(it.header.groupId).equals(b.groupIdHex, true) && it.header.timestamp > since && !it.header.senderPubkey.contentEquals(id.memberPubkey) }
            }
        } catch (e: Exception) { /* badges are best-effort */ }
        _state.update { it.copy(members = users, groups = allGroups, bulletin = bulletin, badges = badges, enabledApps = cfg, configWarning = cfg == null) }
        persist()
    }

    fun enterBedroom(member: NodeUser) {
        markEntered(member.pubkeyHex)
        _state.update { it.copy(bedroomMember = member, screen = Screen.BEDROOM) }
    }

    fun openLivingRoom() { _state.update { it.copy(screen = Screen.LIVING_ROOM) }; loadHouse() }
    fun openKitchen() { _state.update { it.copy(screen = Screen.KITCHEN) }; loadEvents() }
    fun openSettings() { _state.update { it.copy(screen = Screen.SETTINGS) }; loadHouse() }
    fun goHouse() { _state.update { it.copy(screen = Screen.HOUSE, replyTo = null) }; loadHouse() }

    private fun markEntered(key: String) {
        val fam = family() ?: return
        fam.lastEntered[key.lowercase()] = System.currentTimeMillis() / 1000
        _state.update { it.copy(badges = it.badges - key.lowercase()) }; persist()
    }

    // ---- Chat (1:1 + group), reactions, replies ----

    fun openDirectChat(partner: NodeUser) {
        markEntered(partner.pubkeyHex)
        _state.update { it.copy(chatPartner = partner, chatGroup = null, chatTitle = partner.username, chatContext = ThreadIds.dmContext(partner.pubkeyHex), screen = Screen.CHAT, replyTo = null) }
        loadChat()
    }

    fun openGroupChat(group: NodeGroup) {
        markEntered(group.groupIdHex)
        _state.update { it.copy(chatGroup = group, chatPartner = null, chatTitle = group.name, chatContext = ThreadIds.groupContext(group.groupIdHex), screen = Screen.CHAT, replyTo = null) }
        loadChat()
    }

    fun setReply(line: ChatLine?) = _state.update { it.copy(replyTo = line) }

    fun loadChat() = run { loadChatInternal() }

    private suspend fun loadChatInternal() {
        val id = identity() ?: return; val s = _state.value; val c = client()
        val raw: List<TinyMessage>
        val group = s.chatGroup
        if (group != null) {
            // Accept pending shares, then filter recent by group.
            try {
                for (f in c.contentRecent(id, id.deviceHex(), win.tinyweb.wire.ContentTypes.GROUP_KEY_SHARE, 200)) groupSessions?.acceptShare(f.envelope)
            } catch (e: Exception) { }
            raw = c.recentMessages(id, id.memberHex(), 100).filter { it.sessionId.isNotEmpty() && Hex.encode(it.header.groupId).equals(group.groupIdHex, true) }
        } else {
            val partner = s.chatPartner ?: return
            raw = c.conversation(id, id.memberHex(), partner.pubkeyHex).filter { it.sessionId.isEmpty() }
        }
        val sorted = raw.sortedWith(compareBy({ it.header.timestamp }, { it.messageIndex }))
        val names = _state.value.members.associate { it.pubkeyHex.lowercase() to it.username }
        val byId = mutableMapOf<String, ChatLine>()
        val lines = sorted.map { msg ->
            val mine = msg.header.senderPubkey.contentEquals(id.memberPubkey)
            val rawText: String? = if (group != null) {
                if (mine) family()?.ownTexts?.get(ThreadIds.itemId(msg)) ?: groupSessions?.decrypt(msg)
                else groupSessions?.decrypt(msg)
            } else Chat.decryptDirectMessage(msg, id)
            val parsed = rawText?.let { PayloadV2.parse(it) }
            val line = ChatLine(
                id = ThreadIds.itemId(msg), text = parsed?.text, mine = mine,
                senderName = if (mine) "You" else names[Hex.encode(msg.header.senderPubkey).lowercase()] ?: Hex.encode(msg.header.senderPubkey).take(8),
                timestamp = msg.header.timestamp, undecryptable = rawText == null, replyToId = parsed?.replyTo,
            )
            byId[line.id] = line; line
        }.map { line -> line.copy(replyPreview = line.replyToId?.let { byId[it]?.let { q -> "${q.senderName}: ${q.text?.take(60) ?: "…"}" } }) }
        // Reactions for this context.
        val badgesByTarget = mutableMapOf<String, MutableList<ReactionBadge>>()
        try {
            val rows = c.reactions(id, s.chatContext).filter { !it.removed }
            for ((target, rs) in rows.groupBy { it.targetId }) {
                badgesByTarget[target] = rs.groupBy { it.emoji }.map { (emoji, rs2) ->
                    ReactionBadge(emoji, rs2.size, rs2.any { it.actorHex.equals(id.memberHex(), true) }, rs2.map { it.actorHex })
                }.toMutableList()
            }
        } catch (e: Exception) { }
        _state.update { it.copy(chatLines = lines.map { l -> l.copy(reactions = badgesByTarget[l.id] ?: emptyList()) }) }
    }

    fun sendMessage(text: String) {
        val id = identity() ?: return; val trimmed = text.trim(); if (trimmed.isEmpty()) return
        val s = _state.value; val replyId = s.replyTo?.id; val payload = PayloadV2.encode(trimmed, replyId)
        run {
            val c = client(); val now = System.currentTimeMillis() / 1000
            val group = s.chatGroup
            if (group != null) {
                val gs = groupSessions ?: GroupSessions(id).also { groupSessions = it }
                var session = gs.ownSession(group.groupIdHex)
                if (session == null) {
                    val (created, root) = gs.createOwn(Hex.decode(group.groupIdHex))
                    session = created
                    val recipients = try { c.groupShareRecipients(id, group.groupIdHex) } catch (e: Exception) { emptyList() }
                    for ((mHex, dHex) in recipients) {
                        try { c.submitContent(id, Chat.buildShareEnvelope(id, Hex.decode(mHex), Hex.decode(dHex), Hex.decode(group.groupIdHex), created.sessionId, root, now)) } catch (e: Exception) { }
                    }
                    // Also share to own device so own session is on record.
                }
                val msg = Chat.buildSessionMessage(id, session, group.membersHex.map { Hex.decode(it) }, payload, now)
                family()?.ownTexts?.put(ThreadIds.itemId(msg), trimmed)
                c.submitMessage(id, msg); persist()
            } else {
                val partner = s.chatPartner ?: return@run
                c.submitMessage(id, Chat.buildDirectMessage(id, Hex.decode(partner.pubkeyHex), payload, now))
            }
            _state.update { it.copy(replyTo = null) }
            loadChatInternal()
        }
    }

    fun toggleReaction(line: ChatLine, emoji: String) {
        val id = identity() ?: return; val s = _state.value
        run {
            val existing = try { client().reactions(id, s.chatContext, line.id) } catch (e: Exception) { emptyList() }
            val mine = existing.firstOrNull { it.actorHex.equals(id.memberHex(), true) && !it.removed }
            val now = maxOf(System.currentTimeMillis() / 1000, (mine?.updatedAt ?: 0L) + 1)
            val env = if (mine != null && mine.emoji == emoji) Records.buildReactionEnvelope(id, line.id, s.chatContext, "", true, now)
                else Records.buildReactionEnvelope(id, line.id, s.chatContext, emoji, false, now)
            client().submitContent(id, env); loadChatInternal()
        }
    }

    // ---- Kitchen ----

    fun loadEvents() = run {
        val id = identity() ?: return@run
        val evs = client().events(id)
        _state.update { it.copy(events = evs) }
    }

    fun createEvent(title: String, startUnix: Long, endUnix: Long) {
        val id = identity() ?: return
        run {
            require(title.trim().isNotEmpty()) { "Event needs a title." }
            require(endUnix >= startUnix) { "Event end is before its start." }
            val now = System.currentTimeMillis() / 1000
            val env = Records.buildEventEnvelope(id, Records.newEvent(id, title.trim(), startUnix, endUnix, now))
            client().submitContent(id, env)
            _state.update { it.copy(notice = "Event created.") }
            val evs = client().events(id); _state.update { it.copy(events = evs) }
        }
    }

    // ---- Families + household config ----

    fun switchFamily(index: Int) {
        if (index == _state.value.activeFamily) return
        groupSessions = null; configRefusalShown = false
        val fams = _state.value.families; val id = fams.getOrNull(index)?.identity
        _state.update { it.copy(activeFamily = index, screen = if (id?.enrolled == true) Screen.HOUSE else Screen.PENDING, members = emptyList(), groups = emptyList(), bulletin = null, chatLines = emptyList(), replyTo = null) }
        persist(); if (id?.enrolled == true) loadHouse()
    }

    fun addFamily() = _state.update { it.copy(screen = Screen.ADD_FAMILY, pairingCode = null) }

    fun setEnabledApps(apps: List<String>) {
        val id = identity() ?: return
        run {
            val (code, body) = client().setHouseholdConfig(id, apps)
            if (code in 200..299) {
                _state.update { it.copy(enabledApps = apps, configRefusal = null, notice = "Household sections updated.") }
            } else if (!configRefusalShown) {
                configRefusalShown = true
                val msg = NodeClient.extractJsonString(body, "error") ?: "The node refused that change (HTTP $code)."
                _state.update { it.copy(configRefusal = msg) }
            }
        }
    }

    fun resetAll() { store.clear(); groupSessions = null; _state.update { UiState(nodeUrl = it.nodeUrl) } }
}
