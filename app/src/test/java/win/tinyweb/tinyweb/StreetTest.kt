package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.ClanConfig
import win.tinyweb.wire.Neighborhood
import win.tinyweb.wire.NeighborhoodMemberRow

/** Street UI (P6): roster → houses and knock-only visitability (Dec 15). */
class StreetTest {

    private val nf = "a".repeat(64)
    private val mine = "b".repeat(64)
    private val other = "c".repeat(64)

    private fun row(
        founder: String,
        name: String,
        status: String = "active",
        neighborhoodFounder: String = nf,
    ): NeighborhoodMemberRow {
        val json = """
            {"household_founder_pubkey":"$founder","household_name":"$name",
            "neighborhood_founder_pubkey":"$neighborhoodFounder","status":"$status",
            "admitted_at":1,"admit_signature":"aa","accepted_at":2,
            "accept_signature":"bb","removed_at":null,"removed_signature":null}
        """.trimIndent()
        return Neighborhood.parseMemberRow(json)!!
    }

    private fun config() = ClanConfig(
        neighborhoodName = "Maple Street",
        neighborhoodFounderPubkey = nf,
        householdId = nf,
        foundingHouseholdName = "Founders",
        foundedAt = 1,
        signature = "sig",
    )

    @Test
    fun activeFamiliesBecomeHousesFoundingFirstAndYoursMarked() {
        val houses = StreetViewModel.houses(
            members = listOf(
                row(other, "Zephyrs"),
                row(mine, "Mine"),
                row(nf, "Founders"),
            ),
            clanConfig = config(),
            myPubkeyHex = mine,
        )
        assertEquals(listOf("Founders", "Mine", "Zephyrs"), houses.map { it.householdName })
        assertTrue(houses[0].isFounding)
        assertFalse(houses[0].isYours)
        assertTrue(houses[1].isYours)
        assertFalse(houses[1].isFounding)
    }

    @Test
    fun emptyAndPendingFamiliesExcluded() {
        assertTrue(
            StreetViewModel.houses(emptyList(), config(), mine).isEmpty(),
        )
        assertTrue(
            StreetViewModel.houses(listOf(row(other, "Pending", status = "pending")), config(), mine).isEmpty(),
        )
    }

    @Test
    fun knockVisitOnlyOwnHouseNotVisitable() {
        val houses = StreetViewModel.houses(
            members = listOf(row(nf, "Founders"), row(mine, "Mine"), row(other, "Zephyrs")),
            clanConfig = config(),
            myPubkeyHex = mine,
        )
        val yours = houses.first { it.isYours }
        assertFalse(yours.isVisitable)
        assertEquals(listOf(nf, other), houses.filter { it.isVisitable }.map { it.householdFounderPubkey })
    }

    @Test
    fun houseLookupByFounderPubkey() {
        val houses = StreetViewModel.houses(listOf(row(other, "Zephyrs")), config(), null)
        assertEquals("Zephyrs", StreetViewModel.house(other, houses)?.householdName)
        assertNull(StreetViewModel.house(mine, houses))
    }
}