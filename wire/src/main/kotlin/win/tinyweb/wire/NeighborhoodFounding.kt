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

/** One invitation in a family founder's Front Door inbox (`founding_invite_json`). */
data class FrontDoorInvite(
    val inviteId: String,
    val neighborhoodName: String,
    val neighborhoodFounderPubkey: String,
    val neighborhoodDataset: String? = null,
    val neighborhoodHouseholdId: String? = null,
    val foundingBoxUrl: String? = null,
    val targetBoxUrl: String? = null,
    val invitedHouseholdFounderPubkey: String? = null,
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
    val neighborhoodHouseholdId: String,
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
        "neighborhood_household_id" to neighborhoodHouseholdId,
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

    fun foundDigest(neighborhoodFounder: ByteArray, householdId: String, neighborhoodName: String, foundedAt: Long): ByteArray =
        Crypto.sha256(domain("TWCLANFOUND"), neighborhoodFounder, hashed(householdId), hashed(neighborhoodName), Digests.u64leBytes(foundedAt))

    fun admitDigest(neighborhoodFounder: ByteArray, householdFounder: ByteArray, householdName: String, admittedAt: Long): ByteArray =
        Crypto.sha256(domain("TWNBHADMIT"), neighborhoodFounder, householdFounder, Digests.u64leBytes(admittedAt), hashed(householdName))

    fun acceptDigest(neighborhoodFounder: ByteArray, householdFounder: ByteArray, householdName: String, acceptedAt: Long): ByteArray =
        Crypto.sha256(domain("TWNBHACCEPT"), neighborhoodFounder, householdFounder, Digests.u64leBytes(acceptedAt), hashed(householdName))

    fun removeDigest(neighborhoodFounder: ByteArray, householdFounder: ByteArray, removedAt: Long): ByteArray =
        Crypto.sha256(domain("TWNBHREMOVE"), neighborhoodFounder, householdFounder, Digests.u64leBytes(removedAt))

    fun withdrawDigest(neighborhoodFounder: ByteArray, householdFounder: ByteArray, removedAt: Long): ByteArray =
        Crypto.sha256(domain("TWNBHWITHDR"), neighborhoodFounder, householdFounder, Digests.u64leBytes(removedAt))

    fun declineDigest(neighborhoodFounder: ByteArray, householdFounder: ByteArray, inviteId: String, declinedAt: Long): ByteArray =
        Crypto.sha256(domain("TWNBHDECLIN"), neighborhoodFounder, householdFounder, hashed(inviteId), Digests.u64leBytes(declinedAt))

    /** Members are sorted by key and deduplicated before they are counted and hashed. */
    fun rosterDigest(householdFounder: ByteArray, members: List<ByteArray>, updatedAt: Long): ByteArray {
        require(householdFounder.size == 32 && members.all { it.size == 32 }) { "Invalid key." }
        val sorted = members.map { Hex.encode(it) }.distinct().sorted().map { Hex.decode(it) }
        return Crypto.sha256(
            domain("TWNBHROSTER"), householdFounder, Digests.u64leBytes(sorted.size.toLong()),
            *sorted.toTypedArray(), Digests.u64leBytes(updatedAt),
        )
    }

    // ---- Signed request bodies ----

    /** `POST /neighborhoods/create`: the founding family founds, admits and accepts itself in one. */
    fun foundBody(founder: Identity, neighborhoodName: String, householdName: String, foundedAt: Long): String = json(
        "neighborhood_name" to neighborhoodName,
        "household_id" to founder.memberHex(),
        "founding_household_name" to householdName,
        "founded_at" to foundedAt,
        "signature" to sign(foundDigest(founder.memberPubkey, founder.memberHex(), neighborhoodName, foundedAt), founder),
        "admit_signature" to sign(admitDigest(founder.memberPubkey, founder.memberPubkey, householdName, foundedAt), founder),
        "accept_signature" to sign(acceptDigest(founder.memberPubkey, founder.memberPubkey, householdName, foundedAt), founder),
    )

    /**
     * `POST /frontdoor/inbox/accept`, signing the household name the
     * invitation gives. It carries the family's signed roster, so the
     * neighborhood knows who lives there from the start.
     */
    fun acceptBody(founder: Identity, invite: FrontDoorInvite, acceptedAt: Long, roles: List<NodeFamilyRole>, rosterUpdatedAt: Long): String = json(
        "invite_id" to invite.inviteId,
        "accepted_at" to acceptedAt,
        "accept_signature" to sign(
            acceptDigest(key(invite.neighborhoodFounderPubkey), founder.memberPubkey, invite.invitedHouseholdName.orEmpty(), acceptedAt), founder,
        ),
        "family_roster" to signedRoster(founder, roles, rosterUpdatedAt),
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
    fun removeBody(neighborhoodFounder: Identity, householdFounderHex: String, removedAt: Long, peerNodePubkey: String?): String = json(
        "neighborhood_founder_pubkey" to neighborhoodFounder.memberHex(),
        "household_founder_pubkey" to householdFounderHex,
        "removed_at" to removedAt,
        "signature" to sign(removeDigest(neighborhoodFounder.memberPubkey, key(householdFounderHex), removedAt), neighborhoodFounder),
        "peer_node_pubkey" to peerNodePubkey?.ifEmpty { null },
    )

    /** `POST /neighborhood/withdraw`, by the leaving family's founder. */
    fun withdrawBody(householdFounder: Identity, neighborhoodFounderHex: String, removedAt: Long): String = json(
        "neighborhood_founder_pubkey" to neighborhoodFounderHex,
        "household_founder_pubkey" to householdFounder.memberHex(),
        "removed_at" to removedAt,
        "signature" to sign(withdrawDigest(key(neighborhoodFounderHex), householdFounder.memberPubkey, removedAt), householdFounder),
    )

    /** Who a family's roster names: everyone who lives there, always its founder, never a helper. */
    fun rosterMembers(roles: List<NodeFamilyRole>, founderHex: String): List<String> =
        (roles.filterNot { it.isHelper }.map { it.memberHex } + founderHex).map { Hex.encode(key(it)) }.distinct().sorted()

    /** `POST /neighborhood/roster`: this family's current members, signed by its founder. */
    fun rosterBody(founder: Identity, roles: List<NodeFamilyRole>, updatedAt: Long): String = json(
        "household_founder_pubkey" to founder.memberHex(),
        "family_roster" to signedRoster(founder, roles, updatedAt),
    )

    private fun signedRoster(founder: Identity, roles: List<NodeFamilyRole>, updatedAt: Long): RawJson {
        val members = rosterMembers(roles, founder.memberHex())
        return RawJson(
            json(
                "member_pubkeys" to RawJson(members.joinToString(",", "[", "]") { "\"$it\"" }),
                "updated_at" to updatedAt,
                "signature" to sign(rosterDigest(founder.memberPubkey, members.map { Hex.decode(it) }, updatedAt), founder),
            ),
        )
    }

    // ---- Invitations ----

    /**
     * An invitation to the family whose box is [targetBoxUrl]. Only the
     * address is asked for: that box says who the family is.
     */
    fun buildInvite(
        founder: Identity, neighborhoodName: String, dataset: String, foundingBoxUrl: String,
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
            neighborhoodFounderPubkey = me, neighborhoodHouseholdId = me,
            foundingBoxUrl = NeighborhoodUrls.normalize(foundingBoxUrl), targetBoxUrl = NeighborhoodUrls.normalize(targetBoxUrl),
            memberFamilies = memberFamilies, expiresAt = expiresAt, verifierHash = Hex.encode(verifier), sealedPayload = "",
            signature = sign(
                RemoteInvite.founderDigest(inviteId, "user", founder.memberPubkey, "resident", me, expiresAt, verifier), founder,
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
        "household_id" to i.neighborhoodHouseholdId,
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
                neighborhoodHouseholdId = text("household_id"),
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
                neighborhoodHouseholdId = stored.neighborhoodHouseholdId ?: stored.neighborhoodFounderPubkey,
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
            neighborhoodDataset = text("neighborhood_dataset")?.ifEmpty { null },
            neighborhoodHouseholdId = text("neighborhood_household_id"),
            foundingBoxUrl = text("founding_box_url"), targetBoxUrl = text("target_box_url"),
            invitedHouseholdFounderPubkey = text("invited_household_founder_pubkey"),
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
    )

    /**
     * `POST /neighborhood/admit`, by the neighborhood's founder
     * (mirrors iOS `NeighborhoodFoundingCrypto.admitSignature`):
     * the same admit digest and signing path as the founding
     * self-admission in [foundBody], over another household.
     */
    fun admitBody(founder: Identity, householdFounderHex: String, householdName: String, admittedAt: Long): String = json(
        "neighborhood_founder_pubkey" to founder.memberHex(),
        "household_founder_pubkey" to householdFounderHex,
        "household_name" to householdName,
        "admitted_at" to admittedAt,
        "admit_signature" to sign(admitDigest(founder.memberPubkey, key(householdFounderHex), householdName, admittedAt), founder),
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
