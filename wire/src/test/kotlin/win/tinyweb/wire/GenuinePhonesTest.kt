package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.PhoneVoucher.Standing

/** What a box may not do: slip a phone into a chat unseen, or ring as someone else. */
class GenuinePhonesTest {
    private val me = Identity.generate("Me")
    private val mom = Identity.generate("Mom")
    private val stranger = Identity.generate("Stranger")
    private val now = 1_798_490_000L

    private fun voucher(who: Identity, device: ByteArray, signedBy: Identity = who, expiresAt: Long = 0L): PhoneVoucher {
        val digest = Digests.deviceCertDigest(who.memberPubkey, device, "phone", 5L, expiresAt)
        val cert = DeviceCertificate(who.memberPubkey, device, "phone", 5L, expiresAt, Crypto.ed25519Sign(digest, signedBy.memberSecret))
        return PhoneVoucher(Hex.encode(cert.serialize()))
    }

    private fun json(v: PhoneVoucher?): String = if (v == null) "null" else buildString {
        append("{")
        v.backup?.let { append("\"backup\":{\"signature\":\"${it.signatureHex}\",\"updated_at\":${it.updatedAt}},") }
        v.blessedByHex?.let { append("\"blessed_by\":\"$it\",") }
        append("\"cert\":\"${v.certHex}\"}")
    }

    @Test
    fun aVoucherRestsOnTheMembersSignature() {
        fun standing(v: PhoneVoucher, at: Long = now) = v.standing(mom.memberPubkey, mom.devicePubkey, at)
        assertEquals(Standing.SIGNED, standing(voucher(mom, mom.devicePubkey)))
        assertEquals(Standing.SIGNED, standing(PhoneVoucher(Hex.encode(mom.deviceCertificate(9).serialize()))))
        assertEquals("signed by someone else", Standing.REFUSED, standing(voucher(mom, mom.devicePubkey, signedBy = stranger)))
        assertEquals("another phone's", Standing.REFUSED, standing(voucher(mom, stranger.devicePubkey)))
        assertEquals("another member's", Standing.REFUSED, standing(voucher(stranger, mom.devicePubkey)))
        assertEquals(Standing.SIGNED, standing(voucher(mom, mom.devicePubkey, expiresAt = now + 1)))
        assertEquals("run out", Standing.REFUSED, standing(voucher(mom, mom.devicePubkey, expiresAt = now)))
        for (junk in listOf("", "zz", "00ff")) assertEquals(Standing.REFUSED, standing(PhoneVoucher(junk)))
    }

    @Test
    fun aPhoneFromABackupRestsOnTheBackupsKeyAndTheMember() {
        val (backupPub, backupSec) = Crypto.generateEd25519Keypair()
        val blessing = BackupBlessing.make(mom.memberPubkey, mom.devicePubkey, "phone", 5L, backupSec)
        val cert = Hex.encode(DeviceCertificate(mom.memberPubkey, mom.devicePubkey, "phone", 5L, 0L, Hex.decode(blessing.signature)).serialize())
        fun kept(by: Identity) = PhoneVoucher.Backup(4L, BackupKeyRegistration.make(by, backupPub, 4L).signature)
        fun standing(v: PhoneVoucher) = v.standing(mom.memberPubkey, mom.devicePubkey, now)
        val key = Hex.encode(backupPub)
        assertEquals(Standing.SIGNED, standing(PhoneVoucher(cert, key, kept(mom))))
        assertEquals("a backup key of the box's own", Standing.REFUSED, standing(PhoneVoucher(cert, key, kept(stranger))))
        assertEquals("the backup was cleared since", Standing.UNPROVEN, standing(PhoneVoucher(cert, key)))
        assertEquals("not this backup's signature", Standing.REFUSED, standing(PhoneVoucher(cert, stranger.memberHex())))
        assertEquals("the member never signed it", Standing.REFUSED, standing(PhoneVoucher(cert)))
    }

    @Test
    fun aMadeUpPhoneGetsNoKeysAndItsMemberIsNamed() {
        val hidden = Crypto.generateEd25519Keypair().first
        fun row(who: Identity, device: ByteArray, v: PhoneVoucher?) =
            """{"device_pubkey":"${Hex.encode(device)}","member_pubkey":"${who.memberHex()}","voucher":${json(v)}}"""
        fun list(vararg rows: String) = NodeClient.parseShareRecipients("""{"box_reader_pubkeys":["ee"],"devices":[${rows.joinToString(",")}]}""")
        val real = row(mom, mom.devicePubkey, voucher(mom, mom.devicePubkey))
        val moms = mom.memberHex() to mom.deviceHex()

        val old = BoxVouching.ForNow()
        val fromOldBox = GenuinePhones.sort(NodeClient.parseShareRecipients("""{"devices":[{"device_pubkey":"${mom.deviceHex()}","member_pubkey":"${mom.memberHex()}"}]}"""), old, now)
        assertEquals("an older box is believed as before", listOf(moms), fromOldBox.devices)
        assertFalse(old.seen)

        for (fake in listOf(
            row(mom, hidden, voucher(mom, hidden, signedBy = stranger)), row(mom, hidden, null), row(mom, hidden, voucher(mom, mom.devicePubkey)),
        )) {
            val vouching = BoxVouching.ForNow()
            val sorted = GenuinePhones.sort(list(real, fake), vouching, now)
            assertEquals(listOf(moms), sorted.devices)
            assertEquals(listOf(mom.memberHex()), sorted.refused)
            assertEquals(listOf("ee"), sorted.boxReaderPubkeys)
            assertTrue(vouching.seen)
            assertEquals(listOf(moms, "ee" to "ee"), sorted.shareTargets)
            // From now on this box can't go back to sending none.
            assertTrue(GenuinePhones.sort(list(row(mom, mom.devicePubkey, null)), vouching, now).devices.isEmpty())
        }
    }

    private fun signal(from: Identity, to: Identity, payload: String = "v=0 \"offer\"\r\n{\"kind\":\"end\"}"): CallSignalRow {
        val envelope = Calls.buildCallSignalEnvelope(
            from, CallSignal(ByteArray(16) { 7 }, "invite", toMemberPubkey = to.memberPubkey, toDevicePubkey = to.devicePubkey, mediaFingerprint = "AA:BB", payload = payload, createdAt = now),
        )
        val record = CallSignal.parse(envelope.payloadCiphertext)
        return CallSignalRow(
            Hex.encode(record.callId), record.kind, Hex.encode(record.fromMemberPubkey), Hex.encode(record.fromDevicePubkey),
            record.mediaFingerprint, record.payload, record.createdAt, Hex.encode(record.serialize()), voucher(from, from.devicePubkey),
        )
    }

    @Test
    fun onlyWhatTheCallerSignedRings() {
        val real = signal(mom, me)
        fun rings(row: CallSignalRow, seen: Boolean = true) =
            GenuinePhones.sort(listOf(row), me.memberPubkey, BoxVouching.ForNow().apply { this.seen = seen }, now).isNotEmpty()
        assertTrue(rings(real))
        assertTrue("to another phone of mine", rings(signal(mom, me.copy(devicePubkey = stranger.devicePubkey))))
        val posing = signal(mom.copy(devicePubkey = stranger.devicePubkey, deviceSecret = stranger.deviceSecret), me)
        for ((what, fake) in mapOf(
            "meant for someone else" to signal(mom, stranger),
            "another offer" to real.copy(payload = "v=0 other"),
            "another fingerprint" to real.copy(mediaFingerprint = "CC"),
            "another kind" to real.copy(kind = "end"),
            "another call" to real.copy(callIdHex = "08".repeat(16)),
            "a later time" to real.copy(createdAt = now + 1),
            "another name on it" to signal(stranger, me).copy(fromMemberHex = mom.memberHex()),
            "nothing to show the phone is hers" to real.copy(fromVoucher = null),
            "a stranger's phone in her name" to posing.copy(fromVoucher = voucher(mom, stranger.devicePubkey, signedBy = stranger)),
            "junk" to real.copy(recordHex = "zz"),
            "no record" to real.copy(recordHex = null, fromVoucher = null),
        )) assertFalse(what, rings(fake))
        assertTrue("an older box is believed", rings(real.copy(recordHex = null, fromVoucher = null), seen = false))
    }

    @Test
    fun aSignalReadsFromTheBoxesOwnAnswer() {
        val v = PhoneVoucher("ab", "cd", PhoneVoucher.Backup(4L, "ef"))
        assertEquals(v, PhoneVoucher.parse("""{"a":{"voucher":{"cert":"no"}},"voucher":${json(v)}}""", "voucher"))
        assertNull(PhoneVoucher.parse("""{"voucher":null}""", "voucher"))
        assertNull(PhoneVoucher.parse("""{"other":{"voucher":{"cert":"no"}}}""", "voucher"))
    }

    // -- a call is with one person --

    private class Heard : CallStateMachine.Listener {
        val answers = mutableListOf<String>()
        var ended: String? = null
        override fun sendSignal(kind: String, callId: ByteArray, toMember: ByteArray, toDevice: ByteArray, mediaFingerprint: String, payload: String) = Unit
        override fun onIncomingCall(snapshot: CallSnapshot) = Unit
        override fun onRemoteAnswer(sdp: String) { answers.add(sdp) }
        override fun onRemoteCandidate(payloadJson: String) = Unit
        override fun onMissedCall(peerMemberHex: String, callIdHex: String, isVideo: Boolean) = Unit
        override fun onCallEnded(reason: String) { ended = reason }
        override fun onSnapshot(snapshot: CallSnapshot) = Unit
    }

    @Test
    fun nobodyElseCanAnswerOrEndACall() {
        val heard = Heard()
        val call = CallStateMachine(me.memberPubkey, me.devicePubkey, heard) {}
        val id = ByteArray(16) { 7 }
        val sdp = "v=0\r\na=fingerprint:sha-256 AA:BB\r\n"
        assertTrue(call.startOutgoing(id, mom.memberPubkey, mom.devicePubkey, false, sdp, "AA:BB", now))
        fun row(kind: String, from: Identity, device: ByteArray = from.devicePubkey) =
            CallSignalRow(Hex.encode(id), kind, from.memberHex(), Hex.encode(device), "AA:BB", sdp, now)
        for (kind in listOf("accept", "decline", "end")) call.onSignalRow(row(kind, stranger), now)
        assertEquals(CallPhase.OUTGOING, call.snapshot.phase)
        assertTrue(heard.answers.isEmpty())
        // Her other phone may answer.
        call.onSignalRow(row("accept", mom, stranger.devicePubkey), now)
        assertEquals(listOf(sdp), heard.answers)
        call.onSignalRow(row("end", stranger), now)
        assertNull(heard.ended)
        call.onSignalRow(row("end", mom), now)
        assertEquals("remote-ended", heard.ended)
    }

    // -- a new box's setup code --

    @Test
    fun aSetupCodeRidesInTheQrAndGoesToTheBox() {
        assertEquals(EntryRoute.Setup("https://box.test", "ABCD-EFGH"), EntryCode.parse("tinyweb://v1/setup?node=https%3A%2F%2Fbox.test&code=ABCD-EFGH"))
        assertEquals(EntryRoute.Setup("https://box.test"), EntryCode.parse(EntryCode.setupString("https://box.test")))
        assertEquals(EntryRoute.Setup("https://box.test"), EntryCode.parse("tinyweb://v1/setup?node=https%3A%2F%2Fbox.test&code="))
    }
}
