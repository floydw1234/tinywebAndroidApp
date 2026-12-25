package win.tinyweb.wire

/**
 * Neighborhood roster + guest-visit wire types, mirroring
 * `neighborhood_member_json` / `clan_config_json` /
 * `neighborhood_guest_visit_json` and visit handlers in api.rs.
 */

data class ClanConfig(
    val neighborhoodName: String,
    val neighborhoodFounderPubkey: String,
    val neighborhoodId: String,
    val foundedAt: Long,
    val signature: String,
)

data class NeighborhoodMemberRow(
    val householdFounderPubkey: String,
    /** What the family calls itself now, or [Neighborhood.UNKNOWN_FAMILY]. */
    val householdName: String,
    val neighborhoodFounderPubkey: String,
    val status: String,
    val admittedAt: Long,
    val admitSignature: String,
    val acceptedAt: Long? = null,
    val acceptSignature: String? = null,
    val removedAt: Long? = null,
    val removedSignature: String? = null,
    val can: Capabilities = Capabilities.NONE,
) {
    /** In the neighborhood, or on the way in. */
    val isCurrent: Boolean get() = status == "active" || status == "pending"
}

data class NeighborhoodClanResponse(
    val clanConfig: ClanConfig?,
    val members: List<NeighborhoodMemberRow> = emptyList(),
    val can: Capabilities = Capabilities.NONE,
)

data class NeighborhoodMembersResponse(
    val members: List<NeighborhoodMemberRow>,
    val can: Capabilities = Capabilities.NONE,
)

/** One guest visit row from `neighborhood_guest_visit_json` (effective status from box when `now` given). */
data class NeighborhoodGuestVisit(
    val visitId: String,
    val visitorMemberPubkey: String,
    val visitorHouseholdFounderPubkey: String,
    val hostHouseholdFounderPubkey: String,
    val status: String,
    val knockedAt: Long,
    val admittedAt: Long? = null,
    val expiresAt: Long? = null,
    val closedAt: Long? = null,
    val knockSignature: String,
    val admitSignature: String? = null,
    val closedBy: String? = null,
    val closeReason: String? = null,
    val can: Capabilities = Capabilities.NONE,
)

object Neighborhood {

    /** A family whose own box has not said its name to this one yet, or that has none. */
    const val UNKNOWN_FAMILY = "A family"

    /**
     * What to call a family: its own name, or [UNKNOWN_FAMILY] for one
     * that has not given one. A name is never required to join, found or
     * be approved; this is the one place an unnamed family gets a label.
     */
    fun familyLabel(name: String?): String = name?.trim()?.ifEmpty { null } ?: UNKNOWN_FAMILY

    fun parseClanConfig(obj: String): ClanConfig? {
        val name = NodeClient.extractJsonString(obj, "neighborhood_name") ?: return null
        val founder = NodeClient.extractJsonString(obj, "neighborhood_founder_pubkey") ?: return null
        val neighborhoodId = NodeClient.extractJsonString(obj, "neighborhood_id") ?: return null
        val foundedAt = NodeClient.extractJsonLong(obj, "founded_at") ?: return null
        val sig = NodeClient.extractJsonString(obj, "signature") ?: return null
        return ClanConfig(
            neighborhoodName = name,
            neighborhoodFounderPubkey = founder,
            neighborhoodId = neighborhoodId,
            foundedAt = foundedAt,
            signature = sig,
        )
    }

    fun parseMemberRow(obj: String): NeighborhoodMemberRow? {
        val founder = NodeClient.extractJsonString(obj, "household_founder_pubkey") ?: return null
        val name = familyLabel(NodeClient.extractJsonString(obj, "household_name"))
        val nf = NodeClient.extractJsonString(obj, "neighborhood_founder_pubkey") ?: return null
        val status = NodeClient.extractJsonString(obj, "status") ?: return null
        val admittedAt = NodeClient.extractJsonLong(obj, "admitted_at") ?: return null
        val admitSig = NodeClient.extractJsonString(obj, "admit_signature") ?: return null
        return NeighborhoodMemberRow(
            householdFounderPubkey = founder,
            householdName = name,
            neighborhoodFounderPubkey = nf,
            status = status,
            admittedAt = admittedAt,
            admitSignature = admitSig,
            acceptedAt = NodeClient.extractJsonLong(obj, "accepted_at"),
            acceptSignature = NodeClient.extractJsonString(obj, "accept_signature"),
            removedAt = NodeClient.extractJsonLong(obj, "removed_at"),
            removedSignature = NodeClient.extractJsonString(obj, "removed_signature"),
            can = Capabilities.parse(obj),
        )
    }

    private fun extractNestedObject(json: String, key: String): String? {
        val needle = "\"$key\""
        val idx = json.indexOf(needle)
        if (idx < 0) return null
        val colon = json.indexOf(':', idx + needle.length)
        if (colon < 0) return null
        var i = colon + 1
        while (i < json.length && json[i].isWhitespace()) i++
        if (i >= json.length || json[i] != '{') return null
        var depth = 0
        var inStr = false
        var esc = false
        val start = i
        while (i < json.length) {
            val c = json[i]
            if (inStr) {
                if (esc) esc = false else if (c == '\\') esc = true else if (c == '"') inStr = false
            } else when (c) {
                '"' -> inStr = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return json.substring(start, i + 1)
                }
            }
            i++
        }
        return null
    }

    fun parseClanResponse(json: String): NeighborhoodClanResponse {
        val configObj = extractNestedObject(json, "clan_config")
        val config = configObj?.let { parseClanConfig(it) }
        val members = NodeClient.extractJsonObjects(json, "members").mapNotNull { parseMemberRow(it) }
        return NeighborhoodClanResponse(clanConfig = config, members = members, can = Capabilities.parse(json))
    }

    fun parseMembersResponse(json: String): NeighborhoodMembersResponse =
        NeighborhoodMembersResponse(
            NodeClient.extractJsonObjects(json, "members").mapNotNull { parseMemberRow(it) },
            Capabilities.parse(json),
        )

    fun parseGuestVisit(obj: String): NeighborhoodGuestVisit? {
        val visitId = NodeClient.extractJsonString(obj, "visit_id") ?: return null
        val visitor = NodeClient.extractJsonString(obj, "visitor_member_pubkey") ?: return null
        val visitorFounder = NodeClient.extractJsonString(obj, "visitor_household_founder_pubkey") ?: return null
        val hostFounder = NodeClient.extractJsonString(obj, "host_household_founder_pubkey") ?: return null
        val status = NodeClient.extractJsonString(obj, "status") ?: return null
        val knockedAt = NodeClient.extractJsonLong(obj, "knocked_at") ?: return null
        val knockSig = NodeClient.extractJsonString(obj, "knock_signature") ?: return null
        return NeighborhoodGuestVisit(
            visitId = visitId,
            visitorMemberPubkey = visitor,
            visitorHouseholdFounderPubkey = visitorFounder,
            hostHouseholdFounderPubkey = hostFounder,
            status = status,
            knockedAt = knockedAt,
            admittedAt = NodeClient.extractJsonLong(obj, "admitted_at"),
            expiresAt = NodeClient.extractJsonLong(obj, "expires_at"),
            closedAt = NodeClient.extractJsonLong(obj, "closed_at"),
            knockSignature = knockSig,
            admitSignature = NodeClient.extractJsonString(obj, "admit_signature"),
            closedBy = NodeClient.extractJsonString(obj, "closed_by"),
            closeReason = NodeClient.extractJsonString(obj, "close_reason"),
            can = Capabilities.parse(obj),
        )
    }

    fun parseVisitsResponse(json: String): List<NeighborhoodGuestVisit> =
        NodeClient.extractJsonObjects(json, "visits").mapNotNull { parseGuestVisit(it) }

    fun knockBody(
        visitorMemberHex: String,
        visitorHouseholdFounderHex: String,
        hostHouseholdFounderHex: String,
        knockedAt: Long,
        knockSignatureHex: String,
        knockSignerHex: String? = null,
    ): String = buildString {
        append("{")
        append("\"visitor_member_pubkey\":\"${visitorMemberHex.trim().lowercase()}\"")
        append(",\"visitor_household_founder_pubkey\":\"${visitorHouseholdFounderHex.trim().lowercase()}\"")
        append(",\"host_household_founder_pubkey\":\"${hostHouseholdFounderHex.trim().lowercase()}\"")
        append(",\"knocked_at\":$knockedAt")
        append(",\"knock_signature\":\"${knockSignatureHex.trim().lowercase()}\"")
        if (!knockSignerHex.isNullOrBlank()) {
            append(",\"knock_signer_pubkey\":\"${knockSignerHex.trim().lowercase()}\"")
        }
        append("}")
    }

    fun visitIdBody(visitId: String): String =
        """{"visit_id":"${NodeClient.jsonEscapeValue(visitId)}"}"""

    fun admitBody(visitId: String, admittedAt: Long, admitSignatureHex: String, expiresAt: Long? = null): String =
        buildString {
            append("{\"visit_id\":\"${NodeClient.jsonEscapeValue(visitId)}\",\"admitted_at\":$admittedAt")
            append(",\"admit_signature\":\"${admitSignatureHex.trim().lowercase()}\"")
            if (expiresAt != null) append(",\"expires_at\":$expiresAt")
            append("}")
        }

    fun signKnock(
        identity: Identity,
        visitorMemberHex: String,
        visitorHouseholdFounderHex: String,
        hostHouseholdFounderHex: String,
        knockedAt: Long,
        knockSignerHex: String? = null,
    ): String {
        val visitor = Hex.decode(visitorMemberHex.trim().lowercase())
        val digest = Digests.neighborhoodVisitKnockDigest(
            visitor,
            Hex.decode(visitorHouseholdFounderHex.trim().lowercase()),
            Hex.decode(hostHouseholdFounderHex.trim().lowercase()),
            knockedAt,
        )
        if (!knockSignerHex.isNullOrBlank() &&
            knockSignerHex.trim().lowercase() != identity.memberHex().lowercase()
        ) {
            throw IllegalArgumentException("knock signer must match the signing identity")
        }
        return Hex.encode(Crypto.ed25519Sign(digest, identity.memberSecret))
    }

    fun signAdmit(
        identity: Identity,
        visit: NeighborhoodGuestVisit,
        admittedAt: Long,
        expiresAt: Long? = null,
    ): String {
        val digest = Digests.neighborhoodVisitAdmitDigest(
            visit.visitId,
            Hex.decode(visit.visitorMemberPubkey.trim().lowercase()),
            Hex.decode(visit.hostHouseholdFounderPubkey.trim().lowercase()),
            admittedAt,
            expiresAt,
        )
        return Hex.encode(Crypto.ed25519Sign(digest, identity.memberSecret))
    }
}