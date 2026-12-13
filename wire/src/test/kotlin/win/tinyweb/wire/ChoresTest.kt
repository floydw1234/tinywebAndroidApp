package win.tinyweb.wire

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Chore chart (content types 181/182): payload and envelope
 * contract, `GET /chores` decoding, and plain-words labels.
 * Mirrors the iPhone's ChoresTests case for case.
 */
class ChoresTest {

    private val aliceHex = "aa".repeat(32)
    private val bobHex = "bb".repeat(32)

    @Test fun definitionPayloadEncodingIsExactlyTitleKidRepeat() {
        val data = Chores.encodeDefinitionPayload("Wash dishes", aliceHex.uppercase(), ChoreRepeat.DAILY)
        assertEquals(
            """{"kid":"$aliceHex","repeat":"daily","title":"Wash dishes"}""",
            String(data, Charsets.UTF_8),
        )
        val decoded = Chores.decodeDefinitionPayload(data)
        assertEquals("Wash dishes", decoded.title)
        assertEquals(aliceHex, decoded.kid)
        assertEquals("daily", decoded.repeat)
    }

    @Test fun definitionPayloadEscapesTabAndAllControlChars() {
        // Every character below 0x20, plus tab explicitly: the box parses
        // the 181 payload with serde_json, which rejects raw controls.
        val controls = (0x00..0x1F).map { it.toChar() }.joinToString("")
        val title = "Wash\tdishes" + controls + " \"quoted\" \\ end"
        val data = Chores.encodeDefinitionPayload(title, aliceHex, ChoreRepeat.DAILY)
        val text = String(data, Charsets.UTF_8)
        // Escaped forms are present.
        assertTrue(text.contains("\\t"))
        assertTrue(text.contains("\\n"))
        assertTrue(text.contains("\\r"))
        assertTrue(text.contains("\\b"))
        assertTrue(text.contains("\\f"))
        assertTrue(text.contains("\\u0000"))
        assertTrue(text.contains("\\u0001"))
        assertTrue(text.contains("\\u000b"))
        assertTrue(text.contains("\\u001f"))
        assertTrue(text.contains("\\\"quoted\\\""))
        assertTrue(text.contains("\\\\ end"))
        // No raw control character survives in the encoded JSON.
        assertTrue(text.none { it.code < 0x20 })
        // The encoded form parses back to the exact title.
        val decoded = Chores.decodeDefinitionPayload(data)
        assertEquals(title, decoded.title)
        assertEquals(aliceHex, decoded.kid)
        assertEquals("daily", decoded.repeat)
        // Same through the signed 181 envelope.
        val alice = Identity.generate("Alice")
        val env = Chores.buildDefinitionEnvelope(alice, title, aliceHex, ChoreRepeat.DAILY, 1_700_000_000L)
        assertEquals(181, env.header.contentType)
        assertEquals(title, Chores.definitionPayloadInEnvelope(env).title)
        assertEquals(title, Chores.definitionPayloadInEnvelope(Envelope.parse(env.serialize())).title)
    }

    @Test fun updatePayloadKeepsChoreIdAsString() {
        val data = Chores.encodeUpdatePayload("42", ChoreUpdateAction.MARK_DONE)
        assertEquals("""{"action":"mark_done","chore":"42"}""", String(data, Charsets.UTF_8))
        val decoded = Chores.decodeUpdatePayload(data)
        assertEquals("42", decoded.chore)
        assertEquals("mark_done", decoded.action)
    }

    @Test fun updatePayloadActionStringsAreExact() {
        assertEquals("mark_done", ChoreUpdateAction.MARK_DONE.wire)
        assertEquals("confirm", ChoreUpdateAction.CONFIRM.wire)
        assertEquals("reopen", ChoreUpdateAction.REOPEN.wire)
        assertEquals("delete", ChoreUpdateAction.DELETE.wire)
    }

    @Test fun definitionEnvelopeCarriesJsonPayloadAndType181() {
        val alice = Identity.generate("Alice")
        val env = Chores.buildDefinitionEnvelope(alice, "Wash dishes", aliceHex, ChoreRepeat.WEEKLY, 1_700_000_000L)
        assertEquals(ContentTypes.CHORE_DEFINITION, env.header.contentType)
        assertEquals(181, ContentTypes.CHORE_DEFINITION)
        assertEquals(1_700_000_000L, env.header.timestamp)
        assertArrayEquals(alice.devicePubkey, env.header.senderPubkey)
        assertArrayEquals(ByteArray(24), env.payloadNonce)
        assertTrue(env.keywraps.isEmpty())
        assertTrue(env.header.recipientsPubkey.isEmpty())
        assertTrue(env.header.groupId.isEmpty())
        assertArrayEquals(alice.devicePubkey, env.ephemeralPubkey)
        assertTrue(
            Crypto.ed25519Verify(
                env.signature,
                Digests.envelopeDigest(env.header, env.payloadCiphertext),
                alice.devicePubkey,
            )
        )
        val payload = Chores.definitionPayloadInEnvelope(env)
        assertEquals("Wash dishes", payload.title)
        assertEquals(aliceHex, payload.kid)
        assertEquals("weekly", payload.repeat)
        val reparsed = Envelope.parse(env.serialize())
        assertEquals(payload, Chores.definitionPayloadInEnvelope(reparsed))
    }

    @Test fun updateEnvelopeCarriesJsonPayloadAndType182() {
        val alice = Identity.generate("Alice")
        val env = Chores.buildUpdateEnvelope(alice, "42", ChoreUpdateAction.CONFIRM, 1_700_000_000L)
        assertEquals(ContentTypes.CHORE_UPDATE, env.header.contentType)
        assertEquals(182, ContentTypes.CHORE_UPDATE)
        assertArrayEquals(ByteArray(24), env.payloadNonce)
        assertTrue(env.keywraps.isEmpty())
        assertTrue(env.header.recipientsPubkey.isEmpty())
        assertTrue(env.header.groupId.isEmpty())
        assertTrue(
            Crypto.ed25519Verify(
                env.signature,
                Digests.envelopeDigest(env.header, env.payloadCiphertext),
                alice.devicePubkey,
            )
        )
        val payload = Chores.updatePayloadInEnvelope(env)
        assertEquals("42", payload.chore)
        assertEquals("confirm", payload.action)
        val reparsed = Envelope.parse(env.serialize())
        assertEquals(payload, Chores.updatePayloadInEnvelope(reparsed))
    }

    /** Box contract: `GET /chores` returns `{"chores":[{...}],"count":n}` with `chore_id` as a STRING. */
    @Test fun getChoresDecodesSampleResponse() {
        val json = """{"chores":[{"chore_id":"42","title":"Wash dishes","kid_pubkey":"$aliceHex","repeat":"daily","state":"awaiting_confirmation","created_at":1700000100,"creator_pubkey":"$bobHex"}],"count":1}"""
        val chores = NodeClient.parseChores(json)
        assertEquals(1, chores.size)
        assertEquals("42", chores[0].choreId)
        assertEquals("42", chores[0].id)
        assertEquals("Wash dishes", chores[0].title)
        assertEquals(aliceHex, chores[0].kidPubkey)
        assertEquals("daily", chores[0].repeatValue)
        assertEquals(ChoreRepeat.DAILY, chores[0].repeatKind)
        assertEquals("awaiting_confirmation", chores[0].state)
        assertEquals(1_700_000_100L, chores[0].createdAt)
        assertEquals(bobHex, chores[0].creatorPubkey)
    }

    @Test fun plainWordsLabelsMatchTheChart() {
        assertNull(ChoreRepeat.NONE.chartLabel)
        assertEquals("every day", ChoreRepeat.DAILY.chartLabel)
        assertEquals("every week", ChoreRepeat.WEEKLY.chartLabel)
        assertEquals("Just once", ChoreRepeat.NONE.pickerLabel)
        assertEquals("Every day", ChoreRepeat.DAILY.pickerLabel)
        assertEquals("Every week", ChoreRepeat.WEEKLY.pickerLabel)
        assertEquals("to do", NodeChore("1", "T", aliceHex, "none", "open").stateLabel)
        assertEquals("waiting for a parent to check", NodeChore("1", "T", aliceHex, "none", "awaiting_confirmation").stateLabel)
        assertEquals("done", NodeChore("1", "T", aliceHex, "none", "done").stateLabel)
        // An unrecognized repeat reads as "none" so the chart never invents a schedule.
        assertEquals(ChoreRepeat.NONE, NodeChore("1", "T", aliceHex, "monthly", "open").repeatKind)
        assertEquals(ChoreRepeat.NONE, ChoreRepeat.fromWire("monthly"))
    }

    @Test fun parentAndKidGatingUsesFlatRoles() {
        val roles = listOf(
            NodeFamilyRole(aliceHex, "founder"),
            NodeFamilyRole(bobHex, "user"),
            NodeFamilyRole("cc".repeat(32), "super_user"),
            NodeFamilyRole("dd".repeat(32), "fledgling"),
        )
        assertTrue(Chores.isParent(aliceHex, roles))
        assertTrue(Chores.isParent("cc".repeat(32), roles))
        assertFalse(Chores.isParent(bobHex, roles))
        assertFalse(Chores.isParent("dd".repeat(32), roles))
        assertFalse(Chores.isParent(null, roles))
        assertFalse(Chores.isParent("ee".repeat(32), roles))
        val chore = NodeChore("1", "T", aliceHex, "none", "open")
        assertTrue(Chores.isMyChore(chore, aliceHex.uppercase()))
        assertFalse(Chores.isMyChore(chore, bobHex))
        assertFalse(Chores.isMyChore(chore, null))
    }

    @Test fun familyRolesDecodeSampleResponse() {
        val json = """{"members":[{"member_pubkey":"$aliceHex","role":"founder"},{"member_pubkey":"$bobHex","role":"super_user"}]}"""
        val roles = NodeClient.parseFamilyRoles(json)
        assertEquals(2, roles.size)
        assertEquals(aliceHex, roles[0].memberHex)
        assertTrue(roles[0].isParent)
        assertTrue(roles[1].isParent)
    }
}
