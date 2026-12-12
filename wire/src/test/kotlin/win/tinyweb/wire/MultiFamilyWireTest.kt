package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** P4 wire: hosted `/d/<name>` bases and household-name rendering inputs, vs the box parser. */
class MultiFamilyWireTest {

    @Test
    fun hostedBaseCarriesDatasetPrefixIntoEveryRequestUrl() {
        // Box DatasetRouter strips `/d/<name>` and verifies the signed
        // digest over the stripped path; the client URL keeps the prefix.
        assertEquals(
            "https://box.test/d/hosted/family/roles",
            NodeClient.requestUrl("https://box.test/d/hosted", "/family/roles"),
        )
        assertEquals(
            "https://box.test/d/hosted/household/config",
            NodeClient.requestUrl("https://box.test/d/hosted/", "/household/config"),
        )
        assertEquals(
            "https://box.test/d/hosted/enroll/begin",
            NodeClient.requestUrl("https://box.test/d/hosted", "/enroll/begin"),
        )
        assertEquals(
            "https://box.test/api/family/roles",
            NodeClient.requestUrl("https://box.test/api", "/family/roles"),
        )
        assertEquals(
            "https://box.test/d/hosted/users?x=1",
            NodeClient.requestUrl("https://box.test/d/hosted", "/users", "x=1"),
        )
    }

    @Test
    fun householdConfigNameIsExactlyHouseholdNameField() {
        // Box handle_household_config_get: {enabled_apps, household_name, dataset_kind}.
        val named = FamilyAdmin.parseHouseholdConfig(
            """{"enabled_apps":["messages"],"household_name":"The Smiths","dataset_kind":"home"}""",
        )
        assertEquals("The Smiths", named.householdName)
        assertEquals("home", named.datasetKind)
        // The box sends "" until an admin sets a name.
        val unset = FamilyAdmin.parseHouseholdConfig(
            """{"enabled_apps":["messages"],"household_name":"","dataset_kind":"home"}""",
        )
        assertEquals("", unset.householdName)
        val absent = FamilyAdmin.parseHouseholdConfig("""{"enabled_apps":[]}""")
        assertNull(absent.householdName)
        // POST body uses the same exact field name the box parser reads.
        assertEquals(
            """{"household_name":"The Smiths"}""",
            FamilyAdmin.householdConfigSetBody(null, "The Smiths"),
        )
    }
}
