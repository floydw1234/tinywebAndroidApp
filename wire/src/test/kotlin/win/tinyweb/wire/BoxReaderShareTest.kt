package win.tinyweb.wire

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Box-reader group shares (S5 follow-on): the share-recipients decode
 * keeps box_reader_pubkeys, distribution adds exactly one share per
 * reader addressed member=device=reader, and a failing box share is a
 * warning while device shares still land. Mirrors webui
 * startGroupSession in groupSession.ts.
 */
class BoxReaderShareTest {

    private val readerHex = "aa".repeat(32)
    private val memberHex = "bb".repeat(32)
    private val deviceHex = "cc".repeat(32)

    // (a) Decode keeps box_reader_pubkeys alongside the device pairs.
    @Test fun shareRecipientsDecodeKeepsBoxReaderPubkeys() {
        val json = """{"group_id":"dd","devices":[{"member_pubkey":"$memberHex","device_pubkey":"$deviceHex"}],"box_reader_pubkeys":["$readerHex"],"metadata_parents":[],"full_parents":[]}"""
        val parsed = NodeClient.parseShareRecipients(json)
        assertEquals(listOf(memberHex to deviceHex), parsed.devices)
        assertEquals(listOf(readerHex), parsed.boxReaderPubkeys)
    }

    // (a) A missing box_reader_pubkeys field decodes as an empty list.
    @Test fun shareRecipientsDecodeDefaultsBoxReadersToEmpty() {
        val json = """{"devices":[{"member_pubkey":"$memberHex","device_pubkey":"$deviceHex"}]}"""
        val parsed = NodeClient.parseShareRecipients(json)
        assertEquals(listOf(memberHex to deviceHex), parsed.devices)
        assertTrue(parsed.boxReaderPubkeys.isEmpty())
        // No recipients at all also decodes empty, never null or an error.
        val empty = NodeClient.parseShareRecipients("{}")
        assertTrue(empty.devices.isEmpty())
        assertTrue(empty.boxReaderPubkeys.isEmpty())
    }

    // (b) Distribution builds exactly one extra share, addressed to the
    // reader pubkey as both member and device, through buildShareEnvelope.
    @Test fun distributionAddsOneBoxReaderShareAddressedMemberEqualsDevice() {
        val alice = Identity.generate("Alice"); val bob = Identity.generate("Bob")
        val reader = Identity.generate("Reader")
        val groupId = ByteArray(16) { 0x22 }
        val sessions = GroupSessions(alice)
        val (sender, root) = sessions.createOwn(groupId)
        // The reader pubkey stands in for the box's reader key (a device-style key).
        val readerKeyHex = Hex.encode(reader.devicePubkey)
        val recipients = ShareRecipientSet(
            devices = listOf(Hex.encode(bob.memberPubkey) to Hex.encode(bob.devicePubkey)),
            boxReaderPubkeys = listOf(readerKeyHex),
        )
        assertEquals(2, recipients.shareTargets.size)
        assertEquals(readerKeyHex to readerKeyHex, recipients.shareTargets.last())
        val submitted = mutableListOf<Envelope>()
        val warnings = Chat.distributeSessionShares(alice, recipients, groupId, sender.sessionId, root, 1700000000L) { submitted.add(it) }
        assertTrue(warnings.isEmpty())
        assertEquals(2, submitted.size)
        val boxShare = GroupKeyShare.parse(submitted.last().payloadCiphertext)
        assertArrayEquals(reader.devicePubkey, boxShare.recipientMemberPubkey)
        assertArrayEquals(reader.devicePubkey, boxShare.recipientDevicePubkey)
        assertEquals(ContentTypes.GROUP_KEY_SHARE, submitted.last().header.contentType)
        assertEquals(1, submitted.last().header.recipientsPubkey.size)
        assertArrayEquals(reader.devicePubkey, submitted.last().header.recipientsPubkey[0])
        // The reader can unwrap the root key from its share, like a device.
        val opened = Chat.openShareEnvelope(submitted.last(), reader)
        assertArrayEquals(sender.sessionId, opened?.first)
        assertArrayEquals(root, opened?.second)
    }

    // (c) A failing box share degrades to a warning; the device share lands.
    @Test fun failingBoxShareIsWarningWhileDeviceShareLands() {
        val alice = Identity.generate("Alice"); val bob = Identity.generate("Bob")
        val reader = Identity.generate("Reader")
        val groupId = ByteArray(16) { 0x22 }
        val sessions = GroupSessions(alice)
        val (sender, root) = sessions.createOwn(groupId)
        val recipients = ShareRecipientSet(
            devices = listOf(Hex.encode(bob.memberPubkey) to Hex.encode(bob.devicePubkey)),
            boxReaderPubkeys = listOf(Hex.encode(reader.memberPubkey)),
        )
        val submitted = mutableListOf<Envelope>()
        val warnings = Chat.distributeSessionShares(alice, recipients, groupId, sender.sessionId, root, 1700000000L) { env ->
            val target = env.header.recipientsPubkey.single()
            if (target.contentEquals(reader.memberPubkey)) throw IllegalStateException("box rejected the share")
            submitted.add(env)
        }
        assertEquals(1, submitted.size)
        assertArrayEquals(bob.devicePubkey, submitted.single().header.recipientsPubkey.single())
        assertEquals(1, warnings.size)
        assertTrue(warnings.single().contains("share to box reader"))
        assertTrue(warnings.single().contains("box rejected the share"))
    }

    // Every attempted share failing is the only hard failure (webui guard).
    @Test fun distributionThrowsOnlyWhenEveryShareFails() {
        val alice = Identity.generate("Alice"); val bob = Identity.generate("Bob")
        val reader = Identity.generate("Reader")
        val groupId = ByteArray(16) { 0x22 }
        val sessions = GroupSessions(alice)
        val (sender, root) = sessions.createOwn(groupId)
        val recipients = ShareRecipientSet(
            devices = listOf(Hex.encode(bob.memberPubkey) to Hex.encode(bob.devicePubkey)),
            boxReaderPubkeys = listOf(Hex.encode(reader.memberPubkey)),
        )
        try {
            Chat.distributeSessionShares(alice, recipients, groupId, sender.sessionId, root, 1700000000L) {
                throw IllegalStateException("box unreachable")
            }
            fail("expected the all-shares-failed error")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.startsWith("Could not hand out the group key to any device:"))
        }
        // No attempted shares: distributeSessionShares is a no-op (callers must gate earlier).
        val none = Chat.distributeSessionShares(
            alice, ShareRecipientSet(emptyList(), emptyList()), groupId, sender.sessionId, root, 1700000000L,
        ) { fail("nothing should be submitted") }
        assertTrue(none.isEmpty())
    }

    @Test fun requireNonEmptyCryptoAudienceRejectsEmptyDistribution() {
        try {
            ShareRecipientSet(emptyList(), emptyList()).requireNonEmptyCryptoAudience()
            fail("expected empty audience to abort")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("no one who can receive the group encryption key"))
        }
    }

    @Test fun requireNonEmptyCryptoAudienceAcceptsDevicesOrReaders() {
        ShareRecipientSet(
            devices = listOf("aa".repeat(32) to "bb".repeat(32)),
            boxReaderPubkeys = emptyList(),
        ).requireNonEmptyCryptoAudience()
        ShareRecipientSet(
            devices = emptyList(),
            boxReaderPubkeys = listOf("cc".repeat(32)),
        ).requireNonEmptyCryptoAudience()
    }
}
