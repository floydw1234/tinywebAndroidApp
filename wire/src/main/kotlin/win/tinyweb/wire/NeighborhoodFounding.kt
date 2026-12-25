package win.tinyweb.wire

/**
 * Starting, inviting to, joining and leaving a neighborhood: wire types,
 * signatures and request bodies, mirroring iOS
 * `NeighborhoodFounding.swift`. Digest layouts are the box's
 * (`identity.rs`); the bodies are exactly what `api.rs` reads.
 */

data class NeighborhoodMemberFamily(val householdFounderPubkey: String, val householdName: String)

/** Addresses of a box and of the neighborhoods it hosts. */
object NeighborhoodUrls {
    const val DEFAULT_DATASET: String = "hood"

    fun normalize(raw: String): String = raw.trim().trimEnd('/')

    /** `<box>/d/<dataset>`: where a neighborhood's own routes live on a box. */
    fun hoodBase(nodeBaseUrl: String, dataset: String): String =
        "${primaryBase(nodeBaseUrl)}/d/$dataset"

    /** The box itself: [nodeBaseUrl] without a trailing `/d/<name>`. */
    fun primaryBase(nodeBaseUrl: String): String {
        val trimmed = normalize(nodeBaseUrl)
        return try {
            val uri = java.net.URI(trimmed)
            val segments = uri.path.trim('/').split('/').filter { it.isNotEmpty() }
            val at = segments.indexOf("d")
            if (at < 0 || at == segments.lastIndex) return trimmed
            val path = segments.take(at).joinToString("") { "/$it" }
            val port = if (uri.port > 0) ":${uri.port}" else ""
            "${uri.scheme ?: "https"}://${uri.host ?: return trimmed}$port$path"
        } catch (_: Exception) {
            trimmed
        }
    }

    /** The `<name>` of a `/d/<name>` base, or null for the box itself. */
    fun datasetOf(nodeBaseUrl: String): String? =
        normalize(nodeBaseUrl).substringAfter("/d/", "").substringBefore('/').takeIf { it.isNotEmpty() }
}

/** One neighborhood the family's box says the family is in (`GET /family/neighborhoods`). */
data class FamilyNeighborhood(
    /** The neighborhood's name on that box, as in `/d/<dataset>`. */
    val dataset: String,
    val name: String,
) {
    companion object {
        private val LIST = Regex("\"neighborhoods\"\\s*:\\s*\\[")

        /**
         * The whole list or a failure, never part of it: whatever is not in
         * the list is taken off the phone.
         */
        fun parseList(json: String): List<FamilyNeighborhood> {
            check(LIST.containsMatchIn(json)) { INCOMPLETE }
            return NodeClient.extractJsonObjects(json, "neighborhoods").map { row ->
                FamilyNeighborhood(
                    dataset = checkNotNull(NodeClient.extractJsonString(row, "dataset")?.ifEmpty { null }) { INCOMPLETE },
                    name = NodeClient.extractJsonString(row, "name").orEmpty(),
                )
            }
        }

        private const val INCOMPLETE = "The family box sent an incomplete list of neighborhoods. Try again."
    }
}

/** One invitation in a family founder's Front Door inbox (`founding_invite_json`). */
data class FrontDoorInvite(
    val inviteId: String,
    val neighborhoodName: String,
    val neighborhoodFounderPubkey: String,
    val neighborhoodId: String,
    val neighborhoodDataset: String? = null,
    val foundingBoxUrl: String? = null,
    val targetBoxUrl: String? = null,
    val invitedHouseholdFounderPubkey: String? = null,
    /** The invited family's id, as its own box said: what the founder admits. */
    val invitedFamilyId: String? = null,
    val invitedHouseholdName: String? = null,
    val memberFamilies: List<NeighborhoodMemberFamily> = emptyList(),
    val expiresAt: Long? = null,
    val status: String? = null,
    val sealedPayload: String? = null,
    val signature: String? = null,
    /** `direct` when the invited family's own box took it; `words` when it went by link. */
    val transport: String? = null,
) {
    /** The family accepted, and the neighborhood's founder has not approved it yet. */
    val awaitsFounder: Boolean get() = status == NeighborhoodPlace.AWAITING_FOUNDER
    val isAnswerable: Boolean get() = status == null || status == "pending" || status == "delivered"
    /** The neighborhood's name on the box that founded it. */
    val foundingDataset: String get() = neighborhoodDataset ?: NeighborhoodUrls.DEFAULT_DATASET
}

data class FrontDoorInbox(
    val incoming: List<FrontDoorInvite> = emptyList(),
    val outgoing: List<FrontDoorInvite> = emptyList(),
)

/**
 * Where this family's box put a neighborhood it founded or joined: the
 * reply to both. Each box picks its own [dataset] name. [synced] says
 * whether a joined one has arrived from the founding box yet. Taking back
 * an acceptance answers with the [dataset] given up.
 */
data class NeighborhoodPlace(val dataset: String?, val synced: Boolean, val error: String?, val status: String? = null) {
    /** Accepted, but the neighborhood's founder has yet to approve the family. */
    val awaitsFounder: Boolean get() = status == AWAITING_FOUNDER

    companion object { const val AWAITING_FOUNDER = "awaiting_founder" }
}

/** `POST /neighborhood/invite` reply. The household fields name the
 * invited family when the founding box learned them from the
 * delivery response; both are absent when it could not. */
data class NeighborhoodInviteReply(
    val transport: String?,
    val delivered: Boolean,
    val error: String?,
    val invitedHouseholdFounderPubkey: String? = null,
    val invitedHouseholdName: String? = null,
    val invitedFamilyId: String? = null,
)

/**
 * The full invitation the box reads (`parse_founding_payload`), shared by
 * sending one and by adding a received one with its three words.
 */
data class FoundingInvite(
    val inviteId: String,
    val neighborhoodName: String,
    val neighborhoodDataset: String,
    val neighborhoodFounderPubkey: String,
    val neighborhoodId: String,
    val foundingBoxUrl: String,
    val targetBoxUrl: String,
    val invitedHouseholdFounderPubkey: String? = null,
    val invitedHouseholdName: String? = null,
    val memberFamilies: List<NeighborhoodMemberFamily> = emptyList(),
    val expiresAt: Long,
    val verifierHash: String,
    val sealedPayload: String,
    val signature: String,
) {
    /**
     * An unknown invited family is left out, not sent empty: the box
     * learns it from the target box. [wordKeyHex] is sent only when
     * adding a received invitation.
     */
    fun body(wordKeyHex: String? = null): String = json(
        "invite_id" to inviteId,
        "neighborhood_name" to neighborhoodName,
        "neighborhood_dataset" to neighborhoodDataset,
        "neighborhood_founder_pubkey" to neighborhoodFounderPubkey,
        "neighborhood_id" to neighborhoodId,
        "founding_box_url" to foundingBoxUrl,
        "target_box_url" to targetBoxUrl,
        "invited_household_founder_pubkey" to invitedHouseholdFounderPubkey?.ifEmpty { null },
        "invited_household_name" to invitedHouseholdName?.ifEmpty { null },
        "member_families" to familiesJson(memberFamilies),
        "expires_at" to expiresAt,
        "verifier_hash" to verifierHash,
        "sealed_payload" to sealedPayload,
        "signature" to signature,
        "word_key" to wordKeyHex,
    )
}

/** An invitation ready to send, with the words and link to share if it cannot be delivered. */
data class BuiltNeighborhoodInvite(val body: String, val words: List<String>, val link: String)

/** A received invitation opened with its three words. */
data class OpenedFoundingInvite(val invite: FoundingInvite, val wordKeyHex: String)

object NeighborhoodFounding {
    private fun domain(name: String) = "$name\u0000".toByteArray(Charsets.UTF_8)
    private fun hashed(text: String) = Crypto.sha256(text.toByteArray(Charsets.UTF_8))
    private fun key(hex: String): ByteArray = Hex.decode(hex.trim().lowercase()).also { require(it.size == 32) { "Invalid key." } }
    private fun sign(digest: ByteArray, signer: Identity) = Hex.encode(Crypto.ed25519Sign(digest, signer.memberSecret))

    // ---- Digests (identity.rs) ----

    /** A neighborhood's id is [ID_BYTE_COUNT] random bytes, picked by the phone that founds it. */
    const val ID_BYTE_COUNT = 32

    /** A family's id is [FAMILY_ID_BYTE_COUNT] random bytes, picked once by its founder's phone. */
    const val FAMILY_ID_BYTE_COUNT = 32

    /** The family's founder vouches for the family's id (`identity::family_id_digest`). */
    fun familyIdDigest(householdFounder: ByteArray, familyId: ByteArray, createdAt: Long): ByteArray =
        Crypto.sha256(domain("TWFAMILYID"), householdFounder, familyId, Digests.u64leBytes(createdAt))

    /** The name is not signed: it may change, and the id says which neighborhood this is. */
    fun foundDigest(neighborhoodFounder: ByteArray, neighborhoodId: ByteArray, foundedAt: Long): ByteArray =
        Crypto.sha256(domain("TWCLANFOUND"), neighborhoodFounder, neighborhoodId, Digests.u64leBytes(foundedAt))

    /**
     * Approvals name the neighborhood and the family by their ids, never
     * by name: names may change. The family's founder key says who speaks
     * for it.
     */
    fun admitDigest(neighborhoodFounder: ByteArray, neighborhoodId: ByteArray, householdFounder: ByteArray, familyId: ByteArray, admittedAt: Long): ByteArray =
        Crypto.sha256(domain("TWNBHADMIT"), neighborhoodFounder, neighborhoodId, householdFounder, familyId, Digests.u64leBytes(admittedAt))

    /**
     * Also names the box the family lives on, so every other box of the
     * neighborhood can check which one speaks for this family.
     */
    fun acceptDigest(neighborhoodFounder: ByteArray, neighborhoodId: ByteArray, householdFounder: ByteArray, familyId: ByteArray, boxNode: ByteArray, acceptedAt: Long): ByteArray =
        Crypto.sha256(domain("TWNBHACCEPT"), neighborhoodFounder, neighborhoodId, householdFounder, familyId, boxNode, Digests.u64leBytes(acceptedAt))

    fun removeDigest(neighborhoodFounder: ByteArray, neighborhoodId: ByteArray, householdFounder: ByteArray, removedAt: Long): ByteArray =
        Crypto.sha256(domain("TWNBHREMOVE"), neighborhoodFounder, neighborhoodId, householdFounder, Digests.u64leBytes(removedAt))

    fun withdrawDigest(neighborhoodFounder: ByteArray, neighborhoodId: ByteArray, householdFounder: ByteArray, removedAt: Long): ByteArray =
        Crypto.sha256(domain("TWNBHWITHDR"), neighborhoodFounder, neighborhoodId, householdFounder, Digests.u64leBytes(removedAt))

    fun declineDigest(neighborhoodFounder: ByteArray, householdFounder: ByteArray, inviteId: String, declinedAt: Long): ByteArray =
        Crypto.sha256(domain("TWNBHDECLIN"), neighborhoodFounder, householdFounder, hashed(inviteId), Digests.u64leBytes(declinedAt))

    // ---- Signed request bodies ----

    /**
     * `POST /family/id`, by the family's founder, once: the family's own
     * id, which neighborhood approvals sign.
     */
    fun familyIdBody(founder: Identity, createdAt: Long, familyId: ByteArray = Crypto.randomBytes(FAMILY_ID_BYTE_COUNT)): String = json(
        "family_id" to Hex.encode(familyId),
        "created_at" to createdAt,
        "signature" to sign(familyIdDigest(founder.memberPubkey, familyId, createdAt), founder),
    )

    /**
     * This family's id, from its own [box]. A family with none yet gets
     * one now, made and signed by its [founder]'s phone: only the founder
     * may give it, once, and the box keeps the first it is given.
     */
    fun familyId(box: NodeClient, founder: Identity, nowSeconds: Long): String =
        box.familyId(founder) ?: box.setFamilyId(founder, familyIdBody(founder, nowSeconds))
            ?: error("Your box did not keep your family's id. Try again.")

    /**
     * `POST /neighborhoods/create`: the founding family founds, admits and
     * accepts itself in one. [familyIdHex] is this family's id and
     * [boxNodeHex] its own box.
     */
    fun foundBody(
        founder: Identity, neighborhoodName: String, familyIdHex: String, boxNodeHex: String, foundedAt: Long,
        neighborhoodId: ByteArray = Crypto.randomBytes(ID_BYTE_COUNT),
    ): String {
        val family = key(familyIdHex)
        return json(
            "neighborhood_name" to neighborhoodName,
            "neighborhood_id" to Hex.encode(neighborhoodId),
            "founded_at" to foundedAt,
            "signature" to sign(foundDigest(founder.memberPubkey, neighborhoodId, foundedAt), founder),
            "admit_signature" to sign(admitDigest(founder.memberPubkey, neighborhoodId, founder.memberPubkey, family, foundedAt), founder),
            "accept_signature" to sign(acceptDigest(founder.memberPubkey, neighborhoodId, founder.memberPubkey, family, key(boxNodeHex), foundedAt), founder),
        )
    }

    /**
     * `POST /frontdoor/inbox/accept`. [boxNodeHex] is this family's own
     * box: the neighborhood asks it who lives there. [familyIdHex] is
     * this family's id: the box checks it is the one it holds.
     */
    fun acceptBody(founder: Identity, invite: FrontDoorInvite, familyIdHex: String, boxNodeHex: String, acceptedAt: Long): String = json(
        "invite_id" to invite.inviteId,
        "accepted_at" to acceptedAt,
        "accept_signature" to sign(
            acceptDigest(key(invite.neighborhoodFounderPubkey), key(invite.neighborhoodId), founder.memberPubkey, key(familyIdHex), key(boxNodeHex), acceptedAt), founder,
        ),
    )

    /** `POST /frontdoor/inbox/decline`. */
    fun declineBody(founder: Identity, invite: FrontDoorInvite, declinedAt: Long): String = json(
        "invite_id" to invite.inviteId,
        "neighborhood_founder_pubkey" to invite.neighborhoodFounderPubkey,
        "household_founder_pubkey" to founder.memberHex(),
        "declined_at" to declinedAt,
        "signature" to sign(declineDigest(key(invite.neighborhoodFounderPubkey), founder.memberPubkey, invite.inviteId, declinedAt), founder),
    )

    /** `POST /neighborhood/remove`, by the neighborhood's founder. */
    fun removeBody(neighborhoodFounder: Identity, neighborhoodIdHex: String, householdFounderHex: String, removedAt: Long, peerNodePubkey: String?): String = json(
        "neighborhood_founder_pubkey" to neighborhoodFounder.memberHex(),
        "household_founder_pubkey" to householdFounderHex,
        "removed_at" to removedAt,
        "signature" to sign(removeDigest(neighborhoodFounder.memberPubkey, key(neighborhoodIdHex), key(householdFounderHex), removedAt), neighborhoodFounder),
        "peer_node_pubkey" to peerNodePubkey?.ifEmpty { null },
    )

    /** `POST /neighborhood/withdraw`, by the leaving family's founder. */
    fun withdrawBody(householdFounder: Identity, neighborhoodFounderHex: String, neighborhoodIdHex: String, removedAt: Long): String = json(
        "neighborhood_founder_pubkey" to neighborhoodFounderHex,
        "household_founder_pubkey" to householdFounder.memberHex(),
        "removed_at" to removedAt,
        "signature" to sign(withdrawDigest(key(neighborhoodFounderHex), key(neighborhoodIdHex), householdFounder.memberPubkey, removedAt), householdFounder),
    )

    // ---- Invitations ----

    /**
     * An invitation to the family whose box is [targetBoxUrl]. Only the
     * address is asked for: that box says who the family is.
     */
    fun buildInvite(
        founder: Identity, neighborhoodName: String, neighborhoodIdHex: String, dataset: String, foundingBoxUrl: String,
        targetBoxUrl: String, memberFamilies: List<NeighborhoodMemberFamily>, nowSeconds: Long,
    ): BuiltNeighborhoodInvite {
        val inviteId = Crypto.randomBytes(RemoteInvite.INVITE_BYTE_COUNT)
        val words = RemoteInviteWords.pickThree()
        require(words.size == 3) { "The word list is missing. Reinstall the app and try again." }
        val wordKey = RemoteInvite.wordKey(inviteId, RemoteInviteWords.normalize(words))
        val verifier = RemoteInvite.verifierHash(wordKey)
        val expiresAt = nowSeconds + RemoteInvite.EXPIRY_SECONDS
        val me = founder.memberHex()
        val unsealed = FoundingInvite(
            inviteId = Hex.encode(inviteId), neighborhoodName = neighborhoodName, neighborhoodDataset = dataset,
            neighborhoodFounderPubkey = me, neighborhoodId = neighborhoodIdHex,
            foundingBoxUrl = NeighborhoodUrls.normalize(foundingBoxUrl), targetBoxUrl = NeighborhoodUrls.normalize(targetBoxUrl),
            memberFamilies = memberFamilies, expiresAt = expiresAt, verifierHash = Hex.encode(verifier), sealedPayload = "",
            signature = sign(
                RemoteInvite.founderDigest(inviteId, "user", founder.memberPubkey, "resident", neighborhoodIdHex, expiresAt, verifier), founder,
            ),
        )
        val invite = unsealed.copy(sealedPayload = RemoteInvite.sealJson(sealedJson(unsealed), wordKey))
        return BuiltNeighborhoodInvite(
            invite.body(), words, RemoteInviteLinkCodec.buildLink(invite.foundingBoxUrl, invite.inviteId, invite.sealedPayload),
        )
    }

    /** What the link carries: everything the invited founder's phone needs to rebuild the invitation. */
    private fun sealedJson(i: FoundingInvite): String = json(
        "v" to 2L,
        "invite_id" to i.inviteId,
        "neighborhood_id" to i.neighborhoodId,
        "role" to "user",
        "membership_kind" to "resident",
        "sponsor" to i.neighborhoodFounderPubkey,
        "issuer" to i.neighborhoodFounderPubkey,
        "expires_at" to i.expiresAt,
        "signature" to i.signature,
        "neighborhood_name" to i.neighborhoodName,
        "neighborhood_dataset" to i.neighborhoodDataset,
        "founding_box_url" to i.foundingBoxUrl,
        "target_box_url" to i.targetBoxUrl,
        "member_families" to familiesJson(i.memberFamilies),
    )

    /** Opens a received link with its three words; null when they do not fit or it is not a neighborhood's. */
    fun openLink(link: RemoteInviteLink, words: List<String>): OpenedFoundingInvite? = try {
        val wordKey = RemoteInvite.wordKey(link.inviteId, words)
        val sealed = RemoteInvite.unsealJson(link.sealedPayload, wordKey)
        fun text(name: String) = requireNotNull(NodeClient.extractJsonString(sealed, name))
        require(text("invite_id").equals(link.inviteId, ignoreCase = true))
        OpenedFoundingInvite(
            FoundingInvite(
                inviteId = link.inviteId, neighborhoodName = text("neighborhood_name"),
                neighborhoodDataset = text("neighborhood_dataset"), neighborhoodFounderPubkey = text("sponsor"),
                neighborhoodId = text("neighborhood_id"),
                foundingBoxUrl = NeighborhoodUrls.normalize(text("founding_box_url").ifEmpty { link.nodeBase.orEmpty() }),
                targetBoxUrl = text("target_box_url"),
                invitedHouseholdFounderPubkey = NodeClient.extractJsonString(sealed, "invited_household_founder_pubkey"),
                invitedHouseholdName = NodeClient.extractJsonString(sealed, "invited_household_name"),
                memberFamilies = parseFamilies(sealed),
                expiresAt = requireNotNull(NodeClient.extractJsonLong(sealed, "expires_at")),
                verifierHash = Hex.encode(RemoteInvite.verifierHash(wordKey)),
                sealedPayload = link.sealedPayload, signature = text("signature"),
            ),
            Hex.encode(wordKey),
        )
    } catch (e: IllegalArgumentException) { null }

    /** Opens an invitation already in the inbox; null when the box did not send all of it. */
    fun openStored(stored: FrontDoorInvite, words: List<String>): OpenedFoundingInvite? {
        val wordKey = RemoteInvite.wordKey(stored.inviteId, words)
        return OpenedFoundingInvite(
            FoundingInvite(
                inviteId = stored.inviteId, neighborhoodName = stored.neighborhoodName,
                neighborhoodDataset = stored.neighborhoodDataset ?: NeighborhoodUrls.DEFAULT_DATASET,
                neighborhoodFounderPubkey = stored.neighborhoodFounderPubkey,
                neighborhoodId = stored.neighborhoodId,
                foundingBoxUrl = stored.foundingBoxUrl.orEmpty(), targetBoxUrl = stored.targetBoxUrl.orEmpty(),
                invitedHouseholdFounderPubkey = stored.invitedHouseholdFounderPubkey,
                invitedHouseholdName = stored.invitedHouseholdName, memberFamilies = stored.memberFamilies,
                expiresAt = stored.expiresAt ?: return null, verifierHash = Hex.encode(RemoteInvite.verifierHash(wordKey)),
                sealedPayload = stored.sealedPayload?.ifEmpty { null } ?: return null,
                signature = stored.signature?.ifEmpty { null } ?: return null,
            ),
            Hex.encode(wordKey),
        )
    }

    // ---- Replies ----

    private fun parseFamilies(obj: String) = NodeClient.extractJsonObjects(obj, "member_families").mapNotNull {
        NeighborhoodMemberFamily(
            NodeClient.extractJsonString(it, "household_founder_pubkey") ?: return@mapNotNull null,
            NodeClient.extractJsonString(it, "household_name").orEmpty(),
        )
    }

    private fun parseInvite(obj: String): FrontDoorInvite? {
        fun text(name: String) = NodeClient.extractJsonString(obj, name)
        return FrontDoorInvite(
            inviteId = text("invite_id") ?: return null,
            neighborhoodName = text("neighborhood_name") ?: return null,
            neighborhoodFounderPubkey = text("neighborhood_founder_pubkey") ?: return null,
            neighborhoodId = text("neighborhood_id") ?: return null,
            neighborhoodDataset = text("neighborhood_dataset")?.ifEmpty { null },
            foundingBoxUrl = text("founding_box_url"), targetBoxUrl = text("target_box_url"),
            invitedHouseholdFounderPubkey = text("invited_household_founder_pubkey"),
            invitedFamilyId = text("invited_family_id")?.ifEmpty { null },
            invitedHouseholdName = text("invited_household_name"), memberFamilies = parseFamilies(obj),
            expiresAt = NodeClient.extractJsonLong(obj, "expires_at"), status = text("status"),
            sealedPayload = text("sealed_payload"), signature = text("signature"),
            transport = text("transport"),
        )
    }

    fun parseInbox(json: String) = FrontDoorInbox(
        NodeClient.extractJsonObjects(json, "incoming").mapNotNull(::parseInvite),
        NodeClient.extractJsonObjects(json, "outgoing").mapNotNull(::parseInvite),
    )

    fun parsePlace(json: String) = NeighborhoodPlace(
        NodeClient.extractJsonString(json, "neighborhood_dataset")?.ifEmpty { null },
        NodeClient.extractJsonBool(json, "synced") ?: false,
        NodeClient.extractJsonString(json, "error"),
        NodeClient.extractJsonString(json, "status"),
    )

    fun parseInviteReply(json: String) = NeighborhoodInviteReply(
        NodeClient.extractJsonString(json, "transport"),
        NodeClient.extractJsonBool(json, "delivered") ?: false,
        NodeClient.extractJsonString(json, "error"),
        NodeClient.extractJsonString(json, "invited_household_founder_pubkey")?.ifEmpty { null },
        NodeClient.extractJsonString(json, "invited_household_name")?.ifEmpty { null },
        NodeClient.extractJsonString(json, "invited_family_id")?.ifEmpty { null },
    )

    /**
     * `POST /neighborhood/admit`, by the neighborhood's founder
     * (mirrors iOS `NeighborhoodFoundingCrypto.admitSignature`):
     * the same admit digest and signing path as the founding
     * self-admission in [foundBody], over another household.
     */
    fun admitBody(founder: Identity, neighborhoodIdHex: String, householdFounderHex: String, familyIdHex: String, admittedAt: Long): String = json(
        "neighborhood_founder_pubkey" to founder.memberHex(),
        "household_founder_pubkey" to householdFounderHex,
        "family_id" to familyIdHex,
        "admitted_at" to admittedAt,
        "admit_signature" to sign(
            admitDigest(founder.memberPubkey, key(neighborhoodIdHex), key(householdFounderHex), key(familyIdHex), admittedAt), founder,
        ),
    )

    /**
     * True when a box that ANSWERED proves this family is no longer in the
     * neighborhood: it has none, or its member list leaves this family
     * out. An empty list beside a neighborhood proves nothing (it lags
     * right after founding), nor does not knowing the family's founder.
     */
    fun isGone(config: ClanConfig?, members: List<NeighborhoodMemberRow>, myFounderHex: String?): Boolean {
        if (myFounderHex.isNullOrEmpty()) return false
        if (config == null) return true
        return members.isNotEmpty() && members.none {
            it.householdFounderPubkey.equals(myFounderHex, ignoreCase = true) && it.isCurrent
        }
    }
}

private class RawJson(val text: String)

private fun familiesJson(families: List<NeighborhoodMemberFamily>) = RawJson(
    families.joinToString(",", "[", "]") {
        json("household_founder_pubkey" to it.householdFounderPubkey, "household_name" to it.householdName)
    },
)

/** A JSON object of strings, whole numbers and [RawJson]; null fields are left out. */
private fun json(vararg fields: Pair<String, Any?>): String = fields.filter { it.second != null }.joinToString(",", "{", "}") { (name, value) ->
    "\"$name\":" + when (value) {
        is RawJson -> value.text
        is Long -> value.toString()
        else -> "\"${NodeClient.jsonEscapeValue(value as String)}\""
    }
}
