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
        val vm = modelSources()
        // Share-building goes through the shared new-session gate (fetch, non-empty
        // audience) then device + box-reader distribution with warnings logged.
        assertTrue(vm.contains("ensureOwnGroupSessionForSend"))
        assertTrue(vm.contains("Chat.fetchGroupShareRecipientsForNewSession"))
        assertTrue(vm.contains("Chat.distributeSessionShares"))
        assertTrue(!vm.contains("ShareRecipientSet(emptyList(), emptyList())"))
        // Read-only call device lookups go through the one shared
        // resolver (which reads only the device pairs); no call site
        // re-derives the member-to-device lookup.
        assertTrue(vm.contains("callDeviceHexForBulletinMember(client, id, member.pubkeyHex, state.bulletin?.groupIdHex)"))
        assertTrue(vm.contains("callDeviceHexForMember(host.client(), me, groupHex, plan.peerMemberHex)"))
        assertTrue(!vm.contains("groupShareRecipients(id, bulletin.groupIdHex)"))
        assertTrue(!vm.contains("groupShareRecipients(me, groupHex)"))
    }
}
