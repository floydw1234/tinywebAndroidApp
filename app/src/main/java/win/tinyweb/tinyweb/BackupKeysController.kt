package win.tinyweb.tinyweb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import win.tinyweb.wire.Crypto
import win.tinyweb.wire.Identity
import win.tinyweb.wire.HumanError
import win.tinyweb.wire.NodeHttpException
import win.tinyweb.wire.BackupKeyRegistration
import win.tinyweb.wire.BackupKeyStatus
import win.tinyweb.wire.TinyWebBackupFile

/** This person's backup key: the one on the box, and the file that goes with it. */
class BackupKeysController internal constructor(private val host: FeatureHost) {

    private val state: UiState get() = host.state.value

    /** Loads the box's registered backup-key state; failures keep last-good and land in `backupKeyError`. */
    fun loadBackupKeyStatus() {
        val id = host.identity() ?: return
        if (!id.enrolled) return
        host.scope.launch { loadBackupKeyStatusInternal(id) }
    }

    private suspend fun loadBackupKeyStatusInternal(id: Identity) {
        host.update { it.copy(isBackupKeyBusy = true) }
        try {
            val status = withContext(Dispatchers.IO) {
                try {
                    host.client().getBackupKey(id, id.memberHex())
                } catch (e: NodeHttpException) {
                    if (e.statusCode == 404) BackupKeyStatus() else throw e
                }
            }
            host.update { it.copy(backupKeyStatus = status, backupKeyError = null) }
        } catch (e: Exception) {
            android.util.Log.w("TinyWeb", "backup key status failed: ${HumanError.detail(e)}")
            host.update { it.copy(backupKeyError = HumanError.forThrowable(e)) }
        } finally {
            host.update { it.copy(isBackupKeyBusy = false) }
        }
    }

    /**
     * Creates (or replaces) the backup key: fresh keypair, register it,
     * then build the encrypted file and hold it PENDING. Registration
     * alone is never shown as success — the save step comes first.
     */
    fun createBackupKey(passphrase: String) {
        val guard = backupCreateGuardError(passphrase, host.identity()?.enrolled == true)
        if (guard != null) { host.update { it.copy(backupKeyError = guard) }; return }
        backupKeyRequest("create") { id ->
            val now = nowSeconds()
            val data = withContext(Dispatchers.IO) {
                var backup = Crypto.generateEd25519Keypair()
                while (backup.first.contentEquals(id.memberPubkey)) backup = Crypto.generateEd25519Keypair()
                val registration = BackupKeyRegistration.make(id, backup.first, now)
                host.client().registerBackupKey(id, registration)
                TinyWebBackupFile.make(id, backup.first, backup.second, passphrase, now).encoded()
            }
            host.update { it.withPendingBackupFile(data) }
        }
    }

    private fun backupKeyRequest(what: String, work: suspend (Identity) -> Unit) {
        if (state.isBackupKeyBusy) return
        host.update { it.copy(isBackupKeyBusy = true) }
        host.request(
            failing = { e ->
                android.util.Log.w("TinyWeb", "backup key $what failed: ${HumanError.detail(e)}")
                host.update { it.copy(backupKeyError = backupPlainMessage(e)) }
            },
            always = { host.update { it.copy(isBackupKeyBusy = false) } },
            work = work,
        )
    }

    /** The member confirms the backup file is saved: only now is the new key treated as done. Reloads state. */
    fun confirmBackupFileSaved() {
        host.update { it.afterConfirmBackupFileSaved() }
        loadBackupKeyStatus()
    }

    /** Drops the pending-save prompt without claiming success; registration stands, state is reloaded. */
    fun dismissPendingBackupFile() {
        host.update { it.afterDismissPendingBackupFile() }
        loadBackupKeyStatus()
    }

    /** Removes the registered backup key (DELETE, no body). Saved backup files can no longer set up a phone. */
    fun removeBackupKey() = backupKeyRequest("remove") { id ->
        withContext(Dispatchers.IO) { host.client().deleteBackupKey(id) }
        host.update { it.copy(pendingBackupFileData = null, backupKeyError = null) }
        loadBackupKeyStatusInternal(id)
    }
}
