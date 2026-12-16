package win.tinyweb.tinyweb

import win.tinyweb.wire.ClanConfig
import win.tinyweb.wire.NeighborhoodMemberRow

/** One house on the Street (mirrors iOS `StreetHouse`). */
data class StreetHouse(
    val householdFounderPubkey: String,
    val householdName: String,
    val isFounding: Boolean,
    val isYours: Boolean,
) {
    /** Knock/visit is for other families' houses only. */
    val isVisitable: Boolean get() = !isYours
}

/** Roster → houses mapping (mirrors iOS `StreetViewModel`). */
object StreetViewModel {

    fun foundingFounderPubkey(
        members: List<NeighborhoodMemberRow>,
        clanConfig: ClanConfig?,
    ): String? {
        if (clanConfig != null && clanConfig.neighborhoodFounderPubkey.isNotEmpty()) {
            return clanConfig.neighborhoodFounderPubkey
        }
        return members.firstOrNull {
            it.householdFounderPubkey == it.neighborhoodFounderPubkey
        }?.householdFounderPubkey
    }

    fun houses(
        members: List<NeighborhoodMemberRow>,
        clanConfig: ClanConfig?,
        myPubkeyHex: String?,
    ): List<StreetHouse> {
        val founding = foundingFounderPubkey(members, clanConfig)
        val seen = mutableSetOf<String>()
        val active = members.filter { row ->
            if (row.status != "active") return@filter false
            if (row.householdFounderPubkey.isEmpty()) return@filter false
            seen.add(row.householdFounderPubkey)
        }
        val mapped = active.map { row ->
            StreetHouse(
                householdFounderPubkey = row.householdFounderPubkey,
                householdName = row.householdName,
                isFounding = founding != null && row.householdFounderPubkey == founding,
                isYours = myPubkeyHex != null && row.householdFounderPubkey == myPubkeyHex,
            )
        }
        return mapped.sortedWith { a, b ->
            when {
                a.isFounding != b.isFounding -> if (a.isFounding) -1 else 1
                a.isYours != b.isYours -> if (a.isYours) -1 else 1
                else -> {
                    val byName = a.householdName.compareTo(b.householdName, ignoreCase = true)
                    if (byName != 0) byName else a.householdFounderPubkey.compareTo(b.householdFounderPubkey)
                }
            }
        }
    }

    fun house(forFounderPubkey: String, houses: List<StreetHouse>): StreetHouse? =
        houses.firstOrNull { it.householdFounderPubkey == forFounderPubkey }
}