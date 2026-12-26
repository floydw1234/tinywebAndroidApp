package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.HumanError
import win.tinyweb.wire.Identity

/**
 * Name ingress: box/user-authored names that contain a family-record
 * separator (`|`, newline, carriage return) are refused at the single
 * admission gate instead of poisoning the in-memory [Family], so no
 * later save can fail on stored box state. Valid names admit trimmed,
 * exactly as stored before; blank reads as absent (keep last-good).
 * Decode rejects separator bytes in present text fields, so a loaded
 * family can always be re-encoded.
 */
class FamilyNameIngressTest {

    private fun family(
        displayName: String = "User",
        householdName: String? = "The House",
    ) = Family(
        identity = Identity(
            ByteArray(32) { 1 }, ByteArray(32) { 2 },
            ByteArray(32) { 3 }, ByteArray(32) { 4 },
            displayName, "android", enrolled = true, nodeBaseUrl = "https://box.test/api",
        ),
        recoverySecretHex = "cafe",
        householdName = householdName,
    )

    private fun fields(): MutableList<String> =
        FamilyLineCodec.encode(family()).split("|").toMutableList()

    private fun line(mutate: (MutableList<String>) -> Unit): String {
        val f = fields()
        mutate(f)
        return f.joinToString("|")
    }

    @Test
    fun householdAdmissionAcceptsValidNamesTrimmed() {
        assertEquals(
            HouseholdNameAdmission.Accepted("The House"),
            householdNameAdmission("The House"),
        )
        assertEquals(
            HouseholdNameAdmission.Accepted("Smith Family"),
            householdNameAdmission("  Smith Family  "),
        )
        assertEquals(
            HouseholdNameAdmission.Accepted("O'Brien-Smith House"),
            householdNameAdmission("O'Brien-Smith House"),
        )
    }

    @Test
    fun householdAdmissionTreatsBlankAsAbsent() {
        assertEquals(HouseholdNameAdmission.Absent, householdNameAdmission(null))
        assertEquals(HouseholdNameAdmission.Absent, householdNameAdmission(""))
        assertEquals(HouseholdNameAdmission.Absent, householdNameAdmission("   "))
    }

    @Test
    fun householdAdmissionRefusesSeparatorNames() {
        // The reviewer's reachable case, plus the other separator characters
        // the codec refuses: present, interior, never silently renamed.
        assertEquals(
            HouseholdNameAdmission.Refused,
            householdNameAdmission("Smith | Jones"),
        )
        assertEquals(
            HouseholdNameAdmission.Refused,
            householdNameAdmission("Smith\nJones"),
        )
        assertEquals(
            HouseholdNameAdmission.Refused,
            householdNameAdmission("Smith\rJones"),
        )
        assertEquals(
            HouseholdNameAdmission.Refused,
            householdNameAdmission("a|b"),
        )
    }

    @Test
    fun displayNameRefusalSurfacesInPlainWords() {
        assertNull(displayNameRefusal("User"))
        assertNull(displayNameRefusal("O'Brien-Smith"))
        assertEquals(DISPLAY_NAME_SEPARATOR_MESSAGE, displayNameRefusal("Bad|Name"))
        assertEquals(DISPLAY_NAME_SEPARATOR_MESSAGE, displayNameRefusal("Bad\nName"))
        assertEquals(DISPLAY_NAME_SEPARATOR_MESSAGE, displayNameRefusal("Bad\rName"))
        // The enroll paths surface the require() message through HumanError;
        // it must survive as-is, not collapse to the generic line.
        assertEquals(
            DISPLAY_NAME_SEPARATOR_MESSAGE,
            HumanError.forThrowable(IllegalArgumentException(DISPLAY_NAME_SEPARATOR_MESSAGE)),
        )
    }

    @Test
    fun backupRecoveryGuardRefusesSeparatorNamesBeforePassphrase() {
        assertEquals("Enter your name.", backupRecoveryGuardError("", "horse"))
        assertEquals("Enter your name.", backupRecoveryGuardError("   ", "horse"))
        assertEquals(DISPLAY_NAME_SEPARATOR_MESSAGE, backupRecoveryGuardError("Bad|Name", "horse"))
        assertEquals(DISPLAY_NAME_SEPARATOR_MESSAGE, backupRecoveryGuardError("Bad|Name", ""))
        assertEquals(
            "Enter the passphrase for your backup file.",
            backupRecoveryGuardError("Alice", ""),
        )
        assertNull(backupRecoveryGuardError("Alice", "horse"))
    }

    @Test
    fun ingressAdmittedHouseholdNamesAlwaysEncode() {
        // Every box state: valid admits, poisoned refuses (last-good kept),
        // blank absent (last-good kept). The admitted record always encodes
        // and round-trips — persist can never throw on stored box state.
        val boxNames = listOf(
            "The House", "Smith | Jones", "Smith\nJones", "Smith\rJones",
            "", "   ", null, "  New Name  ", "a|b",
        )
        var current: String? = "Old House"
        for (raw in boxNames) {
            when (val admission = householdNameAdmission(raw)) {
                is HouseholdNameAdmission.Accepted -> current = admission.name
                is HouseholdNameAdmission.Absent -> Unit
                is HouseholdNameAdmission.Refused -> Unit
            }
            val saved = family(householdName = current)
            assertNull(
                "persist gate must pass for box state <$raw>",
                familyEncodeRefusal(listOf(saved)),
            )
            val roundTripped = FamilyLineCodec.decode(FamilyLineCodec.encode(saved))
            assertEquals("box state <$raw>", current, roundTripped.householdName)
        }
        assertEquals("New Name", current)
    }

    @Test
    fun ingressAdmittedDisplayNamesAlwaysEncode() {
        val names = listOf("User", "Bad|Name", "Bad\nName", "Bad\rName", "O'Brien")
        for (raw in names) {
            val admitted = if (displayNameRefusal(raw.trim()) == null) raw.trim() else "User"
            val saved = family(displayName = admitted)
            assertNull(
                "persist gate must pass for name <$raw>",
                familyEncodeRefusal(listOf(saved)),
            )
            assertEquals(admitted, FamilyLineCodec.decode(FamilyLineCodec.encode(saved)).identity.displayName)
        }
    }

    @Test
    fun persistGateRefusesUnstorableRecordsWithoutThrowing() {
        assertNull(familyEncodeRefusal(listOf(family())))
        assertNull(familyEncodeRefusal(emptyList()))
        assertNotNull(
            familyEncodeRefusal(listOf(family(householdName = "Smith | Jones"))),
        )
        assertNotNull(
            familyEncodeRefusal(listOf(family(displayName = "Bad|Name"))),
        )
        assertNotNull(
            familyEncodeRefusal(listOf(family(), family(householdName = "bad\nhouse"))),
        )
    }

    @Test
    fun decodeRejectsSeparatorBytesInPresentTextFields() {
        // After splitting, only '\r' can survive inside a field; such a
        // stored line rejects whole at load (visible unreadable store)
        // instead of loading a family the next save would refuse.
        val cases: List<Pair<String, (MutableList<String>) -> Unit>> = listOf(
            "displayName carriage return" to { f: MutableList<String> -> f[4] = "Bad\rName" },
            "deviceLabel carriage return" to { f: MutableList<String> -> f[5] = "Bad\rLabel" },
            "nodeBaseUrl carriage return" to { f: MutableList<String> -> f[7] = "https://x\rY" },
            "householdName carriage return" to { f: MutableList<String> -> f[27] = "Bad\rHouse" },
            "dismissedAnnouncementId carriage return" to { f: MutableList<String> -> f[25] = "ann\r9" },
            "lastEntered key carriage return" to { f: MutableList<String> -> f[9] = "ro\rom=1" },
            "ownTexts key carriage return" to { f: MutableList<String> -> f[10] = "it\rem=aGk=" },
        )
        for ((name, mutate) in cases) {
            assertThrows("case '$name' must reject", FamilyStoreOpenException::class.java) { FamilyLineCodec.decode(line(mutate)) }
        }
        // The untouched valid line still loads, field 25 included.
        val decoded = FamilyLineCodec.decode(line { f -> f[25] = "ann-9" })
        assertEquals(setOf("ann-9"), decoded.dismissedAnnouncementIds)
        assertEquals("The House", decoded.householdName)
        assertTrue(FamilyLineCodec.isStorableText("The House"))
    }
}
