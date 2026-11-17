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
import win.tinyweb.wire.Hex
import win.tinyweb.wire.Identity
import win.tinyweb.wire.NodeClient
import win.tinyweb.wire.NodeUser
import win.tinyweb.wire.TinyMessage

data class ChatLine(
    val text: String?,
    val mine: Boolean,
    val timestamp: Long,
    val undecryptable: Boolean = false,
)

data class UiState(
    val identity: Identity? = null,
    val nodeUrl: String = "http://10.0.2.2:8000",
    val busy: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
    val pairingCode: String? = null,
    val enrollmentStatus: String? = null,
    val members: List<NodeUser> = emptyList(),
    val chatPartner: NodeUser? = null,
    val chatLines: List<ChatLine> = emptyList(),
)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val store = IdentityStore(app)
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state

    init {
        val saved = store.load()
        if (saved != null) {
            _state.update { it.copy(identity = saved, nodeUrl = saved.nodeBaseUrl.ifEmpty { it.nodeUrl }) }
            if (saved.enrolled) refreshMembers()
        }
    }

    private fun client(): NodeClient = NodeClient(_state.value.nodeUrl)

    fun setNodeUrl(url: String) = _state.update { it.copy(nodeUrl = url.trim()) }

    private fun run(block: suspend () -> Unit) {
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { block() }
            } catch (e: Exception) {
                _state.update { it.copy(error = e.message ?: e.toString()) }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    fun setupFounder(name: String) = run {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "Enter your name first." }
        val nodeUrl = _state.value.nodeUrl
        val identity = Identity.generate(trimmed)
        val c = NodeClient(nodeUrl)
        val (fresh, count) = c.setupStatus()
        check(fresh && count == 0) { "This node already has a family ($count members). Use Join instead." }
        val (recoveryPub, recoverySec) = Crypto.generateEd25519Keypair()
        c.setupFounder(identity, recoveryPub)
        val enrolled = identity.copy(enrolled = true, nodeBaseUrl = nodeUrl)
        store.save(enrolled, Hex.encode(recoverySec))
        _state.update {
            it.copy(identity = enrolled, notice = "Founder setup complete. You are the first member.")
        }
        refreshMembers()
    }

    fun beginJoin(name: String) = run {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "Enter your name first." }
        val nodeUrl = _state.value.nodeUrl
        val identity = Identity.generate(trimmed)
        val c = NodeClient(nodeUrl)
        val result = c.enrollBegin(identity)
        store.save(identity.copy(enrolled = false, nodeBaseUrl = nodeUrl), null)
        _state.update {
            it.copy(
                identity = identity.copy(nodeBaseUrl = nodeUrl),
                pairingCode = result.code,
                enrollmentStatus = "pending",
                notice = "Show this pairing code to a parent member. They look it up and approve in person.",
            )
        }
    }

    fun pollEnrollment() = run {
        val code = _state.value.pairingCode ?: error("No pairing in progress.")
        val identity = _state.value.identity ?: error("No identity.")
        val status = client().enrollStatus(code)
        _state.update { it.copy(enrollmentStatus = status.status) }
        if (status.status == "approved") {
            val enrolled = identity.copy(enrolled = true)
            store.save(enrolled, store.recoverySecretHex())
            _state.update {
                it.copy(identity = enrolled, notice = "Approved — welcome to the family.")
            }
            refreshMembers()
        }
    }

    fun refreshMembers() {
        val identity = _state.value.identity ?: return
        if (!identity.enrolled) return
        run {
            val users = client().users(identity)
            _state.update { it.copy(members = users) }
        }
    }

    fun openChat(partner: NodeUser) {
        _state.update { it.copy(chatPartner = partner) }
        loadConversation()
    }

    fun closeChat() = _state.update { it.copy(chatPartner = null, chatLines = emptyList()) }

    fun loadConversation() {
        val identity = _state.value.identity ?: return
        val partner = _state.value.chatPartner ?: return
        run {
            val messages = client().conversation(identity, identity.memberHex(), partner.pubkeyHex)
            val lines = messages.sortedBy { it.header.timestamp }.map { msg ->
                val mine = msg.header.senderPubkey.contentEquals(identity.memberPubkey)
                val text = Chat.decryptDirectMessage(msg, identity)
                ChatLine(
                    text = text,
                    mine = mine,
                    timestamp = msg.header.timestamp,
                    undecryptable = text == null,
                )
            }
            _state.update { it.copy(chatLines = lines) }
        }
    }

    fun sendMessage(text: String) {
        val identity = _state.value.identity ?: return
        val partner = _state.value.chatPartner ?: return
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        run {
            val now = System.currentTimeMillis() / 1000
            val msg = Chat.buildDirectMessage(identity, Hex.decode(partner.pubkeyHex), trimmed, now)
            client().submitMessage(identity, msg)
            loadConversationInternal()
        }
    }

    private suspend fun loadConversationInternal() {
        val identity = _state.value.identity ?: return
        val partner = _state.value.chatPartner ?: return
        val messages = client().conversation(identity, identity.memberHex(), partner.pubkeyHex)
        val lines = messages.sortedBy { it.header.timestamp }.map { msg ->
            val mine = msg.header.senderPubkey.contentEquals(identity.memberPubkey)
            val text = Chat.decryptDirectMessage(msg, identity)
            ChatLine(text = text, mine = mine, timestamp = msg.header.timestamp, undecryptable = text == null)
        }
        _state.update { it.copy(chatLines = lines) }
    }

    fun resetIdentity() {
        store.clear()
        _state.update { UiState(nodeUrl = it.nodeUrl) }
    }
}
