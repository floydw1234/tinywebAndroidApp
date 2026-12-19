package win.tinyweb.tinyweb

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Family admin (Utility Room): write paths wired; who may is the box's to say. */
class FamilyAdminUiTest {

    private fun source(fileName: String): String {
        val candidates = listOf(
            File("src/main/java/win/tinyweb/tinyweb/$fileName"),
            File("app/src/main/java/win/tinyweb/tinyweb/$fileName"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("$fileName not found from ${File("").absolutePath}")
        return file.readText()
    }

    private fun wireSource(fileName: String): String {
        val candidates = listOf(
            File("../wire/src/main/kotlin/win/tinyweb/wire/$fileName"),
            File("wire/src/main/kotlin/win/tinyweb/wire/$fileName"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("$fileName not found from ${File("").absolutePath}")
        return file.readText()
    }

    @Test
    fun wireClientExposesEveryFamilyAdminRoute() {
        val client = wireSource("NodeClient.kt")
        assertTrue(client.contains("POST\", \"/family/roles\""))
        assertTrue(client.contains("GET\", \"/family/monitoring\""))
        assertTrue(client.contains("PUT\", \"/family/monitoring\""))
        assertTrue(client.contains("POST\", \"/family/remove\""))
        assertTrue(client.contains("GET\", \"/household/devices\""))
        assertTrue(client.contains("GET\", \"/devices\""))
        assertTrue(client.contains("fun setFamilyRole("))
        assertTrue(client.contains("fun setFamilyMonitoring("))
        assertTrue(client.contains("fun removeFamilyMember("))
        assertTrue(client.contains("fun householdDevices("))
        assertTrue(client.contains("fun setHouseholdConfigFull("))
    }

    @Test
    fun viewModelSendsEveryAdminWrite() {
        val vm = modelSources()
        assertTrue(vm.contains("fun setFamilyRole("))
        assertTrue(vm.contains("EnrollApproval.pickError(role, null, sponsorHex"))
        assertTrue(vm.contains("fun removeFamilyMember("))
        assertTrue(vm.contains("fun setFamilyMonitoring("))
        assertTrue(vm.contains("fun setHouseholdName("))
        assertTrue(vm.contains("client().familyMonitoring(id)"))
        assertTrue(vm.contains("client().householdDevices(id)"))
    }

    @Test
    fun utilityRoomShowsAdminSections() {
        val main = screenSources()
        // Monitoring master switch (founder-only Toggle).
        assertTrue(main.contains("Household monitoring:"))
        assertTrue(main.contains("vm.people.setFamilyMonitoring(it)"))
        assertTrue(main.contains("Only the founder can change this."))
        // Role picker + sponsor picker + removal on the person page.
        assertTrue(main.contains("target.can.assignableRoles"))
        assertTrue(main.contains("vm.people.setFamilyRole(target.memberHex"))
        assertTrue(main.contains("Remove from household"))
        assertTrue(main.contains("vm.people.removeFamilyMember(target.memberHex)"))
        // Read-only device lists.
        assertTrue(main.contains("Your devices"))
        assertTrue(main.contains("No devices found."))
        // Household name write.
        assertTrue(main.contains("Save household name"))
        assertTrue(main.contains("vm.people.setHouseholdName(householdNameDraft)"))
    }
}
