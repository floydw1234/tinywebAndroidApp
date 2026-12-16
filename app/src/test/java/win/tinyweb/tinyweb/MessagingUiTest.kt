package win.tinyweb.tinyweb

import org.junit.Assert.assertTrue
import org.junit.Test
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
}