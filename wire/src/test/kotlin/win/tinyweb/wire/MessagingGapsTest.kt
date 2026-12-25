package win.tinyweb.wire

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicReference

/** Audit P1 #16-18: conversations route, GroupMessage fields 3-4, type 173 field 10. */
class MessagingGapsTest {

    // ConversationList, encoded independently of the production writer:
    // summary 1 partner=00..1f ts=1700000123 unread=7 preview="hello preview";
    // summary 2 partner=ab*32 ts=1700000000 (unread/preview default-elided); total=2.
    private val convListHex =
        "0a390a20000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f10fbe2cfaa061807220d68656c6c6f20707265766965770a280a20abababababababababababababababababababababababababababababababab1080e2cfaa061002"

    // GroupMessage text="hi group" group=22*16 media=deadbeef00112233 reply_to_timestamp=1700000999.
    private val groupMessageHex =
        "0a0868692067726f75701210222222222222222222222222222222221a08deadbeef0011223320e7e9cfaa06"

    // GroupCallNote fields 1-9 plus field 10 media="video" (kind=started, created=1000).
    private val groupCallVideoHex =
        "0a10303030303030303030303030303030301210414141414141414141414141414141411a0773746172746564222001010101010101010101010101010101010101010101010101010101010101012a20020202020202020202020202020202020202020202020202020202020202020230e8074a40030303030303030303030303030303030303030303030303030303030303030303030303030303030303030303030303030303030303030303030303030303035205766964656f"

    @Test fun conversationListParsesBoxShapeAndRoundTrips() {
        val bytes = Hex.decode(convListHex)
        val list = ConversationList.parse(bytes)
        assertEquals(2, list.totalCount)
        assertEquals(2, list.conversations.size)
        val first = list.conversations[0]
        assertEquals((0 until 32).map { it.toByte() }, first.partnerPubkey.toList())
        assertEquals(1700000123L, first.lastMessageTimestamp)
        assertEquals(7, first.unreadCount)
        assertEquals("hello preview", String(first.lastMessagePreview, Charsets.UTF_8))
        val second = list.conversations[1]
        assertEquals(ByteArray(32) { 0xAB.toByte() }.toList(), second.partnerPubkey.toList())
        assertEquals(1700000000L, second.lastMessageTimestamp)
        assertEquals(0, second.unreadCount)
        assertTrue(second.lastMessagePreview.isEmpty())
        assertEquals(convListHex, Hex.encode(list.serialize()))
        assertEquals(list.conversations.map { Hex.encode(it.partnerPubkey) },
            ConversationList.parseList(bytes).map { Hex.encode(it.partnerPubkey) })
    }

    @Test fun conversationsRouteIsSignedGetWithUserQueryAndProtobufReply() {
        val seenMethod = AtomicReference<String?>(null)
        val seenPath = AtomicReference<String?>(null)
        val seenQuery = AtomicReference<String?>(null)
        val seenSigned = AtomicReference<String?>(null)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            seenMethod.set(ex.requestMethod)
            seenPath.set(ex.requestURI.path)
            seenQuery.set(ex.requestURI.rawQuery)
            seenSigned.set(ex.requestHeaders.getFirst("X-User-Pubkey"))
            val body = Hex.decode(convListHex)
            ex.responseHeaders.set("Content-Type", "application/x-protobuf")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val me = Identity.generate("Alice")
            val rows = NodeClient("http://127.0.0.1:${server.address.port}")
                .conversations(me, me.memberHex())
            assertEquals("GET", seenMethod.get())
            assertEquals("/messages/conversations", seenPath.get())
            assertEquals("user=${me.memberHex()}", seenQuery.get())
            assertEquals(me.memberHex(), seenSigned.get()?.lowercase())
            assertEquals(2, rows.size)
            assertEquals(1700000123L, rows[0].lastMessageTimestamp)
        } finally {
            server.stop(0)
        }
    }

    @Test fun groupMessageFields3And4ParseAndRoundTrip() {
        val bytes = Hex.decode(groupMessageHex)
        val payload = GroupMessagePayload.parse(bytes)
        assertEquals("hi group", payload.text)
        assertEquals(ByteArray(16) { 0x22 }.toList(), payload.groupId.toList())
        assertEquals("deadbeef00112233", Hex.encode(payload.mediaRef))
        assertEquals(1700000999L, payload.replyToTimestamp)
        assertEquals(groupMessageHex, Hex.encode(payload.serialize()))
    }

    @Test fun groupMessageLegacyFields1And2DefaultMediaAndReply() {
        val legacy = GroupMessagePayload("old", ByteArray(16) { 0x11 }).serialize()
        val parsed = GroupMessagePayload.parse(legacy)
        assertEquals("old", parsed.text)
        assertTrue(parsed.mediaRef.isEmpty())
        assertEquals(0L, parsed.replyToTimestamp)
        // A fields-1-2-only encoding parses with the same defaults.
        val manual = ProtoWriter.concat(
            ProtoWriter.stringField(1, "old"),
            ProtoWriter.bytesField(2, ByteArray(16) { 0x11 }),
        )
        assertEquals(manual.toList(), legacy.toList())
    }

    @Test fun groupSessionRoundTripCarriesMediaRefAndReplyTimestamp() {
        val alice = Identity.generate("Alice"); val bob = Identity.generate("Bob")
        val groupId = ByteArray(16) { 0x22 }
        val aliceSessions = GroupSessions(alice); val bobSessions = GroupSessions(bob)
        val (sender, root) = aliceSessions.createOwn(groupId)
        val shareEnv = Chat.buildShareEnvelope(alice, bob.memberPubkey, bob.devicePubkey, groupId, sender.sessionId, root, 1700000000L)
        assertEquals(Hex.encode(sender.sessionId), bobSessions.acceptShare(shareEnv))
        val mediaRef = Hex.decode("deadbeef00112233")
        val msg = Chat.buildSessionMessage(
            alice, sender, listOf(alice.memberPubkey, bob.memberPubkey),
            "photo attached", 1700000001L,
            mediaRef = mediaRef, replyToTimestamp = 1700000999L,
        )
        val opened = bobSessions.decryptPayload(msg)
        assertEquals("photo attached", opened?.text)
        assertEquals("deadbeef00112233", opened?.let { Hex.encode(it.mediaRef) })
        assertEquals(1700000999L, opened?.replyToTimestamp)
        assertEquals(groupId.toList(), opened?.groupId?.toList())
        assertEquals("photo attached", bobSessions.decrypt(msg))
    }

    /** Dec 25, bug 2: a retired session is dropped so the next send rotates. */
    @Test fun aRetiredSessionIsRecognisedAndDroppedSoTheNextSendRotates() {
        val alice = Identity.generate("Alice")
        val groupId = ByteArray(16) { 0x33 }
        val sessions = GroupSessions(alice)
        val (first, _) = sessions.createOwn(groupId)
        val retired = NodeHttpException("message submit", 403,
            """{"error":"Session retired: it does not reach every device in the group; rotate the session"}""")
        assertTrue(GroupSessions.isSessionRetired(retired))
        assertTrue(GroupSessions.isSessionRetired(NodeHttpException("message submit", 403,
            """{"error":"Session retired by a membership change; rotate the session"}""")))
        assertFalse(GroupSessions.isSessionRetired(NodeHttpException("message submit", 403, """{"error":"Sender is not a group member"}""")))
        assertFalse(GroupSessions.isSessionRetired(NodeHttpException("message submit", 500, """{"error":"retired"}""")))
        assertFalse(GroupSessions.isSessionRetired(IllegalStateException("retired")))

        sessions.dropOwn(Hex.encode(groupId).uppercase())
        assertNull(sessions.ownSession(Hex.encode(groupId)))
        val (second, _) = sessions.createOwn(groupId)
        assertFalse(first.sessionId.contentEquals(second.sessionId))
    }

    @Test fun groupCallNoteField10ParsesAndSurvivesEnvelopeRoundTrip() {
        val parsed = GroupCallNote.parse(Hex.decode(groupCallVideoHex))
        assertEquals("started", parsed.kind)
        assertEquals("video", parsed.media)
        assertEquals(1000L, parsed.createdAt)

        val alice = Identity.generate("Alice")
        val env = GroupCalls.buildNoteEnvelope(
            alice,
            GroupCallNote(
                ByteArray(16) { 0x30 }, ByteArray(16) { 0x41 }, GroupCalls.KIND_STARTED,
                createdAt = 1000, media = GroupCalls.MEDIA_VIDEO,
            ),
        )
        val record = GroupCallNote.parse(env.payloadCiphertext)
        assertEquals("video", record.media)
        assertTrue(GroupCalls.verifyNote(record))
        // Field 10 is outside the TWGCALL digest (fields 1-8): changing it
        // alone does not change what the signature covers, as on iOS/the box.
        assertTrue(GroupCalls.verifyNote(record.copy(media = GroupCalls.MEDIA_VOICE)))
        assertEquals("video", GroupCallNote.parse(record.serialize()).media)
    }

    @Test fun groupCallNoteMediaOnlyOnStartAndDefaultsToVoiceInRoster() {
        val alice = Identity.generate("Alice"); val bob = Identity.generate("Bob")
        val groupId = ByteArray(16) { 0x30 }; val callId = ByteArray(16) { 0x41 }
        val joinedEnv = GroupCalls.buildNoteEnvelope(
            bob, GroupCallNote(groupId, callId, GroupCalls.KIND_JOINED, createdAt = 1010, media = "video"),
        )
        assertEquals("", GroupCallNote.parse(joinedEnv.payloadCiphertext).media)

        fun built(actor: Identity, kind: String, at: Long, media: String = ""): GroupCallNote =
            GroupCallNote.parse(GroupCalls.buildNoteEnvelope(
                actor, GroupCallNote(groupId, callId, kind, createdAt = at, media = media),
            ).payloadCiphertext)

        val videoRoster = GroupCallRoster(Hex.encode(groupId))
        assertTrue(videoRoster.apply(built(alice, GroupCalls.KIND_STARTED, 1000, "video")))
        assertEquals("video", videoRoster.media)
        assertTrue(videoRoster.apply(built(bob, GroupCalls.KIND_JOINED, 1010)))
        assertEquals("video", videoRoster.media)

        // A start note with no field 10 (box/older writer) folds as voice.
        val voiceRoster = GroupCallRoster(Hex.encode(groupId))
        assertTrue(voiceRoster.apply(built(alice, GroupCalls.KIND_STARTED, 1000)))
        assertEquals("voice", voiceRoster.media)
        assertEquals("", built(alice, GroupCalls.KIND_STARTED, 1000).media)
    }
}
