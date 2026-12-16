package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.BackupFileError
import win.tinyweb.wire.BackupKeyError
import win.tinyweb.wire.BackupKeyStatus
import java.io.File

/** Backup keys (BK2): pure UI helpers + Settings/FirstRun wiring, ChoresUiTest style. */
class BackupKeysUiTest {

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

  private fun section(source: String, name: String): String {
    val start = source.indexOf("private fun $name")
    assertTrue("missing composable $name", start >= 0)
    val rest = source.substring(start)
    val next = Regex("\n(private fun |@Composable\nprivate fun )").find(rest, 1)
    return if (next == null) rest else rest.substring(0, next.range.first)
  }

  private fun vmFunction(source: String, name: String): String {
    val start = source.indexOf("fun $name")
    assertTrue("missing function $name", start >= 0)
    val rest = source.substring(start)
    val next = Regex("\n    fun ").find(rest, 1)
    return if (next == null) rest else rest.substring(0, next.range.first)
  }

  // MARK: Plain-words error mapping (iOS backupPlainMessage)

  @Test
  fun plainMessageMapsFileErrorsExactly() {
    assertEquals(
      "That passphrase doesn't open this backup file. Check it and try again.",
      backupPlainMessage(BackupFileError.DecryptionFailed),
    )
    val isntBackup = "That isn't a tinyweb backup file. Pick the backup file you saved and try again."
    assertEquals(isntBackup, backupPlainMessage(BackupFileError.MalformedFile("x")))
    assertEquals(isntBackup, backupPlainMessage(BackupFileError.UnsupportedKind("other")))
    assertEquals(isntBackup, backupPlainMessage(BackupFileError.UnsupportedVersion(2)))
    assertEquals(isntBackup, backupPlainMessage(BackupFileError.UnsupportedKDF("argon2")))
    assertEquals(isntBackup, backupPlainMessage(BackupFileError.UnsupportedCipher("AES-GCM")))
    assertEquals(isntBackup, backupPlainMessage(BackupFileError.KeyMismatch))
    assertEquals(isntBackup, backupPlainMessage(BackupFileError.InvalidSeed("member_seed")))
    assertEquals(
      "Enter the passphrase for your backup file.",
      backupPlainMessage(BackupFileError.EmptyPassphrase),
    )
    assertEquals(
      "That backup key is the same as your member key. Try again.",
      backupPlainMessage(BackupKeyError.BackupKeyEqualsMemberKey),
    )
  }

  // MARK: Guards

  @Test
  fun createGuardRequiresPassphraseThenConnection() {
    assertEquals("Choose a passphrase for your backup file.", backupCreateGuardError("", connected = true))
    assertEquals("Choose a passphrase for your backup file.", backupCreateGuardError("", connected = false))
    assertEquals("Not connected to the family box.", backupCreateGuardError("horse", connected = false))
    assertNull(backupCreateGuardError("horse", connected = true))
  }

  @Test
  fun recoveryGuardsNameThenPassphrase() {
    assertEquals("Enter your name.", backupRecoveryGuardError("", "horse"))
    assertEquals("Enter your name.", backupRecoveryGuardError("   ", "horse"))
    assertEquals("Enter the passphrase for your backup file.", backupRecoveryGuardError("Alice", ""))
    assertNull(backupRecoveryGuardError("Alice", "horse"))
  }

  // MARK: Pending-save state transitions

  @Test
  fun pendingSaveTransitionsNeverClaimSuccessEarly() {
    val fresh = UiState()
    assertFalse(backupFileSavePending(fresh.pendingBackupFileData))
    val pending = fresh.withPendingBackupFile("{}")
    assertTrue(backupFileSavePending(pending.pendingBackupFileData))
    assertEquals("{}", pending.pendingBackupFileData)
    assertFalse(backupFileSavePending(pending.afterConfirmBackupFileSaved().pendingBackupFileData))
    assertFalse(backupFileSavePending(pending.afterDismissPendingBackupFile().pendingBackupFileData))
    // Registered status is untouched by the pending transitions themselves.
    val withStatus = fresh.copy(backupKeyStatus = BackupKeyStatus("ab".repeat(32), 5L))
    assertEquals(withStatus.backupKeyStatus, withStatus.withPendingBackupFile("{}").backupKeyStatus)
  }

  @Test
  fun shortPubkeyShowsFirstAndLastTwelve() {
    val hex = "a".repeat(12) + "b".repeat(40) + "c".repeat(12)
    assertEquals("${"a".repeat(12)}…${"c".repeat(12)}", backupShortPubkey(hex))
    assertEquals("abcd", backupShortPubkey("abcd"))
  }

  // MARK: Wiring — Settings-only creation, recovery on FirstRun

  @Test
  fun settingsHostsBackupKeyCardWithExactCopyAndStates() {
    val main = source("MainActivity.kt")
    val settings = section(main, "SettingsScreen")
    assertTrue(settings.contains("BackupKeyCard"))
    val card = section(main, "BackupKeyCard")
    assertTrue(card.contains("\"Backup key\""))
    assertTrue(card.contains("A backup key lets you come back as yourself on a new phone. It is saved as one backup file, locked with a passphrase you choose."))
    assertTrue(card.contains("Anyone with this file and its passphrase can become you — keep it somewhere safe and offline."))
    assertTrue(card.contains("No backup key yet."))
    assertTrue(card.contains("Create a backup key"))
    assertTrue(card.contains("Checking…"))
    assertTrue(card.contains("Backup key saved"))
    assertTrue(card.contains("Replace backup key"))
    assertTrue(card.contains("Replacing makes a fresh backup key. Your old backup file stops working — save the new file when asked."))
    assertTrue(card.contains("Remove your backup key?"))
    assertTrue(card.contains("Backup files you already saved will stop working. You can make a new backup key any time."))
    assertTrue(card.contains("Remove backup key"))
    assertTrue(card.contains("Almost there — save your backup file"))
    assertTrue(card.contains("Your backup key is not safe until its file is saved."))
    assertTrue(card.contains("Save backup file"))
    assertTrue(card.contains("tinyweb-backup.json"))
    assertTrue(card.contains("I've saved it"))
    assertTrue(card.contains("Save later"))
    assertTrue(card.contains("Try again"))
    assertTrue(card.contains("vm.loadBackupKeyStatus()"))
    assertTrue(card.contains("vm.confirmBackupFileSaved()"))
    assertTrue(card.contains("vm.dismissPendingBackupFile()"))
    assertTrue(card.contains("vm.removeBackupKey()"))
  }

  @Test
  fun createSheetHasPassphraseFieldsMismatchAndPendingSaveStep() {
    val sheet = section(source("MainActivity.kt"), "CreateBackupSheet")
    assertTrue(sheet.contains("\"Backup key\""))
    assertTrue(sheet.contains("Lock your backup file"))
    assertTrue(sheet.contains("\"Passphrase\""))
    assertTrue(sheet.contains("\"Passphrase again\""))
    assertTrue(sheet.contains("Pick something you will remember. There is no way to open the file without it."))
    assertTrue(sheet.contains("Those passphrases don't match. Type the same one twice."))
    assertTrue(sheet.contains("Make my backup key"))
    assertTrue(sheet.contains("passphrase.isNotEmpty()"))
    assertTrue(sheet.contains("\"Cancel\""))
    assertTrue(sheet.contains("Now save your backup file."))
    assertTrue(sheet.contains("vm.createBackupKey"))
  }

  @Test
  fun firstRunHostsRecoveryOnlyNoCreation() {
    val main = source("MainActivity.kt")
    val firstRun = section(main, "FirstRunScreen")
    assertTrue(firstRun.contains("BackupRecoveryCard"))
    assertFalse(firstRun.contains("Create a backup key"))
    assertFalse(firstRun.contains("BackupKeyCard"))
    val card = section(main, "BackupRecoveryCard")
    assertTrue(card.contains("Coming back?"))
    assertTrue(card.contains("If you saved a backup file on your old phone, you can use it here to come back as yourself on this phone."))
    assertTrue(card.contains("Recover with a backup"))
    val sheet = section(main, "BackupRecoverySheet")
    assertTrue(sheet.contains("Recover with a backup"))
    assertTrue(sheet.contains("Pick your backup file"))
    assertTrue(sheet.contains("OpenDocument"))
    assertTrue(sheet.contains("\"Your name\""))
    assertTrue(sheet.contains("Backup file passphrase"))
    assertTrue(sheet.contains("This phone will get a fresh device key, blessed by your backup key, so your family box trusts it as you."))
    assertTrue(sheet.contains("\"Recover\""))
    assertTrue(sheet.contains("\"Cancel\""))
    assertTrue(sheet.contains("pickedFileData != null && passphrase.isNotEmpty() && displayName.trim().isNotEmpty()"))
    assertTrue(sheet.contains("vm.recoverWithBackup"))
  }

  @Test
  fun viewModelMirrorsIosBackupFlows() {
    val vm = source("AppViewModel.kt")
    assertTrue(vm.contains("val backupKeyStatus: BackupKeyStatus?"))
    assertTrue(vm.contains("val backupKeyError: String?"))
    assertTrue(vm.contains("val isBackupKeyBusy: Boolean"))
    assertTrue(vm.contains("val pendingBackupFileData: String?"))
    assertTrue(vm.contains("val backupRecoveryError: String?"))
    assertTrue(vm.contains("val isRecoveringWithBackup: Boolean"))
    assertTrue(vmFunction(vm, "loadBackupKeyStatus").contains("loadBackupKeyStatusInternal"))
    val load = vmFunction(vm, "loadBackupKeyStatusInternal")
    assertTrue(load.contains("getBackupKey"))
    assertTrue(load.contains("404"))
    assertTrue(load.contains("backupKeyError = HumanError.forThrowable(e)"))
    val create = vmFunction(vm, "createBackupKey")
    assertTrue(create.contains("Choose a passphrase for your backup file.") || create.contains("backupCreateGuardError"))
    assertTrue(create.contains("registerBackupKey"))
    assertTrue(create.contains("TinyWebBackupFile.make"))
    assertTrue(create.contains("withPendingBackupFile"))
    assertTrue(vmFunction(vm, "confirmBackupFileSaved").contains("loadBackupKeyStatus"))
    assertTrue(vmFunction(vm, "dismissPendingBackupFile").contains("loadBackupKeyStatus"))
    val remove = vmFunction(vm, "removeBackupKey")
    assertTrue(remove.contains("deleteBackupKey"))
    assertTrue(remove.contains("Not connected to the family box."))
    val recover = vmFunction(vm, "recoverWithBackup")
    assertTrue(recover.contains("TinyWebBackupFile.decoded"))
    assertTrue(recover.contains("decrypt"))
    assertTrue(recover.contains("BackupBlessing.make"))
    assertTrue(recover.contains("\"android\""))
    assertTrue(recover.contains("backupApprove"))
    assertTrue(recover.contains(", true, nodeUrl"))
    assertTrue(recover.contains("Screen.HOUSE"))
    // Nothing persisted before box acceptance: persist() comes after backupApprove.
    assertTrue(recover.indexOf("backupApprove") < recover.indexOf("persist()"))
    // Family switch clears backup state.
    // Switch clearing is owned by FamilyStateManifest (was SettingsScoping).
    val scoping = source("FamilyStateManifest.kt")
    assertTrue(scoping.contains("backupKeyStatus = null"))
    assertTrue(scoping.contains("backupKeyError = null"))
    assertTrue(scoping.contains("pendingBackupFileData = null"))
  }

  @Test
  fun clientUsesSignedAndUnsignedBackupPathsExactly() {
    val client = wireSource("NodeClient.kt")
    assertTrue(client.contains("fun registerBackupKey"))
    assertTrue(client.contains("fun getBackupKey"))
    assertTrue(client.contains("fun deleteBackupKey"))
    assertTrue(client.contains("fun backupApprove"))
    assertTrue(client.contains("\"/members/backup-key\""))
    assertTrue(client.contains("\"/enroll/backup-approve\""))
    val approve = client.substring(client.indexOf("fun backupApprove"))
    assertTrue(approve.take(600).contains("\"POST\", \"/enroll/backup-approve\", \"\", null"))
    val backup = wireSource("BackupKeys.kt")
    assertTrue(backup.contains("TWBACKUPREG") || wireSource("Digests.kt").contains("TWBACKUPREG"))
    assertTrue(backup.contains("ChaCha20-Poly1305"))
    assertTrue(backup.contains("PBKDF2-HMAC-SHA256"))
  }
}
