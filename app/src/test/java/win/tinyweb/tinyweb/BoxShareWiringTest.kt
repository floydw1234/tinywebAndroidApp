package win.tinyweb.tinyweb

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Box-reader share wiring in the app, pinned from the shipped sources (JVM tests cannot run the ViewModel). */
class BoxShareWiringTest {

    private fun source(rel: String): String {
        val candidates = listOf(File("src/main/$rel"), File("app/src/main/$rel"))
        val file = candidates.firstOrNull { it.isFile } ?: error("$rel not found from ${File("").absolutePath}")
        return file.readText()
    }

    @Test fun shareBuildingSiteDistributesBoxReaderShares() {
        val vm = source("java/win/tinyweb/tinyweb/AppViewModel.kt")
        // Share-building goes through the shared new-session gate (fetch, non-empty
        // audience) then device + box-reader distribution with warnings logged.
        assertTrue(vm.contains("ensureOwnGroupSessionForSend"))
        assertTrue(vm.contains("Chat.fetchGroupShareRecipientsForNewSession"))
        assertTrue(vm.contains("Chat.distributeSessionShares"))
        assertTrue(!vm.contains("ShareRecipientSet(emptyList(), emptyList())"))
        // Read-only device lookups keep reading only the device pairs.
        assertTrue(vm.contains("groupShareRecipients(id, bulletin.groupIdHex).devices"))
        assertTrue(vm.contains("groupShareRecipients(id, group.groupIdHex).devices"))
        assertTrue(vm.contains("groupShareRecipients(me, groupHex).devices"))
    }
}
