package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Brief A2/A3: decoder fixtures for all four monitoring replies, visibility shapes, mapping, presentation, gating. Mirrors the iPhone's MonitoringTests + MonitoringVisibilityTests. */
class MonitoringTest {

    private val kid = "a".repeat(64)
    private val peer = "b".repeat(64)
    private val digest = "c".repeat(64)
    private val founder = "f".repeat(64)
    private val groupHex = "abcd"

    private fun recordJSON(id: Int, messageId: String, session: String?): String {
        val sessionField = if (session != null) "\"session_id\": \"$session\"," else "\"session_id\": null,"
        return """
        {"id": $id, "message_id": "$messageId", "group_id": "$groupHex",
         "sender_member_pubkey": "$kid", "sender_device_pubkey": null,
         "timestamp": 1764800000,
         "envelope": {"version": 1, "timestamp": 1764800000,
           "sender_pubkey": "$kid", "recipients_pubkey": ["$peer"],
           "group_id": "$groupHex", "payload_nonce": "00", "ephemeral_pubkey": "00",
           "payload_ciphertext": "00",
           "keywraps": [{"recipient_pubkey": "$peer", "key_nonce": "00", "wrapped_key": "00"}],
           "signature": "00", $sessionField "message_index": 0}}
        """.trimIndent()
    }

    @Test fun conversationsDecodeAndSort() {
        val json = """{"member_pubkey": "$kid", "level": "recipients_and_times", "conversations": [
          {"group_id": "11", "kind": "dm", "counterparties": ["$peer"], "last_activity": 100, "message_count": 2},
          {"group_id": "22", "kind": "group", "counterparties": ["$peer"], "last_activity": 300, "message_count": 5}],
          "direct": [{"last_activity": 200, "message_count": 4, "with": "$peer"}]}"""
        val reply = Monitoring.parseConversationsResponse(json)
        assertEquals(VisibilityLevel.RECIPIENTS_AND_TIMES, reply.level)
        assertEquals(
            listOf(MonitoringChat.Group("22"), MonitoringChat.Direct(peer), MonitoringChat.Group("11")),
            reply.chats.map { it.chat },
        )
        assertEquals(MonitoringChatRow(MonitoringChat.Direct(peer), listOf(peer), 200, 4), reply.chats[1])
        assertEquals(MonitoringConversation.Kind.DM, reply.conversations[0].kind)
        assertEquals(MonitoringConversation.Kind.GROUP, reply.conversations[1].kind)
    }

    @Test fun threadDecodesNullSessionAndDevice() {
        val json = """{"member_pubkey": "$kid", "group_id": "$groupHex", "level": "full",
         "messages": [${recordJSON(7, digest, null)}]}"""
        val reply = Monitoring.parseThreadResponse(json)
        assertEquals(1, reply.messages.size)
        assertNull(reply.messages[0].envelope.sessionId)
        assertNull(reply.messages[0].senderDevicePubkey)
        assertEquals(digest, reply.messages[0].messageId)
        val message = Monitoring.recordToMessage(reply.messages[0])
        assertTrue(message.sessionId.isEmpty())
        assertEquals(kid, Hex.encode(message.header.senderPubkey))
    }

    @Test fun recordDecodesNullGroupId() {
        val json = """{"member_pubkey": "$kid", "group_id": "$groupHex", "level": "full",
         "messages": [{"id": 3, "message_id": "$digest", "group_id": null,
           "sender_member_pubkey": "$kid", "sender_device_pubkey": "${"d".repeat(64)}",
           "timestamp": 1764800000,
           "envelope": {"version": 1, "timestamp": 1764800000,
             "sender_pubkey": "$kid", "recipients_pubkey": ["$peer"],
             "group_id": null, "payload_nonce": "00", "ephemeral_pubkey": "00",
             "payload_ciphertext": "00", "keywraps": [],
             "signature": "00", "session_id": "ee", "message_index": 2}}]}"""
        val reply = Monitoring.parseThreadResponse(json)
        assertNull(reply.messages[0].groupId)
        assertNull(reply.messages[0].envelope.groupId)
        assertEquals("ee", reply.messages[0].envelope.sessionId)
        assertEquals(2L, reply.messages[0].envelope.messageIndex)
        assertEquals("d".repeat(64), reply.messages[0].senderDevicePubkey)
    }

    @Test fun messagesFeedDecodesNewestFirst() {
        val json = """{"member_pubkey": "$kid", "level": "full", "messages": [
          ${recordJSON(9, digest, "ee")},
          ${recordJSON(8, digest, "ee")}]}"""
        val reply = Monitoring.parseMessagesResponse(json)
        assertEquals(listOf(9L, 8L), reply.messages.map { it.id })
        assertEquals(9L, MonitoringLogic.newestRecordByChat(reply.messages)[MonitoringChat.Group(groupHex)]?.id)
    }

    /** An older box sends no `direct`, `with` or `reader_copy`. */
    @Test fun aBoxTooOldForOneOnOneChatsShowsTheGroups() {
        val reply = Monitoring.parseConversationsResponse(
            """{"member_pubkey": "$kid", "level": "full", "conversations": [
              {"group_id": "11", "kind": "group", "counterparties": ["$peer"], "last_activity": 100, "message_count": 2}]}""")
        assertEquals(listOf(MonitoringChat.Group("11")), reply.chats.map { it.chat })
        val record = Monitoring.parseMessagesResponse("""{"member_pubkey": "$kid", "level": "full", "messages": [${recordJSON(9, digest, null)}]}""").messages.single()
        assertNull(record.withHex)
        assertNull(record.readerCopy)
    }

    /** As the box writes them: keys in alphabetical order, the copy null or an object. */
    @Test fun aOneOnOneRecordNamesTheOtherPersonAndCarriesTheParentsCopy() {
        fun record(id: Int, copy: String) = """
            {"envelope": {"ephemeral_pubkey": "00", "group_id": null,
              "keywraps": [{"key_nonce": "00", "recipient_pubkey": "$peer", "wrapped_key": "00"}],
              "message_index": 0, "payload_ciphertext": "00", "payload_nonce": "00",
              "recipients_pubkey": ["$peer"], "sender_pubkey": "$kid", "session_id": null, "signature": "00",
              "timestamp": 1764800000, "version": 1},
             "group_id": null, "id": $id, "message_id": "$digest", "reader_copy": $copy,
             "sender_device_pubkey": null, "sender_member_pubkey": "$kid", "timestamp": 1764800000, "with": "$peer"}"""
        val reply = Monitoring.parseMessagesResponse(
            """{"level": "full", "member_pubkey": "$kid", "messages": [
              ${record(9, """{"key_nonce": "0a", "wrapped_key": "0b"}""")}, ${record(8, "null")}]}""")
        assertEquals(MonitoringRecord.ReaderCopy("0a", "0b"), reply.messages[0].readerCopy)
        assertNull("nobody made one", reply.messages[1].readerCopy)
        assertEquals(listOf(MonitoringChat.Direct(peer), MonitoringChat.Direct(peer)), reply.messages.map { it.chat })
        assertEquals(setOf<MonitoringChat>(MonitoringChat.Direct(peer)), MonitoringLogic.newestRecordByChat(reply.messages).keys)
    }

    @Test fun aFlagOpensTheChatItsMessageIsIn() {
        val feed = listOf(MonitoringRecord(7, digest, null, peer, null, 1, MonitoringEnvelope(), withHex = peer))
        val flag = MonitoringFlag(FlexibleID.Number(1), kid, null, FlexibleID.Text(digest), peer, "bullying", 0.5, 1)
        assertEquals(MonitoringChat.Direct(peer), MonitoringLogic.chatFor(flag, feed))
        assertEquals("not in the feed: the sender says it", MonitoringChat.Direct(peer), MonitoringLogic.chatFor(flag, emptyList()))
        assertNull("the kid's own, not in the feed", MonitoringLogic.chatFor(flag.copy(senderMember = kid), emptyList()))
        assertEquals(MonitoringChat.Group(groupHex), MonitoringLogic.chatFor(flag.copy(groupId = groupHex), feed))
    }

    @Test fun flagsDecodeNumericAndHexMessageIds() {
        val json = """{"member_pubkey": "$kid", "level": "full", "flags": [
          {"flag_id": 17, "child_member": "$kid", "group_id": "$groupHex",
           "message_id": "$digest", "sender_member": "$peer",
           "category": "meet_up", "score": 0.42, "created_at": 1764800000},
          {"flag_id": "18", "child_member": "$kid", "group_id": null,
           "message_id": 12345, "sender_member": null,
           "category": "bullying", "score": 0.5, "created_at": 1764800001}]}"""
        val reply = Monitoring.parseFlagsResponse(json)
        assertEquals(2, reply.flags.size)
        assertTrue(reply.flags[0].canJumpToMessage)
        assertEquals("Meeting up", reply.flags[0].categoryDisplayName)
        assertEquals("17", reply.flags[0].flagId.stringValue)
        assertFalse(reply.flags[1].canJumpToMessage)
        assertEquals("12345", reply.flags[1].messageId.stringValue)
        assertEquals("18", reply.flags[1].flagId.stringValue)
    }

    @Test fun flagTargetFoundByMessageId() {
        val threadJSON = """{"member_pubkey": "$kid", "group_id": "$groupHex", "level": "full",
         "messages": [${recordJSON(7, digest, "ee")}]}"""
        val thread = Monitoring.parseThreadResponse(threadJSON)
        val flag = MonitoringFlag(FlexibleID.Number(17), kid, groupHex, FlexibleID.Text(digest), peer, "bullying", 0.42, 1764800000)
        assertEquals(7L, MonitoringLogic.targetRecord(flag, thread.messages)?.id)
        val numericFlag = MonitoringFlag(FlexibleID.Number(18), kid, groupHex, FlexibleID.Number(999), null, "bullying", 0.5, 1764800001)
        assertNull(MonitoringLogic.targetRecord(numericFlag, thread.messages))
    }

    @Test fun metadataLevelShowsNoContents() {
        assertFalse(MonitoringLogic.showsContents(VisibilityLevel.RECIPIENTS_AND_TIMES))
        assertFalse(MonitoringLogic.showsContents(VisibilityLevel.NONE))
        assertTrue(MonitoringLogic.showsContents(VisibilityLevel.FULL))
        assertEquals(500, MonitoringLogic.searchIndexLimit)
        assertEquals(100, MonitoringLogic.threadPageLimit)
    }

    @Test fun searchMatchesDecryptedTextOnly() {
        val json = """{"member_pubkey": "$kid", "level": "full", "messages": [
          ${recordJSON(9, digest, "ee")}]}"""
        val reply = Monitoring.parseMessagesResponse(json)
        assertEquals(1, MonitoringLogic.search("hello", reply.messages, mapOf(9L to "Hello there")).size)
        assertTrue(MonitoringLogic.search("hello", reply.messages, emptyMap()).isEmpty())
        assertTrue(MonitoringLogic.search("  ", reply.messages, mapOf(9L to "Hello there")).isEmpty())
    }

    @Test fun visibilityLevelsDisplayAndTolerantParse() {
        assertEquals("No monitoring", VisibilityLevel.NONE.displayName)
        assertEquals("Who they message and when", VisibilityLevel.RECIPIENTS_AND_TIMES.displayName)
        assertEquals("Full access", VisibilityLevel.FULL.displayName)
        assertEquals(VisibilityLevel.RECIPIENTS_AND_TIMES, VisibilityLevel.fromWire("recipients_and_times"))
        assertEquals(VisibilityLevel.FULL, VisibilityLevel.fromWire(" full "))
        assertEquals(VisibilityLevel.NONE, VisibilityLevel.fromWire("bogus"))
    }

    @Test fun singleVisibilityGetDecodesExactBriefShape() {
        val json = """{"member_pubkey":"$kid","level":"full","monitored":true,"effective_level":"none","monitoring_enabled":false}"""
        val reply = Monitoring.parseFamilyVisibilityResponse(json)
        assertEquals(false, reply.monitoringEnabled)
        assertEquals(
            listOf(FamilyVisibilitySetting(kid, VisibilityLevel.FULL, VisibilityLevel.NONE, true)),
            reply.settings,
        )
    }

    @Test fun listVisibilityGetDecodesExactBriefShape() {
        val json = """{"visibility":[{"member_pubkey":"$kid","level":"recipients_and_times","monitored":true,"effective_level":"recipients_and_times","set_by":"$founder","updated_at":1764800000}],"monitoring_enabled":true}"""
        val reply = Monitoring.parseFamilyVisibilityResponse(json)
        assertEquals(true, reply.monitoringEnabled)
        assertEquals(
            listOf(FamilyVisibilitySetting(kid, VisibilityLevel.RECIPIENTS_AND_TIMES, VisibilityLevel.RECIPIENTS_AND_TIMES, true, founder, 1764800000L)),
            reply.settings,
        )
    }

    @Test fun putResponseDecodesStoredValues() {
        val json = """{"member_pubkey":"$kid","level":"full","monitored":true}"""
        assertEquals(
            FamilyVisibilityWriteResult(kid, VisibilityLevel.FULL, true),
            Monitoring.parseVisibilityWriteResult(json),
        )
    }

    @Test fun switchFlipBodyCarriesCurrentLevelAndNewMonitored() {
        val body = Monitoring.familyVisibilityPutBody(kid, VisibilityLevel.RECIPIENTS_AND_TIMES, true)
        assertEquals("""{"member_pubkey":"$kid","level":"recipients_and_times","monitored":true}""", body)
    }

    @Test fun levelChangeBodyOmitsMonitored() {
        val body = Monitoring.familyVisibilityPutBody(kid, VisibilityLevel.FULL, null)
        assertEquals("""{"member_pubkey":"$kid","level":"full"}""", body)
        assertFalse(body.contains("monitored"))
    }

    @Test fun masterOffRendersDormantAndEffectiveNotStored() {
        val settings = listOf(FamilyVisibilitySetting(kid, VisibilityLevel.FULL, VisibilityLevel.NONE, true))
        val state = FamilyPermissions.presentation(kid, settings, monitoringEnabled = false)
        assertTrue(state.isDormant)
        assertEquals(VisibilityLevel.FULL, state.storedLevel)
        assertEquals(VisibilityLevel.NONE, state.liveLevel)
        assertEquals(FamilyVisibilityPresentation.dormantNote, state.note)
        assertTrue(FamilyVisibilityPresentation.dormantNote.isNotEmpty())
    }

    @Test fun masterOnSwitchOffIsStoredButInactive() {
        val settings = listOf(FamilyVisibilitySetting(kid, VisibilityLevel.FULL, VisibilityLevel.FULL, false))
        val state = FamilyPermissions.presentation(kid, settings, monitoringEnabled = true)
        assertFalse(state.isDormant)
        assertTrue(state.showsStoredButInactive)
        assertEquals(VisibilityLevel.NONE, state.liveLevel)
        assertEquals(FamilyVisibilityPresentation.switchOffNote, state.note)
    }

    @Test fun masterAndSwitchOnShowsEffectiveLive() {
        val settings = listOf(FamilyVisibilitySetting(kid, VisibilityLevel.RECIPIENTS_AND_TIMES, VisibilityLevel.RECIPIENTS_AND_TIMES, true))
        val state = FamilyPermissions.presentation(kid, settings, monitoringEnabled = true)
        assertEquals(VisibilityLevel.RECIPIENTS_AND_TIMES, state.liveLevel)
        assertFalse(state.showsStoredButInactive)
        assertNull(state.note)
    }

    @Test fun noStoredRowReadsAsNoneAndUnmonitored() {
        val state = FamilyPermissions.presentation(kid, emptyList(), monitoringEnabled = true)
        assertEquals(VisibilityLevel.NONE, state.storedLevel)
        assertFalse(state.monitored)
        assertEquals(VisibilityLevel.NONE, state.liveLevel)
    }
}
