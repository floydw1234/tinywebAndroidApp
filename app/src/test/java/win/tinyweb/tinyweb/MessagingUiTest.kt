package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.ConversationSummary
import win.tinyweb.wire.Hex
import win.tinyweb.wire.NodeGroup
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
        val vm = modelSources()
        assertTrue(vm.contains("HouseStep(\"Conversations\""))
        assertTrue(vm.contains("conversations(id, id.memberHex())"))
        assertTrue(vm.contains("conversations: List<ConversationSummary>"))
        assertTrue(vm.contains("fun openDirectChatByHex"))

        val room = screenSection("LivingRoomScreen")
        assertTrue(room.contains("s.conversations"))
        assertTrue(room.contains("openDirectChatByHex"))
    }

    @Test fun groupMessagesUseDecryptPayloadMediaRefAndReplyTimestamp() {
        val vm = modelSources()
        assertTrue(vm.contains("decryptPayload(msg)"))
        assertTrue(vm.contains("replyToTimestamp"))
        assertTrue(vm.contains("mediaRefHex = mediaRefHex"))
        assertTrue(vm.contains("buildSessionMessage("))
        assertTrue(vm.contains("rememberPayload"))
        assertTrue(vm.contains("fun sendGroupMedia"))
    }

    @Test fun chatScreenShowsGroupMediaAttachmentPath() {
        val chat = screenSection("ChatScreen")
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
        val vm = modelSources()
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
        val room = screenSection("LivingRoomScreen")
        assertTrue(room.contains("conversationLastMessagePreviewText"))
    }
    private fun row(partnerHex: String, ts: Long = 1L) = ConversationSummary(Hex.decode(partnerHex), ts)

    @Test fun groupPostRowsNeverBecomePrivateChats() {
        val me = "aa".repeat(32)
        val bob = "bb".repeat(32)
        val board = NodeGroup("cc".repeat(32), "Bulletin Board", me, listOf(me, bob))
        val rows = listOf(
            row(bob, 3),
            row(me.uppercase(), 2), // the viewer's own group posts
            row(board.groupIdHex, 1), // a group id as partner
            ConversationSummary(byteArrayOf(1, 2, 3), 4), // not a member key
        )
        val direct = directConversations(rows, me, listOf(board))
        assertEquals(listOf(bob), direct.map { Hex.encode(it.partnerPubkey) })
        assertTrue(directConversations(emptyList(), me, listOf(board)).isEmpty())
    }

    @Test fun houseLoadKeepsOnlyPrivateChatRows() {
        val vm = modelSources()
        val step = vm.substring(vm.indexOf("HouseStep(\"Conversations\""))
        val body = step.substring(0, step.indexOf("HouseStep(\"Household config\""))
        assertTrue(body.contains("directConversations(fetched, id.memberHex()"))
        assertTrue(body.contains("conversations = direct"))
        assertFalse(body.contains("conversations = fetched"))
    }

    @Test fun neighborhoodBoardShowsNoPrivateChatList() {
        assertFalse(ClanSpaces.showsDirectChats(isClan = true))
        assertTrue(ClanSpaces.showsDirectChats(isClan = false))
        val room = screenSection("LivingRoomScreen")
        val direct = room.indexOf("Text(\"Direct\"")
        assertTrue(direct > 0)
        val gate = room.lastIndexOf("if (", direct)
        assertTrue(room.substring(gate, direct).contains("ClanSpaces.showsDirectChats(vm.isClan())"))
    }
}