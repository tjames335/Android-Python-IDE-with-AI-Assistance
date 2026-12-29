package com.example

import com.example.ai.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [AtomicFileShadow::class])
class AiConversationStoreTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun savedMessagesSurviveReopeningAndDeleteAllRemainsEmpty() {
        val file = File(temp.root, "conversation.json")
        val archive = AiConversationArchive(listOf(AiChatMessage(1, true, "မြန်မာ 🌍")), emptyList(), 2)
        FileAiConversationStore(file).save(archive)
        assertEquals(archive, FileAiConversationStore(file).load())
        FileAiConversationStore(file).save(AiConversationArchive(nextMessageId = 2))
        assertTrue(FileAiConversationStore(file).load().messages.isEmpty())
        assertFalse(File(file.path + ".new").exists())
        assertFalse(File(file.path + ".bak").exists())
    }

    @Test fun incompleteAtomicWriteKeepsThePreviouslySavedConversation() {
        val file = File(temp.root, "conversation.json")
        val archive = AiConversationArchive(listOf(AiChatMessage(1, true, "saved")), emptyList(), 2)
        FileAiConversationStore(file).save(archive)
        File(file.path + ".new").writeText("partial write")
        assertEquals(archive, FileAiConversationStore(file).load())
    }
}
