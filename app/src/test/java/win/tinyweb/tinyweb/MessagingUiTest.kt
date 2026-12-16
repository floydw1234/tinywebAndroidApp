package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.NodeUser
import java.io.File

/** Messaging UI wiring: conversations() list + GroupMessage media_ref / reply_to_timestamp. */
class MessagingUiTest {

    private fun source(fileName: String): String {
        val candidates = listOf(
            File("src/main/java/win/tinyweb/tinyweb/$fileName"),
            File("app/src/main/java/win/tinyweb/tinyweb/$fileName"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("$fileName not found from ${File("").absolutePath}")
        return file.readText()
    }

    @Test fun conversationsRouteWiredInHouseLoadAndLivingRoom() {
        val vm = source("AppViewModel.kt")
        assertTrue(vm.contains("HouseStep(\"Conversations\""))
        assertTrue(vm.contains("conversations(id, id.memberHex())"))
        assertTrue(vm.contains("conversations: List<ConversationSummary>"))
        assertTrue(vm.contains("fun openDirectChatByHex"))

        val main = source("MainActivity.kt")
        val room = main.substring(main.indexOf("private fun LivingRoomScreen"))
        assertTrue(room.contains("s.conversations"))
        assertTrue(room.contains("openDirectChatByHex"))
    }

    @Test fun groupMessagesUseDecryptPayloadMediaRefAndReplyTimestamp() {
        val vm = source("AppViewModel.kt")
        assertTrue(vm.contains("decryptPayload(msg)"))
        assertTrue(vm.contains("replyToTimestamp"))
        assertTrue(vm.contains("mediaRefHex = mediaRefHex"))
        assertTrue(vm.contains("buildSessionMessage("))
        assertTrue(vm.contains("rememberPayload"))
        assertTrue(vm.contains("fun sendGroupMedia"))
    }

    @Test fun chatScreenShowsGroupMediaAttachmentPath() {
        val chat = source("MainActivity.kt").substring(
            source("MainActivity.kt").indexOf("private fun ChatScreen"),
        )
        assertTrue(chat.contains("sendGroupMedia"))
        assertTrue(chat.contains("line.mediaRefHex"))
    }

    @Test fun memberForDirectChatIsCaseInsensitive() {
        val alice = NodeUser("aa".repeat(32), "Alice")
        val members = listOf(alice)
        assertEquals(alice, memberForDirectChat(members, alice.pubkeyHex.uppercase()))
        assertNull(memberForDirectChat(members, "bb".repeat(32)))
    }

    @Test fun openDirectChatByHexSurfacesNoticeWhenMemberMissing() {
        val vm = source("AppViewModel.kt")
        val fn = vm.substring(vm.indexOf("fun openDirectChatByHex"))
        assertTrue(fn.contains("memberForDirectChat"))
        assertTrue(fn.contains("notice ="))
        assertTrue(fn.contains("Couldn't open that chat"))
    }

    @Test fun conversationPreviewGuardsUtf8AndPrintableText() {
        assertEquals("hello preview", conversationLastMessagePreviewText("hello preview".toByteArray(Charsets.UTF_8)))
        assertNull(conversationLastMessagePreviewText(ByteArray(0)))
        assertNull(conversationLastMessagePreviewText(byteArrayOf(0xFF.toByte(), 0xFE.toByte())))
        assertNull(conversationLastMessagePreviewText(byteArrayOf(0x00, 0x01, 0x02)))
        assertNull(conversationLastMessagePreviewText("line\u0001break".toByteArray(Charsets.UTF_8)))
    }

    @Test fun livingRoomUsesConversationPreviewGuard() {
        val room = source("MainActivity.kt").substring(source("MainActivity.kt").indexOf("private fun LivingRoomScreen"))
        assertTrue(room.contains("conversationLastMessagePreviewText"))
    }
}