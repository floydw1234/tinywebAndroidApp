package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.ChatMedia
import win.tinyweb.wire.ChatMediaState
import java.io.File

/** Chat media (direct threads): composer/bubble wiring and four-state render, pinned from source + wire labels. */
class ChatMediaUiTest {

    private fun source(fileName: String): String {
        val candidates = listOf(
            File("src/main/java/win/tinyweb/tinyweb/$fileName"),
            File("app/src/main/java/win/tinyweb/tinyweb/$fileName"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("$fileName not found from ${File("").absolutePath}")
        return file.readText()
    }

    private fun section(source: String, name: String): String {
        val start = source.indexOf("private fun $name")
        assertTrue("missing function $name", start >= 0)
        val rest = source.substring(start)
        val next = Regex("\n(private fun |@Composable\nprivate fun |fun )").find(rest, 1)
        return if (next == null) rest else rest.substring(0, next.range.first)
    }

    @Test
    fun chatLineCarriesMediaRefAndDefaultsToNone() {
        val plain = ChatLine(id = "d:1", text = "hi", mine = false, senderName = "Bob", timestamp = 1L)
        assertNull(plain.mediaRefHex)
        val media = plain.copy(text = "look", mediaRefHex = "ab".repeat(32))
        assertEquals("ab".repeat(32), media.mediaRefHex)
        assertEquals("look", media.text)
    }

    @Test
    fun fourStateLabelsMatchBenchWording() {
        assertEquals("", ChatMedia.stateLabel(ChatMediaState.READY))
        assertEquals("Media not yet available on this box — tap Retry.", ChatMedia.stateLabel(ChatMediaState.PENDING))
        assertEquals("Media removed", ChatMedia.stateLabel(ChatMediaState.REMOVED))
        assertEquals("Media could not be decrypted.", ChatMedia.stateLabel(ChatMediaState.DECRYPT_FAILED))
        val pending = ChatMediaResolutionUi(ChatMediaState.PENDING)
        assertEquals(ChatMediaState.PENDING, pending.state)
        assertNull(pending.kind)
        assertNull(pending.errorMessage)
    }

    @Test
    fun chatScreenRendersInlineMediaWithRetryOnlyInDirectThreads() {
        val main = source("MainActivity.kt")
        val bubble = section(main, "ChatMediaBubble")
        assertTrue(bubble.contains("ChatMediaState.READY"))
        assertTrue(bubble.contains("ChatMediaState.REMOVED"))
        assertTrue(bubble.contains("ChatMediaState.DECRYPT_FAILED"))
        assertTrue(bubble.contains("ChatMediaState.PENDING"))
        assertTrue(bubble.contains("Retry"))
        assertTrue(bubble.contains("vm.resolveChatMedia"))

        val chat = section(main, "ChatScreen")
        assertTrue(chat.contains("sendGroupMedia"))
        assertTrue(chat.contains("sendDirectMedia"))
        assertTrue(chat.contains("chatMediaPicker.launch"))
        assertTrue(chat.contains("Attach photo or video"))
        assertTrue(chat.contains("Remove attachment"))
        assertTrue(chat.contains("vm.sendDirectMedia"))
        assertTrue(chat.contains("line.mediaRefHex"))
        assertTrue(chat.contains("ChatMediaBubble(vm, s, blobHex)"))
    }

    @Test
    fun viewModelSendsAnnounceThenPutThenMessage() {
        val vm = source("AppViewModel.kt")
        val send = vm.substring(vm.indexOf("fun sendDirectMedia"))
            .substring(0, vm.indexOf("fun resolveChatMedia") - vm.indexOf("fun sendDirectMedia"))
        val announce = send.indexOf("submitContent")
        val put = send.indexOf("putBlob")
        val message = send.indexOf("buildDirectMessageWithMedia")
        assertTrue("announce before PUT before message", announce in 0 until put && put < message)
        assertTrue(send.contains("ChatMedia.validate"))
        assertTrue(send.contains("PhotoWallImagePrep.prepareJPEG"))
        assertTrue(send.contains("ChatMedia.wrapBlobKey"))
        // Receive path decodes media payloads; resolve uses the four-state helper.
        assertTrue(vm.contains("Chat.decodeDirect"))
        assertTrue(vm.contains("fetchChatBlob"))
        assertTrue(vm.contains("blobAnnouncements"))
        assertTrue(vm.contains("ChatMedia.resolveMediaState"))
    }
}
